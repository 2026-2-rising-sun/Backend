package com.shoppinglive.commercecore.payment.service;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.shoppinglive.commercecore.coupon.service.CouponReservationService;
import com.shoppinglive.commercecore.order.entity.*;
import com.shoppinglive.commercecore.order.event.PaymentGroupEventPublisher;
import com.shoppinglive.commercecore.order.repository.*;
import com.shoppinglive.commercecore.order.service.PurchaseGuard;
import com.shoppinglive.commercecore.payment.dto.*;
import com.shoppinglive.commercecore.payment.entity.CoreRefundIntent;
import com.shoppinglive.commercecore.payment.entity.RefundRequest;
import com.shoppinglive.commercecore.payment.entity.RefundResultEvent;
import com.shoppinglive.commercecore.payment.entity.RefundStatus;
import com.shoppinglive.commercecore.payment.entity.RefundTargetOrder;
import com.shoppinglive.commercecore.payment.relay.*;
import com.shoppinglive.commercecore.sku.service.SkuService;
import com.shoppinglive.common.core.*;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.outbox.EventOutbox;
import jakarta.persistence.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;

/** 신규 주문서의 공통 Kafka 환불. 외부 금전 실행과 로컬 자원 반영을 분리한다. */
@Service
public class KafkaRefundService {
    public record RequestResult(RefundView refund, boolean created) {}

    private final PaymentGroupRepository groups;
    private final OrderJpaRepository orders;
    private final PurchaseGuard guard;
    private final TransactionTemplate tx;
    private final ObjectMapper mapper;
    private final EventOutbox outbox;
    private final PaymentRelayStore relay;
    private final RefundIntentStore intents;
    private final RefundQueryService queries;
    private final SkuService skus;
    private final CouponReservationService coupons;
    private final OrderPaymentResultApplier outcomes;
    private final PaymentGroupEventPublisher events;
    @PersistenceContext private EntityManager em;

    public KafkaRefundService(
            PaymentGroupRepository groups,
            OrderJpaRepository orders,
            PurchaseGuard guard,
            TransactionTemplate tx,
            ObjectMapper mapper,
            EventOutbox outbox,
            PaymentRelayStore relay,
            RefundIntentStore intents,
            RefundQueryService queries,
            SkuService skus,
            CouponReservationService coupons,
            OrderPaymentResultApplier outcomes,
            PaymentGroupEventPublisher events) {
        this.groups = groups;
        this.orders = orders;
        this.guard = guard;
        this.tx = tx;
        this.mapper = mapper;
        this.outbox = outbox;
        this.relay = relay;
        this.intents = intents;
        this.queries = queries;
        this.skus = skus;
        this.coupons = coupons;
        this.outcomes = outcomes;
        this.events = events;
    }

    public boolean supports(String member, String number) {
        return owned(member, number).isOrderSheet();
    }

    public RequestResult request(String member, String number, String key, RefundSelection input) {
        if (key == null || key.isBlank() || key.length() > 64)
            throw invalid("Idempotency-Key는 1~64자여야 합니다.");
        var found = owned(member, number);
        guard.ensure(member);
        return tx.execute(
                t -> {
                    guard.lock(member);
                    var group = locked(found.getId());
                    String fingerprint = hash(group.getId() + ":" + json(input));
                    var existing =
                            em.createQuery(
                                            "select r.id, r.requestFingerprint from RefundRequest r where r.memberId=:member and r.idempotencyKey=:key",
                                            ExistingRequest.class)
                                    .setParameter("member", member)
                                    .setParameter("key", key)
                                    .getResultList();
                    if (!existing.isEmpty()) {
                        require(
                                fingerprint.equals(existing.getFirst().fingerprint()),
                                "같은 키의 환불 원문이 다릅니다.");
                        return new RequestResult(
                                queries.load(existing.getFirst().id(), number), false);
                    }
                    require(group.isOrderSheet(), "신규 주문서 환불만 지원합니다.");
                    require(!intents.fenced(group.getId()), "시스템 보상 중에는 사용자 환불을 접수할 수 없습니다.");
                    require(
                            Set.of(OrderStatus.PAID, OrderStatus.PARTIALLY_REFUNDED)
                                    .contains(group.getStatus()),
                            "결제 완료된 주문만 환불할 수 있습니다.");
                    var binding = relay.binding(group.getId());
                    require(
                            binding != null
                                    && binding.paymentId() != null
                                    && binding.approvedAt() != null
                                    && RefundWindowPolicy.isOpen(
                                            Instant.now(), binding.approvedAt()),
                            "환불 가능 결제 이력이나 기간을 확인할 수 없습니다.");
                    var targets = refundTargets(group, input);
                    long amount =
                            targets.stream().mapToLong(Target::amount).reduce(0L, Math::addExact);
                    require(
                            input.expectedAmount() == null || input.expectedAmount() == amount,
                            "예상 환불 금액이 서버 계산과 다릅니다.");
                    Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
                    String uuid = UUID.randomUUID().toString();
                    var request =
                            new RefundRequest(group.getId(), member, key, fingerprint, amount, now);
                    em.persist(request);
                    long id = request.getId();
                    for (var target : targets) {
                        em.persist(
                                new RefundTargetOrder(
                                        id,
                                        target.order(),
                                        target.quantity(),
                                        target.amount(),
                                        now));
                    }
                    save(
                            group,
                            id,
                            payload(
                                    group,
                                    uuid,
                                    "USER_REFUND",
                                    "CUSTOMER_REQUEST",
                                    binding.paymentId(),
                                    targets,
                                    now));
                    return new RequestResult(queries.load(id, number), true);
                });
    }

