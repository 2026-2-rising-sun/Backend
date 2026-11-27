package com.shoppinglive.commercecore.payment.repository;

import com.shoppinglive.commercecore.order.entity.OrderStatus;
import com.shoppinglive.commercecore.order.entity.PaymentGroup;
import com.shoppinglive.commercecore.payment.dto.*;
import com.shoppinglive.commercecore.payment.entity.RefundStatus;
import com.shoppinglive.commercecore.payment.relay.PaymentRelayStore;
import com.shoppinglive.commercecore.payment.service.RefundIntentStore;
import com.shoppinglive.commercecore.payment.service.RefundWindowPolicy;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Repository;

@Repository
public class RefundQueryRepository {
    private final EntityManager entities;
    private final PaymentRelayStore relay;
    private final RefundIntentStore intents;

    public RefundQueryRepository(
            EntityManager entities, PaymentRelayStore relay, RefundIntentStore intents) {
        this.entities = entities;
        this.relay = relay;
        this.intents = intents;
    }

    public List<RefundableTarget> sheetTargets(PaymentGroup group) {
        String groupReason = refundRestriction(group);
        return entities
                .createQuery(
                        """
          select o.id, o.sourceCartItemId, o.productNameSnapshot, o.quantity, o.unitPrice, o.payableAmount,
                 sum(case when r.status=SUCCESS then coalesce(t.quantity,0) else 0 end),
                 sum(case when r.status in (PROCESSING, UNKNOWN) then coalesce(t.quantity,0) else 0 end),
                 sum(case when r.status in (SUCCESS,PROCESSING,UNKNOWN) then t.refundAmount else 0L end)
          from Order o left join RefundTargetOrder t on t.orderId = o.id
          left join RefundRequest r on r.id=t.refundRequestId
          where o.paymentGroup.id=:groupId
          group by o.id,o.sourceCartItemId,o.productNameSnapshot,o.quantity,o.unitPrice,o.payableAmount
          order by o.id
          """,
                        SheetBalance.class)
                .setParameter("groupId", group.getId())
                .getResultList()
                .stream()
                .map(row -> row.view(groupReason))
                .toList();
    }

    private String refundRestriction(PaymentGroup group) {
        if (intents.fenced(group.getId())) return "SYSTEM_COMPENSATION";
        if (group.getStatus() != OrderStatus.PAID
                && group.getStatus() != OrderStatus.PARTIALLY_REFUNDED)
            return "PAYMENT_NOT_COMPLETED";
        var binding = relay.binding(group.getId());
        if (binding == null
                || binding.approvedAt() == null
                || !RefundWindowPolicy.isOpen(Instant.now(), binding.approvedAt()))
            return "REFUND_WINDOW_EXPIRED";
        return null;
    }

    private record SheetBalance(
            Long id,
            Long cartId,
            String product,
            Integer quantity,
            Long price,
            Long payable,
            Long succeeded,
            Long held,
            Long committed) {
        RefundableTarget view(String restriction) {
            int available = Math.toIntExact(quantity - succeeded - held);
            String reason =
                    restriction == null && available <= 0 ? "ALREADY_REQUESTED" : restriction;
            long remaining = payable - committed;
            return new RefundableTarget(
                    id,
                    cartId,
                    product,
                    quantity,
                    remaining,
                    reason == null,
                    reason,
                    price,
                    Math.toIntExact(succeeded),
                    Math.toIntExact(held),
                    available,
                    remaining);
        }
    }

    public List<Long> requestedOrderIds(Long groupId) {
        return entities.createQuery(
                        """
              select t.orderId from RefundTargetOrder t join RefundRequest r on r.id=t.refundRequestId
               where r.groupId=:groupId and r.status<>FAILED
              """,
                        Long.class)
                .setParameter("groupId", groupId)
                .getResultList();
    }

    public record RequestRow(
            Long id,
            Long groupId,
            Long amount,
            RefundStatus status,
            Instant requestedAt,
            Instant resolvedAt,
            Integer retryCount,
            Instant nextActionAt,
            String kafkaRequestId) {}

    private TypedQuery<RequestRow> requests(String clause) {
        return entities.createQuery(
                """
            select r.id, r.groupId, r.refundAmount, r.status, r.requestedAt, r.resolvedAt,
                   cast(r.retryCount as Integer), r.nextActionAt, i.id
              from RefundRequest r left join CoreRefundIntent i on i.userId=r.id
            """
                        + clause,
                RequestRow.class);
    }

    public List<RequestRow> requests(Long groupId) {
        return requests("where r.groupId=:id order by r.requestedAt desc,r.id desc")
                .setParameter("id", groupId)
                .getResultList();
    }

    public RequestRow ownedRequest(long requestId, long groupId, String memberId) {
        return requests("where r.id = :id and r.groupId = :groupId and r.memberId = :member")
                .setParameter("id", requestId)
                .setParameter("groupId", groupId)
                .setParameter("member", memberId)
                .getResultList()
                .stream()
                .findFirst()
                .orElse(null);
    }

