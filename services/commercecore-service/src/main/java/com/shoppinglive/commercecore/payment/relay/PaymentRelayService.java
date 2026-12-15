package com.shoppinglive.commercecore.payment.relay;

import static com.shoppinglive.commercecore.payment.relay.PaymentRelayContract.*;

import com.shoppinglive.commercecore.coupon.service.*;
import com.shoppinglive.commercecore.order.dto.OrderSheetResponse;
import com.shoppinglive.commercecore.order.entity.*;
import com.shoppinglive.commercecore.order.repository.*;
import com.shoppinglive.commercecore.order.service.*;
import com.shoppinglive.commercecore.payment.repository.RefundIntentStore;
import com.shoppinglive.common.core.*;
import jakarta.persistence.*;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PaymentRelayService {
    private final OrderSheetService sheets;
    private final OrderSheetLifecycleService lifecycle;
    private final PaymentGroupRepository groups;
    private final OrderJpaRepository orders;
    private final PurchaseGuard guard;
    private final OrderTimeSource time;

    private final com.shoppinglive.commercecore.payment.service.KafkaRefundService kafkaRefunds;

    private final RefundIntentStore refundIntents;

    private final PaymentRelayStore store;
    private final PaymentDeliveryStore deliveries;
    private final OrderPaymentResultApplier orderOutcomes;
    private final TransactionTemplate tx;
    private final String commissionRate;
    @PersistenceContext private EntityManager em;

    public PaymentRelayService(
            OrderSheetService sheets,
            OrderSheetLifecycleService lifecycle,
            PaymentGroupRepository groups,
            OrderJpaRepository orders,
            PurchaseGuard guard,
            OrderTimeSource time,
            PaymentRelayStore store,
            PaymentDeliveryStore deliveries,
            OrderPaymentResultApplier orderOutcomes,
            TransactionTemplate tx,
            com.shoppinglive.commercecore.payment.service.KafkaRefundService kafkaRefunds,
            RefundIntentStore refundIntents,
            @Value("${commerce.commission-rate:}") String commissionRate) {
        this.sheets = sheets;
        this.lifecycle = lifecycle;
        this.groups = groups;
        this.orders = orders;
        this.guard = guard;
        this.time = time;
        this.store = store;
        this.deliveries = deliveries;
        this.orderOutcomes = orderOutcomes;
        this.tx = tx;
        this.kafkaRefunds = kafkaRefunds;
        this.refundIntents = refundIntents;
        this.commissionRate = commissionRate;
    }

    public Creation create(String member, String key, RelayOrderRequest input) {
        uuid(member);
        if (input == null || input.expectedAmount() == null || input.expectedAmount() <= 0)
            throw invalid("예상 실결제액은 양수여야 합니다.");
        long expectedPayableAmount = input.expectedAmount();
        guard.ensureMemberLockRow(member);
        return tx.execute(
                t -> {
                    var created =
                            sheets.createForPayment(
                                    member,
                                    key,
                                    input.sheet(),
                                    new OrderSheetService.PaymentTerms(
                                            input.couponId(),
                                            input.couponSkuId(),
                                            expectedPayableAmount));
                    var group =
                            groups.findByGroupNumberAndMemberId(
                                            created.order().orderNumber(), member)
                                    .orElseThrow();
                    if (!created.created()) {
                        if (store.binding(group.getId()) == null
                                || !Objects.equals(group.getCouponId(), input.couponId())
                                || !Objects.equals(group.getPayableAmount(), expectedPayableAmount))
                            throw conflict("기존 주문 요청과 입력이 다릅니다.");
                        return new Creation(group.getGroupNumber(), false);
                    }
                    if (!Objects.equals(group.getPayableAmount(), expectedPayableAmount))
                        throw conflict("주문 실결제액이 변경되었습니다.");
                    var items = orders.findByPaymentGroupIdOrderByIdAsc(group.getId());
                    store.initializePaymentRelay(group, items, rate());
                    var sellerAmounts = store.loadSellerAmounts(group.getId());
                    var paymentRequest =
                            new Create(
                                    group.getGroupNumber(),
                                    group.getMemberId(),
                                    group.getPayableAmount(),
                                    group.getExpiresAt(),
                                    sellerAmounts);
                    deliveries.create(
                            "PREPARE",
                            items.getFirst().getId(),
                            group.getId(),
                            group.getGroupNumber(),
                            group.getPayableAmount(),
                            "prepare-" + group.getId(),
                            null,
                            paymentRequest);
                    return new Creation(group.getGroupNumber(), true);
                });
    }

    public PaymentDeliveryStore.Delivery prepare(String member, String number) {
        var group = owned(member, number);
        lifecycle.processPaymentDeadlineIfDue(group.getId());
        group = owned(member, number);
        if (group.getStatus() != OrderStatus.PENDING_PAYMENT) throw conflict("결제를 준비할 수 없는 주문입니다.");
        return deliveries.findDelivery(group.getId(), "PREPARE");
    }

    public PaymentDeliveryStore.Delivery acceptApproval(
            String member, String number, String key, Approval request) {
        if (key == null || key.isBlank() || key.length() > 64)
            throw invalid("승인 요청 키는 1~64자여야 합니다.");
        if (request == null
                || !member.equals(request.buyerId())
                || request.paymentKey() == null
                || request.paymentKey().isBlank()
                || request.paymentKey().length() > 200
                || request.pgOrderId() == null
                || request.pgOrderId().isBlank()
                || request.pgOrderId().length() > 64) throw invalid("승인 인증 정보가 올바르지 않습니다.");
        var found = owned(member, number);
        guard.ensureMemberLockRow(member);
        return tx.execute(
                t -> {
                    guard.lock(member);
                    var group = locked(found.getId());
                    var binding = store.binding(group.getId());
                    require(
                            !refundIntents.hasSystemCompensationIntent(group.getId()),
                            "시스템 보상으로 승인 재개가 차단되었습니다.");
                    // 거절되어 결제창이 닫힌 뒤에도 같은 키와 원문이면 해당 시도를 돌려준다.
                    var sameAttempt = deliveries.findMatchingApproval(group.getId(), key, request);
                    if (sameAttempt != null) return sameAttempt;
                    if (binding.paymentId() == null
                            || !Objects.equals(request.pgOrderId(), binding.pgOrderId())
                            || request.amount() != group.getPayableAmount())
                        throw conflict("준비된 결제창 정보와 승인 요청이 다릅니다.");
                    if (deliveries.hasApprovalBlockingNewAttempt(group.getId())) {
                        throw conflict("기존 중계 요청과 입력이 다릅니다.");
                    }
                    var processingStartedAt = time.now();
                    if (group.getStatus() != OrderStatus.PENDING_PAYMENT
                            || group.paymentDeadlineReached(processingStartedAt))
                        throw conflict("승인을 시작할 수 없는 주문입니다.");
                    group.beginProcessing(processingStartedAt);
                    groups.saveAndFlush(group);
                    var items = orders.findByPaymentGroupIdOrderByIdAsc(group.getId());
                    for (var item : items) {
                        int updatedRows =
                                orders.transitionStatus(
                                        item.getId(),
                                        OrderStatus.PENDING_PAYMENT,
                                        OrderStatus.PAYMENT_CONFIRMING);
                        if (updatedRows != 1) {
                            throw new IllegalStateException("승인 접수 항목 상태가 다릅니다.");
                        }
                    }
                    return deliveries.create(
                            "APPROVAL",
                            items.getFirst().getId(),
                            group.getId(),
                            number,
                            group.getPayableAmount(),
                            key,
                            binding.paymentId(),
                            request);
                });
    }

    public void recordPreparedPayment(PaymentDeliveryStore.Delivery delivery, Created result) {
        long paymentGroupId = store.paymentGroupIdForDelivery(delivery.id());
        var found = groups.findById(paymentGroupId).orElseThrow();
        guard.ensureMemberLockRow(found.getMemberId());
        tx.executeWithoutResult(
                t -> {
                    guard.lock(found.getMemberId());
                    var group = locked(paymentGroupId);
                    require(
                            result != null
                                    && result.paymentId() != null
                                    && result.paymentId() > 0
                                    && result.amount() == group.getPayableAmount()
                                    && result.expiresAt() != null
                                    && result.expiresAt().equals(group.getExpiresAt()),
                            "Payment 생성 결과가 저장한 원문과 다릅니다.");
                    require(
                            Set.of("CREATED", "APPROVING", "UNKNOWN", "APPROVED")
                                    .contains(result.status()),
                            "지원하지 않는 결제 준비 상태입니다.");
                    require(isKnownPgProvider(result.pgProvider()), "지원하지 않는 결제 PG입니다.");
                    store.bindPreparedPayment(paymentGroupId, result);
                    group.setPaymentId(result.paymentId());
                    groups.saveAndFlush(group);
                    deliveries.record(delivery, result, "SUCCESS");
                });
    }

    public void checkout(String member, String number, Checkout result) {
        var found = owned(member, number);
        guard.ensureMemberLockRow(member);
        tx.executeWithoutResult(
                t -> {
                    guard.lock(member);
                    var group = locked(found.getId());
                    if (refundIntents.hasSystemCompensationIntent(group.getId())
                            || group.getStatus() != OrderStatus.PENDING_PAYMENT
                            || group.paymentDeadlineReached(time.now()))
                        throw conflict("결제창을 열 수 없는 주문입니다.");
                    require(
                            result != null
                                    && result.pgOrderId() != null
                                    && result.amount() == group.getPayableAmount()
                                    && result.expiresAt() != null
                                    && result.expiresAt().equals(group.getExpiresAt()),
                            "Payment 결제창 결과가 주문과 다릅니다.");
                    require(isKnownPgProvider(result.pgProvider()), "지원하지 않는 결제 PG입니다.");
                    store.updatePgOrderId(group.getId(), result.pgOrderId(), result.pgProvider());
                });
    }

    public void recordDeliveryForRetry(
            PaymentDeliveryStore.Delivery delivery, Object reply, String remoteStatus) {
        long paymentGroupId = store.paymentGroupIdForDelivery(delivery.id());
        tx.executeWithoutResult(
                t -> {
                    if (deliveries.get(delivery.requestId()).terminal()) return;
                    if (remoteStatus != null)
                        store.updatePaymentStatus(paymentGroupId, remoteStatus);
                    deliveries.record(delivery, reply, "UNKNOWN");
                });
    }

    public boolean approvalAllowed(PaymentDeliveryStore.Delivery delivery) {
        var found = deliveryGroup(delivery);
        guard.ensureMemberLockRow(found.getMemberId());
        return tx.execute(
                t -> {
                    guard.lock(found.getMemberId());
                    var group = locked(found.getId());
                    if (!refundIntents.hasSystemCompensationIntent(group.getId())
                            && group.getStatus() == OrderStatus.PAYMENT_CONFIRMING) return true;
                    // 종료한 주문의 시도는 복구 대열에서 제외하고, 늦은 승인은 이벤트로 반영한다.
                    deliveries.record(delivery, Map.of("code", "ORDER_CLOSED"), "TIMEOUT");
                    return false;
                });
    }

    public boolean claimApprovalSend(PaymentDeliveryStore.Delivery delivery) {
        var found = deliveryGroup(delivery);
        guard.ensureMemberLockRow(found.getMemberId());
        return tx.execute(
                t -> {
                    guard.lock(found.getMemberId());
                    var group = locked(found.getId());
                    if (refundIntents.hasSystemCompensationIntent(group.getId())
                            || group.getStatus() != OrderStatus.PAYMENT_CONFIRMING) return false;
                    // 이 커밋이 송신 시작의 직렬화 지점이다. 이후 보상은 이 호출을 이미 진행 중인 호출로 취급한다.
                    return em.createQuery(
                                            """
                                            update OrderPaymentRelay set approvalSendStartedAt = instant
                                            where paymentGroupId = :id and not exists (
                                                select 1 from CoreRefundIntent i
                                                where i.groupId = :id and i.purpose = 'SYSTEM_COMPENSATION')
                                            """)
                                    .setParameter("id", group.getId())
                                    .executeUpdate()
                            == 1;
                });
    }

    public void stopPreparation(PaymentDeliveryStore.Delivery delivery, Object result) {
        tx.executeWithoutResult(t -> deliveries.record(delivery, result, "FAILED"));
    }

    public boolean applyPaymentApproval(Approved result) {
        require(
                result != null
                        && result.approvedAt() != null
                        && result.paymentId() > 0
                        && result.amount() > 0,
                "승인 사실이 올바르지 않습니다.");
        var found =
                groups.findByGroupNumberAndMemberId(result.orderRef(), memberFor(result.orderRef()))
                        .orElseThrow();
        guard.ensureMemberLockRow(found.getMemberId());
        return tx.execute(
                t -> {
                    guard.lock(found.getMemberId());
                    var group = locked(found.getId());
                    var binding = store.binding(group.getId());
                    require(
                            binding != null
                                    && Objects.equals(binding.paymentId(), result.paymentId())
                                    && result.amount() == group.getPayableAmount(),
                            "승인 대상과 결제 원문이 다릅니다.");
                    if (binding.approvedAt() != null) return false;
                    if (group.getStatus() == OrderStatus.PAYMENT_CONFIRMING
                            && group.paymentDeadlineReached(time.now())) {
                        lifecycle.processPaymentDeadlineIfDue(group.getId());
                        group = locked(group.getId());
                    }
                    // 보상 접수 뒤에 온 승인은 주문에 반영하지 않고 결제 사실과 전달 결과만 기록한다.
                    if (!refundIntents.hasSystemCompensationIntent(group.getId())) {
                        switch (group.getStatus()) {
                            case PAYMENT_CONFIRMING -> orderOutcomes.completeApprovedPayment(group);
                            case EXPIRED, CANCELLED, FAILED ->
                                    kafkaRefunds.compensateLocked(group, "LATE_APPROVAL");
                            default -> throw conflict("승인 결과를 적용할 주문 상태가 아닙니다.");
                        }
                    }
                    store.recordPaymentApproval(group.getId(), result.approvedAt());
                    var delivery = deliveries.findDelivery(group.getId(), "APPROVAL");
                    if (delivery != null) deliveries.record(delivery, result, "SUCCESS");
                    return true;
                });
    }

    /** 확정 거절은 이번 시도만 끝낸다. 원래 주문 기한까지는 예약을 유지하며 새 결제창에서 다시 승인할 수 있다. */
    public void applyPaymentDecline(PaymentDeliveryStore.Delivery delivery, Object result) {
        long paymentGroupId = store.paymentGroupIdForDelivery(delivery.id());
        var found = groups.findById(paymentGroupId).orElseThrow();
        guard.ensureMemberLockRow(found.getMemberId());
        tx.executeWithoutResult(
                t -> {
                    guard.lock(found.getMemberId());
                    var group = locked(paymentGroupId);
                    if (store.binding(paymentGroupId).approvedAt() != null) return;
                    var latest = deliveries.findDelivery(paymentGroupId, "APPROVAL");
                    boolean latestAttempt =
                            latest != null && Objects.equals(latest.id(), delivery.id());
                    if (!refundIntents.hasSystemCompensationIntent(paymentGroupId)
                            && group.getStatus() == OrderStatus.PAYMENT_CONFIRMING
                            && latestAttempt) {
                        for (var item : orders.findByPaymentGroupIdOrderByIdAsc(paymentGroupId)) {
                            int updatedRows =
                                    orders.transitionStatus(
                                            item.getId(),
                                            OrderStatus.PAYMENT_CONFIRMING,
                                            OrderStatus.PENDING_PAYMENT);
                            if (updatedRows != 1)
                                throw new IllegalStateException("거절 반영 항목 상태가 다릅니다.");
                        }
                        group.reopenForPayment();
                        groups.saveAndFlush(group);
                        store.closeDeclinedCheckout(paymentGroupId);
                        deliveries.record(delivery, result, "FAILED");
                        lifecycle.processPaymentDeadlineIfDue(paymentGroupId);
                        return;
                    }
                    // 이전 시도의 늦은 거절 응답은 새 결제창이나 다음 시도의 결제 상태를 덮지 않는다.
                    if (deliveries.get(delivery.requestId()).terminal()) return;
                    if (latest == null || latestAttempt)
                        store.updatePaymentStatus(paymentGroupId, "DECLINED");
                    deliveries.record(delivery, result, "FAILED");
                });
    }

    /** Payment가 원결제를 전액 취소한 경우에는 주문을 실패로 종료한다. */
    public void applyPaymentCancellation(PaymentDeliveryStore.Delivery delivery, Object result) {
        long paymentGroupId = store.paymentGroupIdForDelivery(delivery.id());
        var found = groups.findById(paymentGroupId).orElseThrow();
        guard.ensureMemberLockRow(found.getMemberId());
        tx.executeWithoutResult(
                t -> {
                    guard.lock(found.getMemberId());
                    var group = locked(paymentGroupId);
                    if (store.binding(paymentGroupId).approvedAt() != null) return;
                    if (group.getStatus() == OrderStatus.PAYMENT_CONFIRMING
                            && group.paymentDeadlineReached(time.now())) {
                        lifecycle.processPaymentDeadlineIfDue(paymentGroupId);
                        group = locked(paymentGroupId);
                    }
                    if (!refundIntents.hasSystemCompensationIntent(group.getId())
                            && group.getStatus() == OrderStatus.PAYMENT_CONFIRMING)
                        orderOutcomes.failOrderAfterPaymentCancellation(group);
                    store.updatePaymentStatus(paymentGroupId, "CANCELED");
                    deliveries.record(delivery, result, "FAILED");
                });
    }

    public boolean refundSucceeded(String orderRef, RefundSucceeded result) {
        require(
                result != null
                        && result.refundId() > 0
                        && "LATE_APPROVAL".equals(result.reason())
                        && result.completedAt() != null,
                "환불 성공 결과가 올바르지 않습니다.");
        var group = groupForRefund(orderRef, result.refundRequestId());
        require(result.amount() == group.getPayableAmount(), "환불 금액이 원문과 다릅니다.");
        var originalSellerAmounts = store.loadSellerAmounts(group.getId());
        var expectedRefundItems =
                originalSellerAmounts.stream()
                        .map(seller -> new RefundItem(seller.sellerOrderNumber(), seller.amount()))
                        .sorted(Comparator.comparing(RefundItem::sellerOrderNumber))
                        .toList();
        require(
                result.items() != null
                        && expectedRefundItems.equals(
                                result.items().stream()
                                        .sorted(Comparator.comparing(RefundItem::sellerOrderNumber))
                                        .toList()),
                "환불 판매자 항목이 원문과 다릅니다.");
        guard.ensureMemberLockRow(group.getMemberId());
        return tx.execute(
                t -> {
                    guard.lock(group.getMemberId());
                    locked(group.getId());
                    return store.recordRefundResult(
                            group.getId(),
                            result.refundRequestId(),
                            "SUCCEEDED",
                            result.completedAt(),
                            null);
                });
    }

    public boolean refundFailed(String orderRef, RefundFailed result) {
        require(
                result != null
                        && result.refundId() > 0
                        && "LATE_APPROVAL".equals(result.reason())
                        && result.failureCode() != null
                        && !result.failureCode().isBlank(),
                "환불 실패 결과가 올바르지 않습니다.");
        var group = groupForRefund(orderRef, result.refundRequestId());
        guard.ensureMemberLockRow(group.getMemberId());
        return tx.execute(
                t -> {
                    guard.lock(group.getMemberId());
                    locked(group.getId());
                    return store.recordRefundResult(
                            group.getId(),
                            result.refundRequestId(),
                            "FAILED",
                            null,
                            result.failureCode());
                });
    }

    private PaymentGroup groupForRefund(String ref, String key) {
        var group = groups.findByGroupNumberAndMemberId(ref, memberFor(ref)).orElseThrow();
        var binding = store.binding(group.getId());
        require(
                binding != null && Objects.equals(key, "late-" + binding.paymentId()),
                "환불 요청 참조가 다릅니다.");
        return group;
    }

    public PaymentGroup owned(String member, String number) {
        var group = groups.findByGroupNumberAndMemberId(number, member).orElse(null);
        if (group == null || !group.isOrderSheet() || store.binding(group.getId()) == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "연동 주문을 찾을 수 없습니다.");
        }
        return group;
    }

    public PaymentState state(String member, String number) {
        return loadViewAfterDeadlineCheck(member, number).payment();
    }

    public View loadViewAfterDeadlineCheck(String member, String number) {
        var found = owned(member, number);
        guard.ensureMemberLockRow(member);
        return tx.execute(
                t -> {
                    guard.lock(member);
                    var group = locked(found.getId());
                    lifecycle.processPaymentDeadlineIfDue(group.getId());
                    group = locked(group.getId());
                    return viewLocked(group);
                });
    }

    public Optional<View> findActiveAfterDeadlineCheck(String member) {
        guard.ensureMemberLockRow(member);
        return tx.execute(
                t -> {
                    guard.lock(member);
                    View active = null;
                    for (var found :
                            groups.findByMemberIdAndStatusIn(
                                    member,
                                    List.of(
                                            OrderStatus.PENDING_PAYMENT,
                                            OrderStatus.PAYMENT_CONFIRMING))) {
                        if (found.usesLegacyExecution()) continue;
                        var group = locked(found.getId());
                        if (!group.isOrderSheet() || store.binding(group.getId()) == null)
                            throw conflict("이전 주문의 결제 연동 상태를 먼저 확인해야 합니다.");
                        lifecycle.processPaymentDeadlineIfDue(group.getId());
                        group = locked(group.getId());
                        if (group.getStatus() != OrderStatus.PENDING_PAYMENT
                                && group.getStatus() != OrderStatus.PAYMENT_CONFIRMING) continue;
                        if (active != null) throw conflict("진행 중인 주문이 여러 건입니다. 기존 주문을 확인해 주세요.");
                        active = viewLocked(group);
                    }
                    return Optional.ofNullable(active);
                });
    }

    @Transactional(readOnly = true)
    public Page<View> listOrderSheets(String member, int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE)
            throw invalid("page >= 0, size 1~100, page × size ≤ 2147483647 이어야 합니다.");
        var found = store.findListedOrderSheets(member, PageRequest.of(page, size));
        var ordersByGroupId =
                orders
                        .findByPaymentGroupIdInOrderByPaymentGroupIdAscIdAsc(
                                found.map(PaymentGroup::getId).getContent())
                        .stream()
                        .collect(Collectors.groupingBy(order -> order.getPaymentGroup().getId()));
        return found.map(
                group -> view(group, ordersByGroupId.getOrDefault(group.getId(), List.of())));
    }

    private View viewLocked(PaymentGroup group) {
        return view(group, orders.findByPaymentGroupIdOrderByIdAsc(group.getId()));
    }

    // 잠금·기한 처리 없이 저장된 상태만 읽는다. 단건 조회는 잠금 안에서, 목록 조회는 그대로 부른다.
    private View view(PaymentGroup group, List<Order> items) {
        var binding = store.binding(group.getId());
        var preparationDelivery = deliveries.findDelivery(group.getId(), "PREPARE");
        String paymentStatus;
        if (binding.paymentId() == null
                && preparationDelivery != null
                && preparationDelivery.terminal()) {
            paymentStatus = "PREPARATION_FAILED";
        } else {
            paymentStatus = binding.status();
        }
        var compensation = refundIntents.compensation(group.getId());
        String refundStatus;
        if (compensation != null) {
            refundStatus = compensation.status();
        } else {
            refundStatus = store.refundStatus(group.getId());
        }
        var groupStatus = group.getStatus();
        String orderStatus =
                switch (groupStatus) {
                    case PENDING_PAYMENT -> "PENDING";
                    case PAYMENT_CONFIRMING -> "PROCESSING";
                    default -> groupStatus.name();
                };
        String pgProvider;
        if (binding.pgOrderId() == null) {
            pgProvider = null;
        } else if (binding.pgProvider() == null) {
            // MOCK_2 후보 활성화 전 구 Core 파드가 pg_provider 없이 쓴 행은 당시 유일한 PG인 TOSS로 간주한다.
            pgProvider = "TOSS";
        } else {
            pgProvider = binding.pgProvider();
        }
        var payment =
                new PaymentState(
                        group.getGroupNumber(),
                        orderStatus,
                        binding.paymentId(),
                        paymentStatus,
                        binding.pgOrderId(),
                        pgProvider,
                        group.getPayableAmount(),
                        group.getExpiresAt(),
                        group.getProcessingExpiresAt(),
                        refundStatus,
                        compensation);
        return new View(OrderSheetResponse.from(group, items), payment);
    }

    public PaymentGroup deliveryGroup(PaymentDeliveryStore.Delivery delivery) {
        long paymentGroupId = store.paymentGroupIdForDelivery(delivery.id());
        return groups.findById(paymentGroupId).orElseThrow();
    }

    private PaymentGroup locked(long paymentGroupId) {
        var group = groups.lockById(paymentGroupId).orElseThrow();
        em.refresh(group);
        return group;
    }

    private String memberFor(String ref) {
        return em
                .createQuery(
                        "select g.memberId from PaymentGroup g where g.groupNumber=:ref",
                        String.class)
                .setParameter("ref", ref)
                .getResultList()
                .stream()
                .findFirst()
                .orElseThrow(() -> conflict("결과의 주문 참조가 없습니다."));
    }

    private BigDecimal rate() {
        if (commissionRate.isBlank())
            throw new IllegalStateException("팀원 계약의 commerce.commission-rate 설정이 필요합니다.");
        BigDecimal rate = new BigDecimal(commissionRate);
        if (rate.signum() < 0 || rate.compareTo(BigDecimal.ONE) > 0 || rate.scale() > 4)
            throw new IllegalStateException("수수료율 설정은 0~1, 소수4자리 이하여야 합니다.");
        return rate;
    }

    private static void uuid(String value) {
        try {
            UUID.fromString(value);
        } catch (RuntimeException ex) {
            throw invalid("구매자 ID가 UUID 형식이 아닙니다.");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw conflict(message);
    }

    private static BusinessException conflict(String message) {
        return new BusinessException(ErrorCode.CONFLICT, message);
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.INVALID_REQUEST, message);
    }

    public record Creation(String number, boolean created) {}

    public record View(OrderSheetResponse order, PaymentState payment) {}

    public record PaymentState(
            String orderNumber,
            String orderStatus,
            Long paymentId,
            String paymentStatus,
            String pgOrderId,
            String pgProvider,
            long amount,
            Instant expiresAt,
            Instant processingExpiresAt,
            String refundStatus,
            RefundIntentStore.Compensation compensation) {}
}
