package com.shoppinglive.commercecore.payment.relay;

import static com.shoppinglive.commercecore.payment.relay.PaymentRelayContract.*;

import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.PaymentGroup;
import com.shoppinglive.common.core.*;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.*;

@Repository
public class PaymentRelayStore {
    private final EntityManager entities;

    public PaymentRelayStore(EntityManager entities) {
        this.entities = entities;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void snapshot(PaymentGroup group, List<Order> items, BigDecimal rate) {
        var sellers = new TreeMap<String, List<Order>>();
        for (Order item : items) {
            UUID.fromString(item.getSellerIdSnapshot());
            sellers.computeIfAbsent(item.getSellerIdSnapshot(), key -> new ArrayList<>()).add(item);
        }
        int sequence = 0;
        long sum = 0;
        for (var entry : sellers.entrySet()) {
            long total = 0, discount = 0;
            for (Order item : entry.getValue()) {
                total = Math.addExact(total, item.getTotalAmount());
                discount = Math.addExact(discount, item.getDiscountAmount());
            }
            long payable = total - discount;
            if (payable <= 0)
                throw new BusinessException(
                        ErrorCode.INVALID_REQUEST, "새 Payment 계약은 판매자별 실결제액이 양수여야 합니다.");
            entities.persist(
                    new SellerOrderSnapshot(
                            group.getId(),
                            group.getGroupNumber() + "-S" + (++sequence),
                            entry.getKey(),
                            total,
                            discount,
                            rate));
            sum = Math.addExact(sum, payable);
        }
        if (sum != group.getPayableAmount())
            throw new IllegalStateException("판매자별 결제 합계가 주문과 다릅니다.");
        entities.persist(new OrderPaymentRelay(group.getId()));
    }

    public Create creation(PaymentGroup group) {
        var sellers =
                entities.createQuery(
                                """
                   select new com.shoppinglive.commercecore.payment.relay.PaymentRelayContract$SellerAmount(
                       s.sellerOrderNumber, s.sellerId, s.payableAmount, s.commissionRate)
                   from SellerOrderSnapshot s where s.paymentGroupId=:id order by s.sellerId
                   """,
                                SellerAmount.class)
                        .setParameter("id", group.getId())
                        .getResultList();
        if (sellers.isEmpty()) throw new IllegalStateException("저장된 판매자 주문이 없습니다.");
        return new Create(
                group.getGroupNumber(),
                group.getMemberId(),
                group.getPayableAmount(),
                group.getExpiresAt(),
                sellers);
    }

    public Binding binding(long groupId) {
        return entities
                .createQuery(
                        """
                        select r.paymentGroupId, r.remotePaymentId, r.pgOrderId, r.paymentStatus, r.approvedAt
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
    public void prepared(long groupId, Created result) {
        var prior = Objects.requireNonNull(binding(groupId));
        if (prior.paymentId() != null) {
            if (!prior.paymentId().equals(result.paymentId())) throw conflict("원결제 ID가 변경되었습니다.");
            // 준비는 첫 연결만 저장한다. 늦은 재응답이 새 checkout·확정 결과를 덮지 않는다.
            return;
        }
        entities.createQuery(
                        """
                        update OrderPaymentRelay set remotePaymentId = :paymentId, pgOrderId = :pgOrderId, paymentStatus = :status
                        where paymentGroupId = :groupId and remotePaymentId is null and approvedAt is null
                        """)
                .setParameter("paymentId", result.paymentId())
                .setParameter("pgOrderId", result.pgOrderId())
                .setParameter("status", result.status())
                .setParameter("groupId", groupId)
                .executeUpdate();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void checkout(long groupId, String pgOrderId) {
        entities.createQuery(
                        "UPDATE OrderPaymentRelay SET pgOrderId=:pgOrderId WHERE paymentGroupId=:groupId AND approvedAt IS NULL")
                .setParameter("pgOrderId", pgOrderId)
                .setParameter("groupId", groupId)
                .executeUpdate();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void status(long groupId, String status) {
        // 늦은 미확정 응답은 거절을 되돌리지 않는다. 진짜 늦은 승인은 approved에서 별도로 반영한다.
        entities.createQuery(
                        "UPDATE OrderPaymentRelay SET paymentStatus=:status WHERE paymentGroupId=:groupId AND approvedAt IS NULL AND paymentStatus<>'DECLINED'")
                .setParameter("status", status)
                .setParameter("groupId", groupId)
                .executeUpdate();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void approved(long groupId, Instant approvedAt) {
        entities.createQuery(
                        "UPDATE OrderPaymentRelay SET paymentStatus='APPROVED',approvedAt=:approvedAt WHERE paymentGroupId=:groupId AND approvedAt IS NULL")
                .setParameter("approvedAt", approvedAt)
                .setParameter("groupId", groupId)
                .executeUpdate();
    }

    public long deliveryGroup(long id) {
        return entities.createQuery(
                        "SELECT paymentGroupId FROM PaymentDeliveryRequest WHERE id=:id",
                        Long.class)
                .setParameter("id", id)
                .getSingleResult();
    }

    public String refundStatus(long groupId) {
        var rows =
                entities.createQuery(
                                "SELECT status FROM PaymentRelayRefund WHERE paymentGroupId=:groupId",
                                String.class)
                        .setParameter("groupId", groupId)
                        .getResultList();
        return rows.isEmpty() ? null : rows.getFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean refund(
            long groupId, String key, String status, Instant completedAt, String failureCode) {
        var rows =
                entities.createQuery(
                                "SELECT status FROM PaymentRelayRefund WHERE refundRequestId=:key AND paymentGroupId=:groupId",
                                String.class)
                        .setParameter("key", key)
                        .setParameter("groupId", groupId)
                        .getResultList();
        if (rows.isEmpty()) throw conflict("저장된 환불 요청이 없습니다.");
        String previous = rows.getFirst();
        if (!"REQUESTED".equals(previous)) {
            if (!status.equals(previous)) throw conflict("이미 확정한 환불 결과와 다릅니다.");
            return false;
        }
        entities.createQuery(
                        "UPDATE PaymentRelayRefund SET status=:status,completedAt=:completedAt,failureCode=:failureCode WHERE refundRequestId=:key AND status='REQUESTED'")
                .setParameter("status", status)
                .setParameter("completedAt", completedAt)
                .setParameter("failureCode", failureCode)
                .setParameter("key", key)
                .executeUpdate();
        return true;
    }

    public record Binding(
            Long groupId, Long paymentId, String pgOrderId, String status, Instant approvedAt) {}

    private static BusinessException conflict(String message) {
        return new BusinessException(ErrorCode.CONFLICT, message);
    }
}
