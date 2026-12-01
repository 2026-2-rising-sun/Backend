package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.shoppinglive.payment.config.PaymentError;
import com.shoppinglive.payment.config.PaymentException;
import com.shoppinglive.payment.payment.entity.Payment;
import com.shoppinglive.payment.payment.service.ApprovalService.ApproveCommand;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결제창 재선택(PG 변경)과 승인 시작이 같은 결제에 동시에 오는 경합(PAY-ROUTE-06). 테스트가 결제 행을 {@code FOR UPDATE}로 잡아 두 요청을 행
 * 잠금 앞에 세운 뒤 놓는다. 잠금을 기다리는 순서대로 행을 얻으므로 어느 쪽이 먼저인지 정할 수 있다.
 *
 * <p>불변식: 결제창 -1은 결제 생성이 TOSS로 연 것이다. 그 결제창의 CONFIRM은 TOSS로만 가고, CONFIRM을 보낸 PG는 결제 행의 pg_provider와
 * 같다. 재선택과 승인 시작 중 정확히 한쪽만 이긴다.
 */
class PgReselectConcurrencyPostgresTest extends PgCircuitPostgresTestSupport {
    static final String CONFIRM = "POST /v1/payments/confirm";

    @Autowired TransactionTemplate tx;

    ExecutorService pool;