    public List<RequestRow> sellerRequests(String sellerId, int size, long offset) {
        // 페이지 번호와 크기의 곱은 JPA의 int 페이지 시작 위치를 넘을 수 있다.
        List<Long> ids =
                entities.createNativeQuery(
                                """
            select r.id from refund_request r
            where exists (select 1 from refund_target_order t where t.refund_request_id=r.id and t.seller_id_snapshot=:seller)
            order by r.id desc limit :size offset :offset
            """,
                                Long.class)
                        .setParameter("seller", sellerId)
                        .setParameter("size", size)
                        .setParameter("offset", offset)
                        .getResultList();
        if (ids.isEmpty()) return List.of();
        return requests("where r.id in :ids order by r.id desc")
                .setParameter("ids", ids)
                .getResultList();
    }

    public RequestRow sellerRequest(long requestId, String sellerId) {
        return requests(
                        """
                        where r.id = :id and exists (
                            select 1 from RefundTargetOrder t
                            where t.refundRequestId = r.id and t.sellerIdSnapshot = :seller)
                        """)
                .setParameter("id", requestId)
                .setParameter("seller", sellerId)
                .getResultList()
                .stream()
                .findFirst()
                .orElse(null);
    }

    public RequestRow request(long id) {
        return requests("where r.id=:id").setParameter("id", id).getResultList().stream()
                .findFirst()
                .orElse(null);
    }

    private record TargetRow(
            Long requestId,
            Long cartId,
            Long orderId,
            Long productId,
            String productName,
            Integer quantity,
            Long refundAmount) {
        RefundTarget target() {
            return new RefundTarget(
                    cartId, orderId, productId, productName, quantity, refundAmount);
        }
    }

    private TypedQuery<TargetRow> targets(String where) {
        return entities.createQuery(
                """
          select t.refundRequestId, o.sourceCartItemId, t.orderId, t.productIdSnapshot, o.productNameSnapshot,
                 coalesce(t.quantity, o.quantity), t.refundAmount
          from RefundTargetOrder t join Order o on o.id = t.orderId
          """
                        + where
                        + " order by t.refundRequestId,t.orderId",
                TargetRow.class);
    }

    public List<RefundTarget> targets(long id) {
        return targets("where t.refundRequestId=:id")
                .setParameter("id", id)
                .getResultList()
                .stream()
                .map(TargetRow::target)
                .toList();
    }

    public List<RefundTarget> sellerTargets(long id, String sellerId) {
        return sellerTargetsByRequestIds(List.of(id), sellerId).getOrDefault(id, List.of());
    }

    public Map<Long, List<RefundTarget>> targetsForGroup(long groupId) {
        return byRequest(
                targets("join RefundRequest r on r.id=t.refundRequestId where r.groupId=:id")
                        .setParameter("id", groupId));
    }

    public Map<Long, List<RefundTarget>> sellerTargetsByRequestIds(
            List<Long> ids, String sellerId) {
        if (ids.isEmpty()) return Map.of();
        return byRequest(
                targets("where t.refundRequestId in :ids and t.sellerIdSnapshot=:seller")
                        .setParameter("ids", ids)
                        .setParameter("seller", sellerId));
    }

    private Map<Long, List<RefundTarget>> byRequest(TypedQuery<TargetRow> query) {
        Map<Long, List<RefundTarget>> result = new HashMap<>();
        for (var row : query.getResultList())
            result.computeIfAbsent(row.requestId(), key -> new ArrayList<>()).add(row.target());
        return result;
    }

    public long cumulativeAmount(long groupId) {
        return cumulativeAmounts(List.of(groupId)).getOrDefault(groupId, 0L);
    }

    public long sellerCumulativeAmount(long groupId, String sellerId) {
        return sellerCumulativeAmounts(List.of(groupId), sellerId).getOrDefault(groupId, 0L);
    }

    private record GroupAmount(Long groupId, Long amount) {}

    public Map<Long, Long> cumulativeAmounts(List<Long> groupIds) {
        if (groupIds.isEmpty()) return Map.of();
        return amounts(
                entities.createQuery(
                                "select r.groupId, sum(r.refundAmount) from RefundRequest r where r.groupId in :ids and r.status=SUCCESS group by r.groupId",
                                GroupAmount.class)
                        .setParameter("ids", groupIds));
    }

    public Map<Long, Long> sellerCumulativeAmounts(List<Long> groupIds, String sellerId) {
        if (groupIds.isEmpty()) return Map.of();
        return amounts(
                entities.createQuery(
                                """
          select r.groupId, sum(t.refundAmount) from RefundRequest r join RefundTargetOrder t on t.refundRequestId=r.id
          where r.groupId in :ids and r.status=SUCCESS and t.sellerIdSnapshot=:seller group by r.groupId
          """,
                                GroupAmount.class)
                        .setParameter("ids", groupIds)
                        .setParameter("seller", sellerId));
    }

    private Map<Long, Long> amounts(TypedQuery<GroupAmount> query) {
        Map<Long, Long> result = new HashMap<>();
        for (var row : query.getResultList()) result.put(row.groupId(), row.amount());
        return result;
    }
}
