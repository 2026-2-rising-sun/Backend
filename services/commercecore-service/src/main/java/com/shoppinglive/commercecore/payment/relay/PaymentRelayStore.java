package com.shoppinglive.commercecore.payment.relay;

import static com.shoppinglive.commercecore.payment.relay.PaymentRelayContract.*;

import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderStatus;
import com.shoppinglive.commercecore.order.entity.PaymentGroup;
import com.shoppinglive.common.core.*;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.*;

@Repository
public class PaymentRelayStore {
    private final EntityManager entities;

    public PaymentRelayStore(EntityManager entities) {
        this.entities = entities;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void initializePaymentRelay(
            PaymentGroup group, List<Order> items, BigDecimal commissionRate) {
        var ordersBySellerId = new TreeMap<String, List<Order>>();
        for (Order item : items) {
            UUID.fromString(item.getSellerIdSnapshot());
            ordersBySellerId
                    .computeIfAbsent(item.getSellerIdSnapshot(), key -> new ArrayList<>())
                    .add(item);
        }
        int sequence = 0;
        long totalSellerPayableAmount = 0;
        for (var entry : ordersBySellerId.entrySet()) {
            long sellerTotalAmount = 0, sellerDiscountAmount = 0;
            for (Order item : entry.getValue()) {
                sellerTotalAmount = Math.addExact(sellerTotalAmount, item.getTotalAmount());
                sellerDiscountAmount =
                        Math.addExact(sellerDiscountAmount, item.getDiscountAmount());
            }
            long sellerPayableAmount = sellerTotalAmount - sellerDiscountAmount;
            if (sellerPayableAmount <= 0)
                throw new BusinessException(
                        ErrorCode.INVALID_REQUEST, "새 Payment 계약은 판매자별 실결제액이 양수여야 합니다.");
            entities.persist(
                    new SellerOrderSnapshot(
                            group.getId(),
                            group.getGroupNumber() + "-S" + (++sequence),
                            entry.getKey(),
                            sellerTotalAmount,
                            sellerDiscountAmount,
                            commissionRate));
            totalSellerPayableAmount = Math.addExact(totalSellerPayableAmount, sellerPayableAmount);
        }
        if (totalSellerPayableAmount != group.getPayableAmount())
            throw new IllegalStateException("판매자별 결제 합계가 주문과 다릅니다.");
        entities.persist(new OrderPaymentRelay(group.getId()));
    }

    public List<SellerAmount> loadSellerAmounts(long paymentGroupId) {
        List<SellerAmount> sellerAmounts =
                entities.createQuery(
                                """
                                select new com.shoppinglive.commercecore.payment.relay.PaymentRelayContract$SellerAmount(
                                        s.sellerOrderNumber, s.sellerId, s.payableAmount, s.commissionRate)
                                from SellerOrderSnapshot s
                                where s.paymentGroupId = :paymentGroupId
                                order by s.sellerId
                                """,
                                SellerAmount.class)
                        .setParameter("paymentGroupId", paymentGroupId)
                        .getResultList();
        if (sellerAmounts.isEmpty()) {
            throw new IllegalStateException("저장된 판매자 주문이 없습니다.");
        }
        return sellerAmounts;
    }

    public Binding binding(long groupId) {
        return entities
                .createQuery(
                        """
                        select r.remotePaymentId, r.pgOrderId, r.pgProvider, r.paymentStatus, r.approvedAt
                        from OrderPaymentRelay r where r.paymentGroupId = :id
                        """,
                        Binding.class)
                .setParameter("id", groupId)
                .getResultList()
                .stream()
                .findFirst()
                .orElse(null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void bindPreparedPayment(long groupId, Created result) {
        var prior = Objects.requireNonNull(binding(groupId));
        if (prior.paymentId() != null) {
            if (!prior.paymentId().equals(result.paymentId())) throw conflict("원결제 ID가 변경되었습니다.");
            // 준비는 첫 연결만 저장한다. 늦은 재응답이 새 checkout·확정 결과를 덮지 않는다.
            return;
        }
        String pgProvider;
        if (result.pgOrderId() == null) {
            pgProvider = null;
        } else {
            if (!isKnownPgProvider(result.pgProvider())) throw conflict("지원하지 않는 결제 PG입니다.");
            pgProvider = result.pgProvider();
        }
        entities.createQuery(
                        """
                        update OrderPaymentRelay
                        set remotePaymentId = :paymentId, pgOrderId = :pgOrderId, pgProvider = :pgProvider, paymentStatus = :status
                        where paymentGroupId = :groupId and remotePaymentId is null and approvedAt is null
                        """)
                .setParameter("paymentId", result.paymentId())
                .setParameter("pgOrderId", result.pgOrderId())
                .setParameter("pgProvider", pgProvider)
                .setParameter("status", result.status())
                .setParameter("groupId", groupId)
                .executeUpdate();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void updatePgOrderId(long groupId, String pgOrderId, String pgProvider) {
        if (pgOrderId == null || !isKnownPgProvider(pgProvider))
            throw conflict("지원하지 않는 결제 PG입니다.");
        entities.createQuery(
                        """
                        update OrderPaymentRelay
                        set pgOrderId = :pgOrderId, pgProvider = :pgProvider, paymentStatus = 'CREATED'
                        where paymentGroupId = :groupId and approvedAt is null
                        """)
                .setParameter("pgOrderId", pgOrderId)
                .setParameter("pgProvider", pgProvider)
                .setParameter("groupId", groupId)
                .executeUpdate();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void closeDeclinedCheckout(long groupId) {
        entities.createQuery(
                        """
                        update OrderPaymentRelay
                        set paymentStatus = 'DECLINED', pgOrderId = null, pgProvider = null, approvalSendStartedAt = null
                        where paymentGroupId = :groupId and approvedAt is null
                        """)
                .setParameter("groupId", groupId)
                .executeUpdate();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void updatePaymentStatus(long groupId, String paymentStatus) {
        // 늦은 미확정 응답은 거절을 되돌리지 않는다. 이후에 도착한 승인 결과는 별도로 반영한다.
        entities.createQuery(
                        "UPDATE OrderPaymentRelay SET paymentStatus=:status WHERE paymentGroupId=:groupId AND approvedAt IS NULL AND paymentStatus<>'DECLINED'")
                .setParameter("status", paymentStatus)
                .setParameter("groupId", groupId)
                .executeUpdate();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordPaymentApproval(long groupId, Instant approvedAt) {
        entities.createQuery(
                        "UPDATE OrderPaymentRelay SET paymentStatus='APPROVED',approvedAt=:approvedAt WHERE paymentGroupId=:groupId AND approvedAt IS NULL")
                .setParameter("approvedAt", approvedAt)
                .setParameter("groupId", groupId)
                .executeUpdate();
    }

    public long paymentGroupIdForDelivery(long deliveryId) {
        return entities.createQuery(
                        "SELECT paymentGroupId FROM PaymentDeliveryRequest WHERE id=:id",
                        Long.class)
                .setParameter("id", deliveryId)
                .getSingleResult();
    }

    // 결제 시도만 하고 끝난 FAILED·EXPIRED와 결제 전 취소된 CANCELLED는 보상·늦은 승인 환불처럼 돈이 오간 흔적이 있을 때만 보인다.
    // 보상 완료로 CANCELLED가 된 주문서는 시스템 보상 의도가 있으므로 그대로 보인다.
    private static final String LISTED_ORDER_SHEETS =
            """
            from PaymentGroup g
            where g.memberId = :memberId and g.policyVersion = 1
              and exists (select 1 from OrderPaymentRelay r where r.paymentGroupId = g.id)
              and not (g.status in :unpaidClosedStatuses
                and not exists (
                    select 1 from CoreRefundIntent i
                    where i.groupId = g.id and i.purpose = 'SYSTEM_COMPENSATION')
                and not exists (
                    select 1 from PaymentRelayRefund f where f.paymentGroupId = g.id))
            """;

    public Page<PaymentGroup> findListedOrderSheets(String memberId, Pageable pageable) {
        var unpaidClosedStatuses =
                List.of(OrderStatus.FAILED, OrderStatus.EXPIRED, OrderStatus.CANCELLED);
        var content =
                entities.createQuery(
                                "select g "
                                        + LISTED_ORDER_SHEETS
                                        + " order by g.createdAt desc, g.id desc",
                                PaymentGroup.class)
                        .setParameter("memberId", memberId)
                        .setParameter("unpaidClosedStatuses", unpaidClosedStatuses)
                        .setFirstResult((int) pageable.getOffset())
                        .setMaxResults(pageable.getPageSize())
                        .getResultList();
        long total =
                entities.createQuery("select count(g) " + LISTED_ORDER_SHEETS, Long.class)
                        .setParameter("memberId", memberId)
                        .setParameter("unpaidClosedStatuses", unpaidClosedStatuses)
                        .getSingleResult();
        return new PageImpl<>(content, pageable, total);
    }

    public String refundStatus(long groupId) {
        var rows =
                entities.createQuery(
                                "SELECT status FROM PaymentRelayRefund WHERE paymentGroupId=:groupId",
                                String.class)
                        .setParameter("groupId", groupId)
                        .getResultList();
        if (rows.isEmpty()) {
            return null;
        }
        return rows.getFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean recordRefundResult(
            long groupId,
            String refundRequestId,
            String resultStatus,
            Instant completedAt,
            String failureCode) {
        var storedStatuses =
                entities.createQuery(
                                "SELECT status FROM PaymentRelayRefund WHERE refundRequestId=:refundRequestId AND paymentGroupId=:groupId",
                                String.class)
                        .setParameter("refundRequestId", refundRequestId)
                        .setParameter("groupId", groupId)
                        .getResultList();
        if (storedStatuses.isEmpty()) throw conflict("저장된 환불 요청이 없습니다.");
        String previousStatus = storedStatuses.getFirst();
        if (!"REQUESTED".equals(previousStatus)) {
            if (!resultStatus.equals(previousStatus)) throw conflict("이미 확정한 환불 결과와 다릅니다.");
            return false;
        }
        entities.createQuery(
                        "UPDATE PaymentRelayRefund SET status=:status,completedAt=:completedAt,failureCode=:failureCode WHERE refundRequestId=:refundRequestId AND status='REQUESTED'")
                .setParameter("status", resultStatus)
                .setParameter("completedAt", completedAt)
                .setParameter("failureCode", failureCode)
                .setParameter("refundRequestId", refundRequestId)
                .executeUpdate();
        return true;
    }

    public record Binding(
            Long paymentId,
            String pgOrderId,
            String pgProvider,
            String status,
            Instant approvedAt) {}

    private static BusinessException conflict(String message) {
        return new BusinessException(ErrorCode.CONFLICT, message);
    }
}