    private List<Target> refundTargets(PaymentGroup group, RefundSelection input) {
        var ordersInGroup = orders.findByPaymentGroupIdOrderByIdAsc(group.getId());
        var balances = committed(group.getId());
        var quantities = selectedQuantities(ordersInGroup, balances, input);
        require(!quantities.isEmpty(), "환불 가능한 잔여 수량이 없습니다.");
        List<Target> targets = new ArrayList<>();
        for (var order : ordersInGroup) {
            var quantity = quantities.get(order.getId());
            if (quantity == null) continue;
            var balance = balance(balances, order);
            require(quantity > 0 && quantity <= balance.remaining(order), "잔여 환불 수량을 초과했습니다.");
            require(
                    Set.of(OrderStatus.PAID, OrderStatus.PARTIALLY_REFUNDED)
                            .contains(order.getStatus()),
                    "항목을 환불할 수 없는 상태입니다.");
            long available = order.getPayableAmount() - balance.amount();
            targets.add(
                    new Target(
                            order,
                            quantity,
                            OrderRefundAmounts.refund(order.getUnitPrice(), quantity, available)));
        }
        return targets;
    }

    private Map<Long, Integer> selectedQuantities(
            List<Order> all, Map<Long, Committed> balances, RefundSelection input) {
        Map<Long, Integer> selected = new HashMap<>();
        if (input.mode().equals("ALL"))
            for (var o : all) {
                int remaining = balance(balances, o).remaining(o);
                if (remaining > 0) selected.put(o.getId(), remaining);
            }
        else if (input.mode().equals("ITEMS"))
            for (var item : input.items()) {
                var o =
                        all.stream()
                                .filter(v -> v.getId() == item.orderId())
                                .findFirst()
                                .orElseThrow(() -> missing("주문 항목을 찾을 수 없습니다."));
                selected.put(
                        o.getId(),
                        item.quantity() == null
                                ? balance(balances, o).remaining(o)
                                : item.quantity());
            }
        else
            for (long cart : input.cartItemIds()) {
                var matches =
                        all.stream()
                                .filter(o -> Objects.equals(o.getSourceCartItemId(), cart))
                                .toList();
                if (matches.isEmpty()) throw missing("장바구니 출처를 찾을 수 없습니다.");
                require(matches.size() == 1, "장바구니 출처가 모호합니다.");
                var o = matches.getFirst();
                selected.put(o.getId(), balance(balances, o).remaining(o));
            }
        return selected;
    }

