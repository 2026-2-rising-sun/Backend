package com.shoppinglive.payment.payment.service;

import static com.shoppinglive.payment.ledger.entity.LedgerAccount.BUYER_DEPOSIT;
import static com.shoppinglive.payment.ledger.entity.LedgerAccount.PG_CUSTODY;

import com.shoppinglive.common.outbox.EventOutbox;
import com.shoppinglive.payment.client.PgCircuits;
import com.shoppinglive.payment.client.PgClients;
import com.shoppinglive.payment.client.PgProvider;
import com.shoppinglive.payment.client.toss.TossPayment;
import com.shoppinglive.payment.client.toss.TossResult;
import com.shoppinglive.payment.ledger.entity.LedgerRefType;
import com.shoppinglive.payment.ledger.service.Journal;
import com.shoppinglive.payment.ledger.service.LedgerService;
import com.shoppinglive.payment.payment.entity.Payment;
import com.shoppinglive.payment.payment.entity.PaymentStatus;
import com.shoppinglive.payment.payment.entity.PgCall;
import com.shoppinglive.payment.payment.entity.PgCallKind;
import com.shoppinglive.payment.payment.entity.PgCallOutcome;
import com.shoppinglive.payment.payment.event.PaymentApproved;
import com.shoppinglive.payment.payment.event.PaymentDeclined;
import com.shoppinglive.payment.payment.event.PaymentOutcomeUnknown;
import com.shoppinglive.payment.payment.repository.PaymentRepository;
import com.shoppinglive.payment.payment.repository.PgCallRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 토스 결과를 결제에 반영한다(승인 ③). 반영마다 한 트랜잭션이고, 상태는 이전 상태 조건부 UPDATE로만 바꾼다. 토스를 부르는 {@link #compensate}만
 * 트랜잭션 밖에서 돈다. 결과 불명 조회(#349)도 {@link #applyDone}·{@link #compensate}를 그대로 쓴다.
 */
@Service
public class PaymentOutcomeService {
    private record CancelAttempt(long callId, PgProvider pgProvider) {}

    private static final Logger log = LoggerFactory.getLogger(PaymentOutcomeService.class);
    public static final String COMPENSATION_REASON = "승인 응답 불일치";
    private static final String IDEMPOTENT_REQUEST_PROCESSING = "IDEMPOTENT_REQUEST_PROCESSING";

    private final PaymentRepository payments;
    private final PgCallRepository pgCalls;
    private final LedgerService ledger;
    private final EventOutbox outbox;
    private final PgClients pgClients;
    private final TransactionTemplate tx;
    private final RecoveryProperties recovery;
    private final PgCircuits circuits;

    /** 보상 취소의 결과. */
    public enum Compensation {
        /** CANCELED로 선점하고 취소를 보냈다(결과가 성공이 아니면 ERROR로 사람이 확인한다). */
        CANCELED,
        /** 다른 반영이 먼저 승인해 취소하지 않았다. */
        ALREADY_APPROVED,
        /** PG 서킷 허가가 없어 결제를 바꾸지 않았다. 다음 조회 주기가 다시 보상한다. */
        DEFERRED
    }

    public PaymentOutcomeService(
            PaymentRepository payments,
            PgCallRepository pgCalls,
            LedgerService ledger,
            EventOutbox outbox,
            PgClients pgClients,
            TransactionTemplate tx,
            RecoveryProperties recovery,
            PgCircuits circuits) {
        this.payments = payments;
        this.pgCalls = pgCalls;
        this.ledger = ledger;
        this.outbox = outbox;
        this.pgClients = pgClients;
        this.tx = tx;
        this.recovery = recovery;
        this.circuits = circuits;
    }

    /** 호출 하나의 결과를 기록만 한다(상태는 바꾸지 않는다). 재호출 전에 첫 불명 호출의 HTTP 상태를 남길 때 쓴다. */
    @Transactional
    public void recordCall(long pgCallId, TossResult result) {
        record(pgCallId, result);
    }

    /** 토스를 부르기 전에 호출 기록을 UNKNOWN으로 넣어 커밋한다(PAY-CONFIRM-12). */
    @Transactional
    public long insertCall(
            long paymentId, PgCallKind kind, String pgOrderId, String idempotencyKey) {
        return pgCalls.save(new PgCall(paymentId, kind, pgOrderId, idempotencyKey)).getId();
    }

    /**
     * 토스 승인 확인(DONE)을 반영한다. APPROVED·승인 분개·{@code PaymentApproved} outbox를 한 트랜잭션에
     * 쓴다(PAY-CONFIRM-06).
     *
     * @return true면 APPROVED다(이번에 반영했거나 이미 반영됨). false면 토스 승인과 우리 결제가 맞지 않으니 호출자가 트랜잭션 밖에서 {@link
     *     #compensate}를 불러야 한다.
     */
    @Transactional
    public boolean applyDone(long paymentId, long pgCallId, TossPayment response) {
        pgCalls.recordResult(pgCallId, PgCallOutcome.SUCCESS.name(), null, 200);
        Payment payment = payments.findById(paymentId).orElseThrow();
        if (payment.getStatus() == PaymentStatus.APPROVED) {
            // 이미 반영됐다. 승인된 결제는 어떤 응답이 와도 취소하지 않는다
            return true;
        }
        if (!matches(payment, response)) {
            log.error(
                    "토스 승인 응답이 결제와 다르다. 보상 취소한다: paymentId={}, status={}, orderId={}, totalAmount={}",
                    paymentId,
                    response.status(),
                    response.orderId(),
                    response.totalAmount());
            return false;
        }
        Instant approvedAt =
                response.approvedAt() == null ? null : response.approvedAt().toInstant();
        if (payments.approve(paymentId, approvedAt, response.status(), response.partialCancelable())
                == 0) {
            // clearAutomatically로 영속성 컨텍스트를 비웠으므로 다시 읽으면 DB 값이다
            PaymentStatus now = payments.findById(paymentId).orElseThrow().getStatus();
            if (now == PaymentStatus.APPROVED) {
                return true;
            }
            log.error("토스는 승인했는데 결제가 {} 상태다. 보상 취소한다: paymentId={}", now, paymentId);
            return false;
        }
        Payment approved = payments.findById(paymentId).orElseThrow();
        long amount = approved.getAmount();
        ledger.record(
                LedgerRefType.PAYMENT_APPROVED,
                String.valueOf(paymentId),
                List.of(
                        new Journal.Line(
                                PG_CUSTODY,
                                amount,
                                0,
                                null,
                                com.shoppinglive.payment.client.PgProvider.valueOf(
                                        approved.getPgProvider())),
                        new Journal.Line(BUYER_DEPOSIT, 0, amount, null)));
        outbox.storeEvent(
                PaymentApproved.TOPIC,
                new PaymentApproved(
                                paymentId,
                                approved.getOrderRef(),
                                amount,
                                approved.getPgOrderId(),
                                approved.getPgProvider(),
                                approved.getApprovedAt())
                        .envelope(Instant.now()));
        return true;
    }

    /** 첫 호출이 거절이면 CREATED로 되돌리고 {@code PaymentDeclined}를 남긴다(PAY-CONFIRM-08). */
    @Transactional
    public void applyDeclined(long paymentId, long pgCallId, TossResult.Declined declined) {
        record(pgCallId, declined);
        // 되돌리면 pg_order_id가 비워지므로 먼저 읽는다
        Payment attempt = payments.findById(paymentId).orElseThrow();
        if (revertToCreated(paymentId)) {
            storeDeclined(attempt, declined.code());
        }
    }

    /** 첫 호출이 토스에 가지 않았으면 CREATED로 되돌린다(PAY-CONFIRM-09). */
    @Transactional
    public void applyNotSent(long paymentId, long pgCallId, TossResult.NotSent notSent) {
        record(pgCallId, notSent);
        revertToCreated(paymentId);
    }

    /** 결과를 모르면 UNKNOWN으로 두고 조회로 확정한다(PAY-CONFIRM-10). 마지막 호출 기록에는 그 호출의 실제 결과를 남긴다. */
    @Transactional
    public void applyUnknown(long paymentId, long pgCallId, TossResult last) {
        record(pgCallId, last);
        if (payments.markUnknown(paymentId, recovery.checkDeadline().toSeconds()) == 0) {
            log.warn("APPROVING이 아니어서 UNKNOWN으로 바꾸지 않았다: paymentId={}", paymentId);
            return;
        }
        outbox.storeEvent(
                PaymentApproved.TOPIC,
                PaymentOutcomeUnknown.of(payments.findById(paymentId).orElseThrow(), Instant.now())
                        .envelope());
    }

    /**
     * 토스에서는 승인됐는데 우리가 승인으로 반영할 수 없는 결제를 CANCELED로 선점한 뒤 전액 취소한다(PAY-CONFIRM-07). 트랜잭션 밖에서 부른다. 선점
     * UPDATE가 0행이고 결제가 승인(이후) 상태면 다른 반영이 이겼으므로 취소하지 않는다. 취소가 성공이 아니면 자동 재시도 없이 사람이 확인한다(ERROR 로그).
     *
     * <p>취소 대상이 저장된 결제 키이면 선점 전에 PG 서킷 허가를 받는다. 허가가 없으면 결제를 바꾸지 않고 미룬다(PAY-CB-02). APPROVING은 정체
     * 스위퍼 → UNKNOWN → 조회기가, UNKNOWN은 다음 조회 주기가 다시 보상한다. 대상이 다른 키(응답 불일치)면 다음 조회가 그 키를 다시 찾지 못하므로
     * 미루지 않고 지금 선점해 시도한다.
     *
     * @param attemptPgOrderId 그 승인 시도의 pg_order_id. 결제 행의 값은 이미 비워졌을 수 있어 호출자가 들고 있는 값을 쓴다
     * @param paymentKey 취소할 토스 결제. 토스 응답의 paymentKey다
     * @return 보상 취소의 결과
     */
    public Compensation compensate(long paymentId, String attemptPgOrderId, String paymentKey) {
        Payment target = payments.findById(paymentId).orElseThrow();
        String stored = target.getPgPaymentKey();
        if (!java.util.Objects.equals(paymentKey, stored)) {
            return cancel(paymentId, attemptPgOrderId, paymentKey, stored);
        }
        AtomicReference<Compensation> done = new AtomicReference<>();
        if (!circuits.forPayment(target)
                .runIfPermitted(
                        () -> done.set(cancel(paymentId, attemptPgOrderId, paymentKey, stored)))) {
            log.warn("PG 서킷이 막아 보상 취소를 미룬다. 결제를 그대로 두고 다시 보상한다: paymentId={}", paymentId);
            return Compensation.DEFERRED;
        }
        return done.get();
    }

    private Compensation cancel(
            long paymentId, String attemptPgOrderId, String paymentKey, String storedPaymentKey) {
        String key = "cancel-" + attemptPgOrderId;
        CancelAttempt attempt =
                tx.execute(
                        s -> {
                            Payment locked = payments.findForRefund(paymentId).orElseThrow();
                            PgProvider provider = pgClients.providerForPayment(locked);
                            if (payments.markCanceled(paymentId) == 0) {
                                PaymentStatus now =
                                        payments.findById(paymentId).orElseThrow().getStatus();
                                if (now != PaymentStatus.CANCELED) {
                                    log.error(
                                            "보상 취소 대상이 이미 {} 상태라 취소하지 않는다: paymentId={}",
                                            now,
                                            paymentId);
                                    return null;
                                }
                            }
                            long callId =
                                    pgCalls.save(
                                                    new PgCall(
                                                            paymentId,
                                                            PgCallKind.CANCEL,
                                                            attemptPgOrderId,
                                                            key))
                                            .getId();
                            return new CancelAttempt(callId, provider);
                        });
        if (attempt == null) {
            return Compensation.ALREADY_APPROVED;
        }
        TossResult result =
                pgClients
                        .forProvider(attempt.pgProvider())
                        .cancel(paymentKey, COMPENSATION_REASON, key);
        Payment payment =
                tx.execute(
                        s -> {
                            record(attempt.callId(), result);
                            return payments.findById(paymentId).orElseThrow();
                        });
        if (result instanceof TossResult.Unknown unknown
                && unknown.reason().endsWith(IDEMPOTENT_REQUEST_PROCESSING)) {
            // 같은 키의 다른 호출이 처리 중이고 그쪽이 결과를 책임진다. 시스템 보상은 재조회로 확정한다
            log.warn("같은 키의 보상 취소가 처리 중이다: paymentId={}", paymentId);
        } else if (!(result instanceof TossResult.Success)) {
            // 감수: DB는 CANCELED인데 토스 결제는 남았을 수 있다. 자동 재시도 없이 사람이 확인한다
            log.error(
                    "[사람 확인 필요] 보상 취소가 확정되지 않았다: paymentId={}, orderRef={}, paymentKey={},"
                            + " storedPaymentKey={}, amount={}, result={}",
                    paymentId,
                    payment.getOrderRef(),
                    paymentKey,
                    storedPaymentKey,
                    payment.getAmount(),
                    result);
        }
        return Compensation.CANCELED;
    }

    /**
     * 결과 불명 조회의 DONE이 아닌 결과를 반영한다(PAY-RECOVER-03). DONE은 호출자가 {@link #applyDone}으로 반영한다. 다음 조회 시각은
     * 조회기가 토스를 부르기 전에 이미 예약했으므로, UNKNOWN을 유지하는 결과는 마지막 토스 상태만 남긴다. 모든 변경은 {@code WHERE status =
     * 'UNKNOWN'}이다.
     */
    @Transactional
    public void applyQuery(long paymentId, long pgCallId, TossResult result) {
        record(pgCallId, result);
        if (!(result instanceof TossResult.Success success)) {
            return; // 거절·보내지 않음·불명: UNKNOWN 유지
        }
        String pgStatus = success.payment().status();
        if (pgStatus == null) {
            return; // 상태를 읽지 못했으면 다음 조회까지 UNKNOWN 유지
        }
        switch (pgStatus) {
            case "ABORTED", "EXPIRED" -> {
                Payment attempt = payments.findById(paymentId).orElseThrow();
                if (payments.revertUnknownToCreated(paymentId, pgStatus) == 1) {
                    storeDeclined(attempt, pgStatus);
                } else {
                    log.warn("UNKNOWN이 아니어서 CREATED로 되돌리지 않았다: paymentId={}", paymentId);
                }
            }
            case "CANCELED" -> {
                // 돈이 모두 돌아갔다(토스에서 직접 취소했거나 보상 취소 응답을 잃음). UNKNOWN은 분개가 없어 쓰지 않는다
                if (payments.cancelUnknown(paymentId) == 1) {
                    log.warn("결과 불명 결제가 토스에서 전액 취소돼 CANCELED로 닫았다: paymentId={}", paymentId);
                } else {
                    log.warn("UNKNOWN이 아니어서 CANCELED로 닫지 않았다: paymentId={}", paymentId);
                }
            }
            default -> {
                // 상태가 바뀔 때만 1행이라 PARTIAL_CANCELED 사람 확인 로그가 조회마다 반복되지 않는다
                if (payments.updateUnknownPgStatus(paymentId, pgStatus) == 1
                        && "PARTIAL_CANCELED".equals(pgStatus)) {
                    log.error(
                            "[사람 확인 필요] 결과 불명 결제가 토스에서 부분 취소 상태다: paymentId={}, pgStatus={}",
                            paymentId,
                            pgStatus);
                }
            }
        }
    }

    private boolean revertToCreated(long paymentId) {
        if (payments.revertToCreated(paymentId) == 0) {
            log.warn("APPROVING이 아니어서 CREATED로 되돌리지 않았다: paymentId={}", paymentId);
            return false;
        }
        return true;
    }

    private void storeDeclined(Payment attempt, String code) {
        outbox.storeEvent(
                PaymentApproved.TOPIC,
                new PaymentDeclined(
                                attempt.getId(),
                                attempt.getOrderRef(),
                                attempt.getAmount(),
                                attempt.getPgOrderId(),
                                attempt.getPgProvider(),
                                code,
                                Instant.now())
                        .envelope());
    }

    /** 호출 기록에 결과·HTTP 상태를 남긴다. 불명은 결과를 UNKNOWN 그대로 둔다. */
    private void record(long pgCallId, TossResult result) {
        switch (result) {
            case TossResult.Success s -> recordResult(pgCallId, PgCallOutcome.SUCCESS, null, s);
            case TossResult.Declined d ->
                    recordResult(pgCallId, PgCallOutcome.DECLINED, d.code(), d);
            case TossResult.NotSent n -> recordResult(pgCallId, PgCallOutcome.NOT_SENT, null, n);
            case TossResult.Unknown u -> {
                // 응답을 받은 불명(5xx 등)만 상태 코드를 남긴다. 결과는 UNKNOWN 그대로다
                if (u.httpStatus() != null) {
                    recordResult(pgCallId, PgCallOutcome.UNKNOWN, null, u);
                }
            }
        }
    }

    private void recordResult(
            long pgCallId, PgCallOutcome outcome, String resultCode, TossResult result) {
        pgCalls.recordResult(pgCallId, outcome.name(), resultCode, result.httpStatus());
    }

    /** PAY-CONFIRM-06 응답 검증. 기대 값은 DB에 저장한 값이다(#349 조회 결과도 같은 기준). */
    private static boolean matches(Payment payment, TossPayment response) {
        return "DONE".equals(response.status())
                && Objects.equals(response.orderId(), payment.getPgOrderId())
                && response.totalAmount() == payment.getAmount()
                && Objects.equals(response.paymentKey(), payment.getPgPaymentKey());
    }
}
