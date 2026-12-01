package com.shoppinglive.payment.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.payment.client.toss.TossResult;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.StateTransition;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 실제 Spring 빈(pgToss 서킷 + 토스 클라이언트 + 로컬 PG)으로 차단과 상태 전이를 확인한다. 시간 대신 상태 전이 메서드를 쓴다. */
class PgCircuitBreakerTest extends PgCircuitTestSupport {
    static final TossResult BLOCKED = new TossResult.NotSent("PG 서킷 열림");

    final List<StateTransition> transitions = new CopyOnWriteArrayList<>();

    @BeforeEach
    void recordTransitions() {
        pgToss().getEventPublisher()
                .onStateTransition(e -> transitions.add(e.getStateTransition()));
    }

    void fail(int times) {
        PG.respond(503, "{}");
        for (int i = 0; i < times; i++) {
            toss.getPayment("pk-fail-" + i);
        }
    }

    void succeed(int times) {
        PG.respond(200, done("pk-ok"));
        for (int i = 0; i < times; i++) {
            assertThat(toss.getPayment("pk-ok")).isInstanceOf(TossResult.Success.class);
        }
    }

    @Test
    @DisplayName("[PAY-CB-02] OPEN이면 승인·조회·취소·부분 취소 모두 HTTP를 보내지 않고 NotSent(PG 서킷 열림)다")
    void openBlocksEveryCall() {
        pgToss().transitionToOpenState();

        assertThat(toss.confirm("pk", "pg-order", 1000, "confirm-pg-order")).isEqualTo(BLOCKED);
        assertThat(toss.getPayment("pk")).isEqualTo(BLOCKED);
        assertThat(toss.cancel("pk", "사유", "cancel-pg-order")).isEqualTo(BLOCKED);
        assertThat(toss.cancel("pk", "사유", "refund-1", 500L)).isEqualTo(BLOCKED);

        assertThat(PG.requests()).isEmpty();
        assertThat(pgToss().getMetrics().getNumberOfNotPermittedCalls()).isEqualTo(4);
    }

    @Test
    @DisplayName("[PAY-CB-03] CLOSED → OPEN(실패율) → HALF_OPEN → CLOSED(시험 호출 5건 성공)")
    void recoversThroughHalfOpen() {
        fail(10);
        assertThat(pgToss().getState())
                .isEqualTo(io.github.resilience4j.circuitbreaker.CircuitBreaker.State.OPEN);

        pgToss().transitionToHalfOpenState(); // 운영은 대기 시간 뒤 자동 전환(automatic-transition)
        succeed(5);

        assertThat(transitions)
                .containsExactly(
                        StateTransition.CLOSED_TO_OPEN,
                        StateTransition.OPEN_TO_HALF_OPEN,
                        StateTransition.HALF_OPEN_TO_CLOSED);
        assertThat(PG.requests()).hasSize(15);
    }

    @Test
    @DisplayName("[PAY-CB-03] HALF_OPEN에서 시험 호출이 실패하면 다시 OPEN이고 이후 호출은 보내지 않는다")
    void halfOpenFailureReopens() {
        halfOpen();

        fail(5);

        assertThat(transitions)
                .containsExactly(
                        StateTransition.CLOSED_TO_OPEN,
                        StateTransition.OPEN_TO_HALF_OPEN,
                        StateTransition.HALF_OPEN_TO_OPEN);
        assertThat(toss.getPayment("pk-after")).isEqualTo(BLOCKED);
        assertThat(PG.requests()).hasSize(5);
    }

    @Test
    @DisplayName("[PAY-CB-02] HALF_OPEN 허용 수를 넘은 호출도 HTTP를 보내지 않고 NotSent(PG 서킷 열림)다")
    void halfOpenOverflowIsBlocked() {
        halfOpen();
        int permits = 0;
        while (pgToss().tryAcquirePermission()) {
            permits++;
        }

        assertThat(toss.confirm("pk", "pg-order", 1000, "confirm-pg-order")).isEqualTo(BLOCKED);

        assertThat(permits).isEqualTo(5);
        assertThat(PG.requests()).isEmpty();
    }

    @Test
    @DisplayName("[PAY-CB-01] 카드 거절 같은 업무 거절(Declined)은 실패로 세지 않아 서킷을 열지 않는다")
    void declinedDoesNotOpen() {
        PG.respond(400, "{\"code\":\"REJECT_CARD_PAYMENT\",\"message\":\"거절\"}");
        for (int i = 0; i < 20; i++) {
            assertThat(toss.confirm("pk-" + i, "pg-order-" + i, 1000, "confirm-" + i))
                    .isInstanceOf(TossResult.Declined.class);
        }

        assertThat(pgToss().getState())
                .isEqualTo(io.github.resilience4j.circuitbreaker.CircuitBreaker.State.CLOSED);
        assertThat(pgToss().getMetrics().getNumberOfFailedCalls()).isZero();
    }
}
