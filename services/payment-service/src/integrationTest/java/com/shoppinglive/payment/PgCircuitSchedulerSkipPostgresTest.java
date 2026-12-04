package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.payment.payment.service.ApprovalService.ApproveCommand;
import com.shoppinglive.payment.refund.entity.Refund;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * 서킷 허가가 없으면 결과 불명 조회기·고객 환불·시스템 보상이 그 건을 이번 주기에 건드리지 않는다(PAY-CB-07). 시도 횟수·일정·pg_call·HTTP가 모두
 * 그대로다.
 */
@ExtendWith(OutputCaptureExtension.class)
class PgCircuitSchedulerSkipPostgresTest extends PgCircuitPostgresTestSupport {

    /** 세 스케줄러의 대상 한 건씩. */
    record Targets(ApproveCommand unknown, Refund userRefund, Refund compensation) {}

    Targets dueTargets() {
        ApproveCommand unknown = dueUnknown();
        Refund userRefund = receive(approved(), "USER_REFUND", 4000);
        Refund compensation = receive(approved(), "SYSTEM_COMPENSATION", AMOUNT);
        makeDue(userRefund);
        makeDue(compensation);
        return new Targets(unknown, userRefund, compensation);
    }

    List<Object> snapshot(Targets t) {
        return List.of(
                paymentRow(t.unknown().orderRef()),
                refundRow(t.userRefund()),
                refundRow(t.compensation()),
                pgCallCount());
    }

    void runSchedulers() {
        poller.poll();
        userRefunds.retryDue();
        compensationRetry.run();
    }

    @Test
    @DisplayName("[PAY-CB-07] OPEN이면 스케줄러 3종이 대상을 선점하지 않아 시도 횟수·일정·pg_call·HTTP가 그대로다")
    void openSkipsAllSchedulers() {
        Targets targets = dueTargets();
        pgToss().transitionToOpenState();
        List<Object> before = snapshot(targets);

        runSchedulers();

        assertThat(snapshot(targets)).isEqualTo(before);
        assertThat(PG.requests()).isEmpty();
    }

    @Test
    @DisplayName("[PAY-CB-07] HALF_OPEN 허용 수를 다른 호출이 모두 쓰고 있으면 스케줄러 3종이 대상을 건드리지 않는다")
    void halfOpenWithoutPermitsSkipsAllSchedulers() {
        Targets targets = dueTargets();
        halfOpen();
        assertThat(takeAllHalfOpenPermits()).isEqualTo(5);
        List<Object> before = snapshot(targets);

        runSchedulers();

        assertThat(snapshot(targets)).isEqualTo(before);
        assertThat(PG.requests()).isEmpty();
    }

    @Test
    @DisplayName("[PAY-CB-07] HALF_OPEN에서 due 6건이면 허용 5건만 조회하고 서킷이 다시 열린 뒤 남은 1건은 그대로다")
    void halfOpenOverflowIsLeftUntouched() {
        List<ApproveCommand> due = IntStream.range(0, 6).mapToObj(i -> dueUnknown()).toList();
        List<Map<String, Object>> before = due.stream().map(c -> paymentRow(c.orderRef())).toList();
        halfOpen();

        poller.poll();

        assertThat(PG.count(PAYMENTS)).isEqualTo(5);
        assertThat(pgToss().getState()).isEqualTo(State.OPEN);
        List<String> untouched = new ArrayList<>();
        for (int i = 0; i < due.size(); i++) {
            if (paymentRow(due.get(i).orderRef()).equals(before.get(i))) {
                untouched.add(due.get(i).orderRef());
                assertThat(pgCalls(due.get(i).orderRef())).containsExactly("CONFIRM:UNKNOWN");
            }
        }
        assertThat(untouched).hasSize(1);
    }