    /** 승인 작업 응답 유실 또는 닫힌 주문의 늦은 승인에서만 호출한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void compensateLocked(PaymentGroup group, String reason) {
        if (intents.fenced(group.getId())
                || Set.of(
                                OrderStatus.PAID,
                                OrderStatus.PARTIALLY_REFUNDED,
                                OrderStatus.CANCEL_PENDING,
                                OrderStatus.REFUNDED)
                        .contains(group.getStatus())) return;
        var binding = relay.binding(group.getId());
        require(binding != null && binding.paymentId() != null, "결제 ID가 없는 보상 요청은 만들 수 없습니다.");
        // 결제 대기 주문은 승인 응답 유실로 보상할 수 없다. 상태를 바꾸지 않고 원문만 남지 않게 막는다.
        require(group.getStatus() != OrderStatus.PENDING_PAYMENT, "결제 대기 주문은 보상할 수 없습니다.");
        require(
                em.createQuery(
                                "select count(r) = 0 from PaymentRelayRefund r where r.paymentGroupId = :id",
                                Boolean.class)
                        .setParameter("id", group.getId())
                        .getSingleResult(),
                "기존 보상 원문은 별도 복구가 필요합니다.");
        if (group.getStatus() == OrderStatus.PAYMENT_CONFIRMING) {
            for (var item : orders.findByPaymentGroupIdOrderByIdAsc(group.getId()))
                require(
                        orders.transitionStatus(
                                        item.getId(),
                                        group.getStatus(),
                                        OrderStatus.COMPENSATION_PENDING)
                                == 1,
                        "보상 대기 항목 상태가 다릅니다.");
            group.transition(OrderStatus.COMPENSATION_PENDING);
            groups.saveAndFlush(group);
        }
        var targets =
                orders.findByPaymentGroupIdOrderByIdAsc(group.getId()).stream()
                        .map(o -> new Target(o, o.getQuantity(), o.getPayableAmount()))
                        .toList();
        save(
                group,
                null,
                payload(
                        group,
                        UUID.randomUUID().toString(),
                        "SYSTEM_COMPENSATION",
                        reason,
                        binding.paymentId(),
                        targets,
                        Instant.now().truncatedTo(ChronoUnit.MICROS)));
    }

    private ObjectNode payload(
            PaymentGroup group,
            String id,
            String purpose,
            String reason,
            Long paymentId,
            List<Target> targets,
            Instant now) {
        ObjectNode payload = mapper.createObjectNode();
        payload.put("refundRequestId", id).put("orderRef", group.getGroupNumber());
        payload.put("paymentId", paymentId);
        payload.put("purpose", purpose)
                .put("reason", reason)
                .put("currency", "KRW")
                .put(
                        "amount",
                        targets.stream().mapToLong(Target::amount).reduce(0, Math::addExact));
        ArrayNode items = payload.putArray("items");
        var sellers =
                em.createQuery(
                                "select s.sellerId,s.sellerOrderNumber from SellerOrderSnapshot s where s.paymentGroupId=:id order by s.sellerOrderNumber",
                                SellerOrder.class)
                        .setParameter("id", group.getId())
                        .getResultList();
        for (var seller : sellers) {
            var parts =
                    targets.stream()
                            .filter(
                                    v ->
                                            Objects.equals(
                                                    v.order().getSellerIdSnapshot(), seller.id()))
                            .sorted(Comparator.comparing(v -> v.order().getId()))
                            .toList();
            if (parts.isEmpty()) continue;
            var item = items.addObject();
            item.put("sellerOrderNumber", seller.number())
                    .put(
                            "amount",
                            parts.stream().mapToLong(Target::amount).reduce(0, Math::addExact));
            var children = item.putArray("orderItems");
            for (var p : parts)
                children.addObject()
                        .put("orderItemId", p.order().getId())
                        .put("quantity", p.quantity())
                        .put("amount", p.amount());
        }
        require(
                items.size() > 0
                        && items.findValues("orderItems").stream().mapToInt(JsonNode::size).sum()
                                == targets.size(),
                "판매자 주문 원문이 대상과 다릅니다.");
        payload.put("requestedAt", now.toString());
        return payload;
    }

    private void save(PaymentGroup group, Long userId, ObjectNode payload) {
        em.persist(
                new CoreRefundIntent(
                        payload.path("refundRequestId").asText(),
                        group.getId(),
                        userId,
                        payload.path("purpose").asText(),
                        json(payload)));
        outbox.append(
                "commerce.refund.requests.v1",
                EventEnvelope.create(
                        "RefundRequested",
                        1,
                        "commercecore-service",
                        group.getGroupNumber(),
                        Instant.now(),
                        payload));
    }

    public boolean result(String key, JsonNode incoming) {
        JsonNode event = tree(json(incoming));
        contract(
                event.path("eventType").asText().equals("RefundResultRecorded")
                        && event.path("schemaVersion").isInt()
                        && event.path("schemaVersion").intValue() == 1
                        && event.path("source").asText().equals("payment-service"),
                "환불 결과 봉투가 올바르지 않습니다.");
        uuid(event.path("eventId"));
        instant(event.path("occurredAt"));
        contract(event.isObject() && event.size() == 7, "환불 결과 봉투 필드가 올바르지 않습니다.");
        JsonNode result = event.path("payload");
        Set<String> resultFields =
                Set.of(
                        "refundRequestId",
                        "orderRef",
                        "paymentId",
                        "purpose",
                        "reason",
                        "currency",
                        "amount",
                        "items",
                        "requestedAt",
                        "executionId",
                        "resultVersion",
                        "status",
                        "refundedAmount",
                        "resolvedAt",
                        "nextActionAt",
                        "failureCode");
        contract(result.isObject(), "환불 결과 본문이 필요합니다.");
        result.fieldNames()
                .forEachRemaining(
                        field -> contract(resultFields.contains(field), "지원하지 않는 결과 필드입니다."));
        for (String field : resultFields)
            if (!field.equals("paymentId")) contract(result.has(field), "필수 결과 필드가 없습니다: " + field);
        contract(
                result.path("failureCode").isNull()
                        || result.path("failureCode").isTextual()
                                && !result.path("failureCode").asText().isBlank()
                                && result.path("failureCode").asText().length() <= 100,
                "실패 사유 형식이 올바르지 않습니다.");
        String requestId = result.path("refundRequestId").asText();
        contract(
                result.path("refundRequestId").isTextual()
                        && result.path("refundRequestId").asText().matches("[A-Za-z0-9_-]{1,64}"),
                "환불 요청 ID 형식이 올바르지 않습니다.");
        contract(
                key != null
                        && key.equals(event.path("aggregateId").asText())
                        && key.equals(result.path("orderRef").asText()),
                "환불 결과 키가 주문과 다릅니다.");
        var found =
                em.createQuery(
                                "select i.groupId from CoreRefundIntent i where i.id=:id",
                                Long.class)
                        .setParameter("id", requestId)
                        .getResultList();
        contract(!found.isEmpty(), "저장된 환불 요청이 없습니다.");
        var group = groups.findById(found.getFirst()).orElseThrow();
        guard.ensure(group.getMemberId());
        return tx.execute(
                t -> {
                    guard.lock(group.getMemberId());
                    var locked = locked(group.getId());
                    return applyLocked(locked, event, result);
                });
    }

    private boolean applyLocked(PaymentGroup group, JsonNode event, JsonNode result) {
        String id = result.path("refundRequestId").asText();
        var row = em.find(CoreRefundIntent.class, id, LockModeType.PESSIMISTIC_WRITE);
        JsonNode request = tree(row.getRequestPayload());
        validateOriginal(request, result);
        ((ObjectNode) result).set("items", normalizeItems(result.path("items")));
        if (!request.has("paymentId") && result.hasNonNull("paymentId")) {
            var binding = relay.binding(group.getId());
            require(
                    binding != null
                            && Objects.equals(
                                    binding.paymentId(), result.path("paymentId").longValue()),
                    "새 원결제 ID를 저장된 연결에서 확인할 수 없습니다.");
        }
        String status = result.path("status").asText();
        require(
                Set.of("UNKNOWN", "SUCCEEDED", "FAILED", "NO_CHARGE").contains(status),
                "지원하지 않는 환불 결과 상태입니다.");
        uuid(result.path("executionId"));
        long version = positive(result.path("resultVersion"));
        long refunded = nonnegative(result.path("refundedAmount"));
        boolean system = request.path("purpose").asText().equals("SYSTEM_COMPENSATION");
        require(!status.equals("NO_CHARGE") || system, "사용자 환불에는 NO_CHARGE를 적용할 수 없습니다.");
        if (status.equals("SUCCEEDED"))
            require(refunded == request.path("amount").longValue(), "환불 성공 금액이 요청과 다릅니다.");
        if (status.equals("NO_CHARGE"))
            require(
                    result.path("failureCode").asText().equals("NO_CHARGE"),
                    "미승인 종료 사유가 올바르지 않습니다.");
        if (Set.of("FAILED", "NO_CHARGE").contains(status)) {
            require(refunded == 0, "확정 실패·미승인 결과는 환불 금액이 0이어야 합니다.");
            require(
                    result.path("failureCode").isTextual()
                            && !result.path("failureCode").asText().isBlank(),
                    "실패 사유가 필요합니다.");
        }
        if (status.equals("UNKNOWN")) {
            require(
                    refunded <= request.path("amount").longValue()
                            && result.path("resolvedAt").isNull(),
                    "미확정 금액·시각이 올바르지 않습니다.");
            instant(result.path("nextActionAt"));
        } else {
            instant(result.path("resolvedAt"));
            require(result.path("nextActionAt").isNull(), "확정 결과의 재처리 시각은 비어야 합니다.");
        }
        var seen = em.find(RefundResultEvent.class, event.path("eventId").asText());
        if (seen != null) {
            require(tree(seen.payload()).equals(event), "같은 이벤트 ID의 원문이 다릅니다.");
            return false;
        }
        long previous = row.getResultVersion();
        String execution = row.getExecutionId();
        require(
                execution == null || execution.equals(result.path("executionId").asText()),
                "환불 실행 ID가 변경되었습니다.");
        if (version == previous) {
            require(tree(row.getResultPayload()).equals(result), "같은 결과 버전의 원문이 다릅니다.");
            remember(event, id);
            return false;
        }
        if (version < previous) {
            require(
                    status.equals("UNKNOWN")
                            || system && status.equals("FAILED")
                            || Objects.equals(row.getOutcome(), status),
                    "역순 확정 결과가 현재 결과와 모순됩니다.");
            remember(event, id);
            return false;
        }
        if ("COMPLETED".equals(row.getStatus()) || !system && "FAILED".equals(row.getStatus())) {
            require(Objects.equals(row.getOutcome(), status), "확정 결과를 다른 결과로 변경할 수 없습니다.");
            row.recordVersion(version, json(result));
            remember(event, id);
            return false;
        }
        if (system) {
            if (Set.of("SUCCEEDED", "NO_CHARGE").contains(status)
                    && group.getStatus() == OrderStatus.COMPENSATION_PENDING)
                outcomes.completeCompensation(group);
        } else applyUser(group, row.getUserId(), status, result);
        // 주문의 조건부 상태 변경이 영속성 컨텍스트를 비울 수 있다.
        em.find(CoreRefundIntent.class, id)
                .recordOutcome(
                        status,
                        result.path("executionId").asText(),
                        version,
                        json(result),
                        Set.of("SUCCEEDED", "NO_CHARGE").contains(status)
                                ? instant(result.path("resolvedAt"))
                                : null,
                        result.path("failureCode").asText(null));
        remember(event, id);
        return true;
    }

    private void applyUser(PaymentGroup group, long id, String status, JsonNode result) {
        // CANCEL_PENDING은 이전 정책의 미완료 데이터에만 남는다. 새 환불은 주문 상태를 바꾸지 않는다.
        require(
                Set.of(OrderStatus.PAID, OrderStatus.PARTIALLY_REFUNDED, OrderStatus.CANCEL_PENDING)
                        .contains(group.getStatus()),
                "환불 가능한 주문 상태가 아닙니다.");
        boolean unresolved = status.equals("UNKNOWN");
        boolean succeeded = status.equals("SUCCEEDED");
        if (!unresolved) applyOrderResults(id, succeeded);
        Instant resolvedAt = unresolved ? null : instant(result.path("resolvedAt"));
        em.createQuery(
                        """
                        update RefundRequest set status = :status, resolvedAt = :resolved, resultDetail = :detail,
                               nextActionAt = :nextAction, updatedAt = instant
                        where id = :id and status in (PROCESSING, UNKNOWN)
                        """)
                .setParameter(
                        "status", succeeded ? RefundStatus.SUCCESS : RefundStatus.valueOf(status))
                .setParameter("resolved", resolvedAt)
                .setParameter("detail", result.path("failureCode").asText(null))
                .setParameter(
                        "nextAction",
                        unresolved ? instant(result.path("nextActionAt")) : resolvedAt)
                .setParameter("id", id)
                .executeUpdate();
        if (!unresolved) finishUserRefund(group, id, succeeded, result.path("amount").longValue());
    }

    private void applyOrderResults(long id, boolean succeeded) {
        var targets =
                em.createQuery(
                                """
                            select t.orderId, t.quantity, t.previousStatus, o.status,
                                   coalesce(o.skuId, o.salesInfoId), o.quantity,
                                   (select coalesce(sum(p.quantity), 0L) from RefundTargetOrder p
                                    join RefundRequest r on r.id = p.refundRequestId
                                    where p.orderId = t.orderId and r.status = SUCCESS)
                            from RefundTargetOrder t join Order o on o.id = t.orderId
                            where t.refundRequestId = :id
                            order by coalesce(o.skuId, o.salesInfoId), o.id
                            """,
                                AppliedItem.class)
                        .setParameter("id", id)
                        .getResultList();
        for (var target : targets) {
            long orderId = target.orderId();
            int q = target.quantity();
            OrderStatus current = target.currentStatus();
            OrderStatus next = current;
            if (succeeded) {
                long total = target.succeededQuantity() + q;
                require(total <= target.originalQuantity(), "환불 누적 수량을 초과했습니다.");
                next =
                        total == target.originalQuantity()
                                ? OrderStatus.REFUNDED
                                : OrderStatus.PARTIALLY_REFUNDED;
                skus.restock(target.skuId(), q);
            } else if (current == OrderStatus.CANCEL_PENDING) {
                next = target.previousStatus();
            }
            if (!next.equals(current))
                require(orders.transitionStatus(orderId, current, next) == 1, "환불 대상 상태가 변경되었습니다.");
        }
    }

    private void finishUserRefund(PaymentGroup group, long id, boolean succeeded, long amount) {
        boolean fullyRefunded =
                em.createQuery(
                                "select count(o) = 0 from Order o where o.paymentGroup.id = :id and o.status <> REFUNDED",
                                Boolean.class)
                        .setParameter("id", group.getId())
                        .getSingleResult();
        var successes =
                em.createQuery(
                                """
                            select count(r), coalesce(sum(r.refundAmount), 0L)
                            from RefundRequest r where r.groupId = :id and r.status = SUCCESS
                            """,
                                SuccessfulRefunds.class)
                        .setParameter("id", group.getId())
                        .getSingleResult();
        group.transition(
                fullyRefunded
                        ? OrderStatus.REFUNDED
                        : successes.count() > 0
                                ? OrderStatus.PARTIALLY_REFUNDED
                                : OrderStatus.PAID);
        groups.saveAndFlush(group);
        if (succeeded && fullyRefunded)
            coupons.restoreForOrder(group.getMemberId(), group.getCouponId(), group.getId());
        if (succeeded) events.refunded(group.getId(), id, amount, successes.amount());
    }

    private void validateOriginal(JsonNode request, JsonNode result) {
        for (String field :
                List.of(
                        "refundRequestId",
                        "orderRef",
                        "purpose",
                        "reason",
                        "currency",
                        "amount",
                        "requestedAt"))
            require(request.path(field).equals(result.path(field)), "환불 결과 원문 불일치: " + field);
        if (request.has("paymentId"))
            require(request.get("paymentId").equals(result.path("paymentId")), "원결제 ID가 다릅니다.");
        else if (result.has("paymentId"))
            require(
                    result.get("paymentId").isNull()
                            || result.get("paymentId").isIntegralNumber()
                                    && result.get("paymentId").longValue() > 0,
                    "원결제 ID가 올바르지 않습니다.");
        require(
                normalizeItems(request.path("items")).equals(normalizeItems(result.path("items"))),
                "환불 결과 대상·수량·금액이 다릅니다.");
    }

    private JsonNode normalizeItems(JsonNode input) {
        require(input.isArray() && !input.isEmpty(), "환불 판매자 항목이 필요합니다.");
        List<JsonNode> sellers = new ArrayList<>();
        Set<String> sellerIds = new HashSet<>();
        Set<Long> itemIds = new HashSet<>();
        for (JsonNode value : input) {
            require(
                    value.isObject()
                            && value.size() == 3
                            && value.path("sellerOrderNumber").isTextual()
                            && sellerIds.add(value.path("sellerOrderNumber").asText()),
                    "중복·잘못된 판매자 항목입니다.");
            nonnegative(value.path("amount"));
            var children = value.path("orderItems");
            require(children.isArray() && !children.isEmpty(), "환불 주문 항목이 필요합니다.");
            List<JsonNode> parts = new ArrayList<>();
            for (JsonNode child : children) {
                require(
                        child.isObject()
                                && child.size() == 3
                                && itemIds.add(positive(child.path("orderItemId"))),
                        "중복·잘못된 주문 항목입니다.");
                require(positive(child.path("quantity")) <= Integer.MAX_VALUE, "수량 범위를 초과했습니다.");
                nonnegative(child.path("amount"));
                parts.add(child);
            }
            parts.sort(Comparator.comparingLong(v -> v.path("orderItemId").longValue()));
            ObjectNode copy = value.deepCopy();
            copy.set("orderItems", mapper.valueToTree(parts));
            sellers.add(copy);
        }
        sellers.sort(Comparator.comparing(v -> v.path("sellerOrderNumber").asText()));
        return mapper.valueToTree(sellers);
    }

    private void remember(JsonNode event, String id) {
        em.persist(new RefundResultEvent(event.path("eventId").asText(), id, json(event)));
    }

    private record SuccessfulRefunds(Long count, Long amount) {}

    private record AppliedItem(
            Long orderId,
            Integer quantity,
            OrderStatus previousStatus,
            OrderStatus currentStatus,
            Long skuId,
            Integer originalQuantity,
            Long succeededQuantity) {}

    private record ExistingRequest(Long id, String fingerprint) {}

    private record SellerOrder(String id, String number) {}

    private record Committed(Long orderId, Long quantity, Long amount) {
        int remaining(Order order) {
            return Math.toIntExact(order.getQuantity() - quantity);
        }
    }

    private static Committed balance(Map<Long, Committed> balances, Order order) {
        return balances.getOrDefault(order.getId(), new Committed(order.getId(), 0L, 0L));
    }

    private Map<Long, Committed> committed(long groupId) {
        var rows =
                em.createQuery(
                                """
        select t.orderId, coalesce(sum(t.quantity), 0L), sum(t.refundAmount)
        from RefundTargetOrder t join RefundRequest r on r.id = t.refundRequestId
        where r.groupId=:id and r.status in (SUCCESS,PROCESSING,UNKNOWN) group by t.orderId
        """,
                                Committed.class)
                        .setParameter("id", groupId)
                        .getResultList();
        Map<Long, Committed> result = new HashMap<>();
        for (var row : rows) result.put(row.orderId(), row);
        return result;
    }

    private PaymentGroup owned(String member, String number) {
        return groups.findByGroupNumberAndMemberId(number, member)
                .orElseThrow(() -> missing("결제 묶음을 찾을 수 없습니다."));
    }

    private PaymentGroup locked(long id) {
        var group = groups.lockById(id).orElseThrow();
        em.refresh(group);
        return group;
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("환불 원문을 직렬화할 수 없습니다.", e);
        }
    }

    private JsonNode tree(String value) {
        try {
            return mapper.readTree(value);
        } catch (Exception e) {
            throw new IllegalStateException("저장된 환불 원문을 읽을 수 없습니다.", e);
        }
    }

    private static String hash(String value) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static long positive(JsonNode node) {
        long value = nonnegative(node);
        require(value > 0, "양수 결과 값이 필요합니다.");
        return value;
    }

    private static long nonnegative(JsonNode node) {
        require(
                node.isIntegralNumber() && node.canConvertToLong() && node.longValue() >= 0,
                "정수 결과 값이 필요합니다.");
        return node.longValue();
    }

    private static Instant instant(JsonNode value) {
        try {
            contract(value.isTextual(), "결과 시각이 필요합니다.");
            return Instant.parse(value.asText());
        } catch (java.time.format.DateTimeParseException e) {
            throw new com.shoppinglive.common.kafka.ContractViolationException(
                    "결과 시각 형식이 올바르지 않습니다.");
        }
    }

    private static void uuid(JsonNode value) {
        try {
            contract(
                    value.isTextual()
                            && UUID.fromString(value.asText())
                                    .toString()
                                    .equalsIgnoreCase(value.asText()),
                    "결과 식별자가 UUID 형식이 아닙니다.");
        } catch (RuntimeException e) {
            throw new com.shoppinglive.common.kafka.ContractViolationException(
                    "결과 식별자가 UUID 형식이 아닙니다.");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw conflict(message);
    }

    /** 소비 메시지의 계약 위반. 재시도 없이 DLT로 보낸다. */
    private static void contract(boolean condition, String message) {
        if (!condition) throw new com.shoppinglive.common.kafka.ContractViolationException(message);
    }

    private static BusinessException conflict(String message) {
        return new BusinessException(ErrorCode.CONFLICT, message);
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.INVALID_REQUEST, message);
    }

    private static BusinessException missing(String message) {
        return new BusinessException(ErrorCode.NOT_FOUND, message);
    }

    private record Target(Order order, int quantity, long amount) {}
}