    @BeforeEach
    void declineAndPool() {
        // 승인이 이기면 한 번만 부르고 끝나게 카드 거절로 답한다
        PG.respond(400, "{\"code\":\"REJECT_CARD_PAYMENT\",\"message\":\"거절\"}");
        PG2.respond(400, "{\"code\":\"REJECT_CARD_PAYMENT\",\"message\":\"거절\"}");
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void shutdown() {
        pool.shutdownNow();
    }

    /** 경합 결과: 결제창 요청이 받은 결제(진 경우 null)와 예외, 승인 요청의 예외. */
    record Race(Payment checkout, Exception checkoutError, Exception approvalError) {}

    @RepeatedTest(5)
    @DisplayName(
            "[PAY-ROUTE-06] 승인 시작이 먼저 행을 얻으면 CONFIRM은 TOSS로 가고 재선택은 409로 지며 pg_provider는 TOSS다")
    void approvalFirst() throws Exception {
        ApproveCommand c = racePayment();

        Race race = race(c, true);

        assertThat(PG.count(CONFIRM)).isEqualTo(1);
        assertThat(PG2.count(CONFIRM)).isZero();
        assertThat(race.checkout()).isNull();
        assertThat(race.checkoutError())
                .isInstanceOfSatisfying(
                        PaymentException.class,
                        e -> assertThat(e.error()).isEqualTo(PaymentError.PAYMENT_CLOSED));
        assertThat(race.approvalError()).isNull();
        assertThat(pgProvider(c)).isEqualTo("TOSS");
    }

    @RepeatedTest(5)
    @DisplayName(
            "[PAY-ROUTE-06] 재선택이 먼저 행을 얻으면 결제창 -2가 MOCK_2로 열리고, 옛 결제창 승인은 STALE_CHECKOUT으로 PG를 부르지 않는다")
    void reselectFirst() throws Exception {
        ApproveCommand c = racePayment();

        Race race = race(c, false);

        assertThat(PG.requests()).isEmpty();
        assertThat(PG2.requests()).isEmpty();
        assertThat(race.checkout().getPgProvider()).isEqualTo("MOCK_2");
        assertThat(race.checkout().getPgOrderId()).isEqualTo(c.orderRef() + "-2");
        assertThat(race.approvalError())
                .isInstanceOfSatisfying(
                        PaymentException.class,
                        e -> assertThat(e.error()).isEqualTo(PaymentError.STALE_CHECKOUT));
        assertThat(pgProvider(c)).isEqualTo("MOCK_2");
    }

    @RepeatedTest(20)
    @DisplayName(
            "[PAY-ROUTE-06] 순서를 정하지 않고 동시에 보내도 한쪽만 이기고, CONFIRM을 보낸 PG는 결제 행의 pg_provider와 같으며 -1의 CONFIRM은 MOCK_2로 가지 않는다")
    void freeRace() throws Exception {
        ApproveCommand c = racePayment();

        Race race = race(c, null);

        long toss = PG.count(CONFIRM);
        assertThat(PG2.count(CONFIRM)).isZero();
        boolean reselected = race.checkout() != null;
        assertThat(reselected).isNotEqualTo(toss > 0);
        if (reselected) {
            assertThat(race.checkout().getPgProvider())
                    .isEqualTo(pgProvider(c))
                    .isEqualTo("MOCK_2");
        } else {
            assertThat(toss).isEqualTo(1);
            assertThat(pgProvider(c)).isEqualTo("TOSS");
        }
    }

    /** 토스로 정해진 결제창 -1의 결제를 만든 뒤 토스 새 결제 차단을 켠다. 재선택은 MOCK_2를 고르고, 기존 결제의 승인은 토스로 간다. */
    ApproveCommand racePayment() {
        ApproveCommand c = newPayment();
        assertThat(pgProvider(c)).isEqualTo("TOSS");
        jdbc.update(
                "INSERT INTO pg_routing_block (pg_provider, blocked, updated_at) VALUES ('TOSS', true, now())");
        return c;
    }

    /**
     * 결제 행을 잡은 채 결제창·승인 요청을 보내고, 둘 다 행 잠금을 기다릴 때 놓는다. approvalFirst가 true면 승인을 먼저 세우고, false면 결제창을
     * 먼저, null이면 동시에 보낸다.
     */
    Race race(ApproveCommand c, Boolean approvalFirst) throws Exception {
        Future<?>[] futures =
                tx.execute(
                        s -> {
                            jdbc.queryForObject(
                                    "SELECT id FROM payment WHERE order_ref = ? FOR UPDATE",
                                    Long.class,
                                    c.orderRef());
                            Callable<Payment> openCheckout =
                                    () -> payments.openCheckout(c.orderRef());
                            Callable<Object> approve = () -> approvals.approve(c);
                            Future<?> first;
                            Future<?> second;
                            if (approvalFirst == null) {
                                first = pool.submit(openCheckout);
                                second = pool.submit(approve);
                                awaitWaiters(2);
                                return new Future<?>[] {first, second};
                            }
                            if (approvalFirst) {
                                second = pool.submit(approve);
                                awaitWaiters(1);
                                first = pool.submit(openCheckout);
                            } else {
                                first = pool.submit(openCheckout);
                                awaitWaiters(1);
                                second = pool.submit(approve);
                            }
                            awaitWaiters(2);
                            return new Future<?>[] {first, second};
                        });
        Payment opened = null;
        Exception checkoutError = null;
        try {
            opened = (Payment) futures[0].get(30, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            checkoutError = (Exception) e.getCause();
        }
        Exception approvalError = null;
        try {
            futures[1].get(30, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            approvalError = (Exception) e.getCause();
        }
        return new Race(opened, checkoutError, approvalError);
    }

    /** 이 트랜잭션(테스트)이 잡은 잠금을 직접·간접으로 기다리는 백엔드 수가 n이 될 때까지. 같은 연결에서 묻는다. */
    void awaitWaiters(int n) {
        await().atMost(Duration.ofSeconds(10))
                .pollInSameThread()
                .pollInterval(Duration.ofMillis(5))
                .until(
                        () ->
                                jdbc.queryForObject(
                                                """
                                                WITH RECURSIVE w(pid) AS (
                                                    SELECT pid FROM pg_stat_activity
                                                     WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))
                                                    UNION
                                                    SELECT a.pid FROM pg_stat_activity a JOIN w
                                                        ON w.pid = ANY(pg_blocking_pids(a.pid)))
                                                SELECT count(*) FROM w
                                                """,
                                                Integer.class)
                                        >= n);
    }

    String pgProvider(ApproveCommand c) {
        return jdbc.queryForObject(
                "SELECT pg_provider FROM payment WHERE order_ref = ?", String.class, c.orderRef());
    }
}