    /** 두 실행(다른 인스턴스 역할)을 동시에 출발시킨다. */
    void race(Runnable run) {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> runs = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                runs.add(
                        pool.submit(
                                () -> {
                                    start.await();
                                    run.run();
                                    return null;
                                }));
            }
            start.countDown();
            for (Future<?> f : runs) {
                f.get(1, TimeUnit.MINUTES);
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            pool.shutdownNow();
        }
    }

    /** HALF_OPEN 허가는 실제 HTTP 호출에 한 번씩만 쓰이고, 선점에 진 실행의 허가는 돌아온다. */
    void assertPermitsUsedOnlyByHttpCalls() {
        assertThat(takeAllHalfOpenPermits() + PG.requests().size()).isEqualTo(5);
    }

    @Test
    @DisplayName("[PAY-CB-07] HALF_OPEN에서 두 조회기가 같은 결과 불명 결제를 동시에 집으면 한쪽만 조회하고 진 쪽 허가는 돌아온다")
    void concurrentPollersShareOnePermit() {
        ApproveCommand c = dueUnknown();
        halfOpen();

        race(poller::poll);

        assertThat(PG.count(PAYMENTS)).isEqualTo(1);
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:UNKNOWN", "QUERY:UNKNOWN");
        assertPermitsUsedOnlyByHttpCalls();
    }

    @Test
    @DisplayName("[PAY-CB-07] HALF_OPEN에서 같은 고객 환불을 동시에 실행하면 한쪽만 선점·취소하고 진 쪽 허가는 돌아온다")
    void concurrentUserRefundsSharePermits() {
        ApproveCommand payment = approved();
        Refund refund = receive(payment, "USER_REFUND", 4000);
        makeDue(refund);
        halfOpen();

        race(() -> userRefunds.execute(refund));

        assertThat(PG.count("POST /v1/payments/" + payment.paymentKey() + "/cancel")).isEqualTo(1);
        assertThat(refundRow(refund)).containsEntry("attempt_count", 1);
        assertPermitsUsedOnlyByHttpCalls();
    }

    @Test
    @DisplayName("[PAY-CB-07] HALF_OPEN에서 같은 시스템 보상을 동시에 실행하면 한쪽만 선점하고 진 쪽 허가는 돌아온다")
    void concurrentCompensationsSharePermits() {
        Refund compensation = receive(approved(), "SYSTEM_COMPENSATION", AMOUNT);
        makeDue(compensation);
        halfOpen();

        race(() -> compensations.execute(compensation));

        assertThat(PG.requests()).isNotEmpty();
        assertThat(refundRow(compensation)).containsEntry("attempt_count", 1);
        assertPermitsUsedOnlyByHttpCalls();
    }

    @Test
    @DisplayName("[PAY-CB-07] HALF_OPEN 허가가 하나만 남아도 조회기는 그 허가로 선점과 조회를 끝낸다(허가를 두 번 받지 않는다)")
    void lastPermitCoversClaimAndCall() {
        ApproveCommand c = dueUnknown();
        halfOpen();
        for (int i = 0; i < 4; i++) {
            pgToss().tryAcquirePermission();
        }

        poller.poll();

        assertThat(PG.count(PAYMENTS)).isEqualTo(1);
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:UNKNOWN", "QUERY:UNKNOWN");
        assertThat(takeAllHalfOpenPermits()).isZero();
    }

    @Test
    @DisplayName(
            "[PAY-CB-07] HALF_OPEN에서 PG를 부르지 않고 끝나는 경로(0원 환불·검증 실패·CREATED 보상·조회 마감 멈춤)는 허가를 모두 돌려준다")
    void noCallPathsReturnPermits() {
        Refund zero = receive(approved(), "USER_REFUND", 0);
        Refund invalid = receive(newPayment(), "USER_REFUND", 4000); // CREATED 결제는 환불할 수 없다
        Refund created = receive(newPayment(), "SYSTEM_COMPENSATION", AMOUNT);
        ApproveCommand stopped =
                unknown("now() - INTERVAL '5' SECOND", "now() - INTERVAL '10' SECOND");
        halfOpen();

        userRefunds.execute(zero);
        userRefunds.execute(invalid);
        compensations.execute(created);
        poller.poll();

        assertThat(refundRow(zero)).containsEntry("status", "SUCCEEDED");
        assertThat(refundRow(invalid)).containsEntry("status", "FAILED");
        assertThat(refundRow(created)).containsEntry("status", "NO_CHARGE");
        assertThat(paymentRow(stopped.orderRef())).containsEntry("next_check_at", null);
        assertThat(PG.requests()).isEmpty();
        assertThat(takeAllHalfOpenPermits()).isEqualTo(5);
    }

    @Test
    @DisplayName(
            "[PAY-CB-07] HALF_OPEN에서 한 실행이 PG를 두 번 부르면(불명 환불의 조회 뒤 재요청) 첫 호출은 먼저 받은 허가, 둘째는 새 허가를 쓴다")
    void multiCallRunUsesOnePermitPerCall() {
        ApproveCommand payment = approved();
        Refund refund = receive(payment, "USER_REFUND", 4000);
        makeDue(refund);
        userRefunds.execute(refund); // CLOSED에서 503 → UNKNOWN
        assertThat(refundRow(refund)).containsEntry("status", "UNKNOWN");
        makeDue(refund);
        PG.reset();
        PG.respond(
                200,
                "{\"paymentKey\":\""
                        + payment.paymentKey()
                        + "\",\"orderId\":\"o\",\"status\":\"DONE\",\"totalAmount\":30000}");
        halfOpen();

        userRefunds.execute(refund);

        assertThat(PG.requests())
                .containsExactly(
                        "GET /v1/payments/" + payment.paymentKey(),
                        "POST /v1/payments/" + payment.paymentKey() + "/cancel");
        assertThat(pgToss().getMetrics().getNumberOfBufferedCalls()).isEqualTo(2);
        assertThat(takeAllHalfOpenPermits()).isEqualTo(3);
    }

    @Test
    @DisplayName("[PAY-CB-07] OPEN 중 접수 직후 실행이 건너뛴 시스템 보상은 그대로 남고 회복 뒤 재처리가 보낸다")
    void intakeCompensationSkippedWhileOpenIsRetriedAfterRecovery() {
        ApproveCommand payment = approved();
        Refund compensation = receive(payment, "SYSTEM_COMPENSATION", AMOUNT);
        makeDue(compensation);
        Map<String, Object> before = refundRow(compensation);
        pgToss().transitionToOpenState();

        intake.execute(compensation);

        assertThat(refundRow(compensation)).isEqualTo(before);
        assertThat(PG.requests()).isEmpty();

        pgToss().transitionToClosedState();
        compensationRetry.run();

        assertThat(PG.count("POST /v1/payments/" + payment.paymentKey() + "/cancel")).isEqualTo(1);
        assertThat(refundRow(compensation)).containsEntry("attempt_count", 1);
    }

    @Test
    @DisplayName("[PAY-CB-07] 선점 경합에서 진(0행) 환불·보상 실행은 먼저 받은 HALF_OPEN 허가를 돌려준다")
    void lostClaimReturnsPermit() {
        Refund userRefund = receive(approved(), "USER_REFUND", 4000);
        Refund compensation = receive(approved(), "SYSTEM_COMPENSATION", AMOUNT);
        makeNotDue(userRefund); // 다른 인스턴스가 먼저 선점해 다음 시각을 미뤘다
        makeNotDue(compensation);
        halfOpen();

        userRefunds.execute(userRefund);
        compensations.execute(compensation);

        assertThat(takeAllHalfOpenPermits()).isEqualTo(5);
        assertThat(refundRow(userRefund)).containsEntry("attempt_count", 0);
        assertThat(PG.requests()).isEmpty();
    }

    @Test
    @DisplayName(
            "[PAY-CB-07] 조회 마감이 지난 결과 불명은 OPEN 동안 그대로이고 ERROR도 없다. 회복 뒤 마지막 조회 1건을 받고, 그래도 불명이면 멈추고 ERROR를 남긴다")
    void deadlinePassedUnknownGetsOneCheckAfterRecovery(CapturedOutput output) {
        ApproveCommand c = unknown("now() - INTERVAL '20' SECOND", "now() - INTERVAL '10' SECOND");
        Map<String, Object> before = paymentRow(c.orderRef());
        pgToss().transitionToOpenState();

        poller.poll();

        assertThat(paymentRow(c.orderRef())).isEqualTo(before);
        assertThat(output.getAll()).doesNotContain("payment.recovery.deadline");

        pgToss().transitionToClosedState();
        poller.poll();

        assertThat(PG.count(PAYMENTS)).isEqualTo(1);
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:UNKNOWN", "QUERY:UNKNOWN");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT next_check_at = check_deadline_at + INTERVAL '1' SECOND"
                                        + " FROM payment WHERE order_ref = ?",
                                Boolean.class,
                                c.orderRef()))
                .isTrue();
        assertThat(output.getAll()).doesNotContain("payment.recovery.deadline");

        poller.poll();

        assertThat(PG.count(PAYMENTS)).isEqualTo(1);
        assertThat(paymentRow(c.orderRef())).containsEntry("next_check_at", null);
        assertThat(output.getAll()).contains("payment.recovery.deadline");
    }

    @Test
    @DisplayName("[PAY-CB-07] OPEN 중 접수 직후 실행이 건너뛴 환불은 그대로 남고 회복 뒤 재처리가 토스 취소 1건으로 보낸다")
    void intakeSkippedWhileOpenIsRetriedAfterRecovery() {
        ApproveCommand payment = approved();
        Refund refund = receive(payment, "USER_REFUND", 4000);
        makeDue(refund); // 접수 행은 곧바로 재처리 대상이다. DB와 JVM 시계 차이를 없앤다
        Map<String, Object> before = refundRow(refund);
        pgToss().transitionToOpenState();

        intake.execute(refund);

        assertThat(refundRow(refund)).isEqualTo(before);
        assertThat(PG.requests()).isEmpty();

        pgToss().transitionToClosedState();
        userRefunds.retryDue();

        assertThat(PG.count("POST /v1/payments/" + payment.paymentKey() + "/cancel")).isEqualTo(1);
        assertThat(refundRow(refund)).containsEntry("attempt_count", 1);
    }

    static final String PAYMENTS = "GET /v1/payments/";
}
