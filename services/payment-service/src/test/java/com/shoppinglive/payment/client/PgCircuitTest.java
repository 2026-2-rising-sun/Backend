package com.shoppinglive.payment.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 스케줄러가 먼저 받은 허가를 첫 PG 호출이 쓰고, 쓰지 않으면 돌려주는지 확인한다(PAY-CB-07). */
class PgCircuitTest {
    static final int HALF_OPEN_PERMITS = 5;

    CircuitBreaker breaker;
    PgCircuit circuit;
    final AtomicInteger works = new AtomicInteger();

    @BeforeEach
    void setUp() {
        breaker =
                CircuitBreaker.of(
                        "pgTest",
                        CircuitBreakerConfig.custom()
                                .permittedNumberOfCallsInHalfOpenState(HALF_OPEN_PERMITS)
                                .recordResult("fail"::equals)
                                .build());
        circuit = new PgCircuit(breaker);
    }

    /** CLOSED에서 HALF_OPEN으로 바로 갈 수 없어 OPEN을 거친다. */
    void halfOpen() {
        breaker.transitionToOpenState();
        breaker.transitionToHalfOpenState();
    }

    /** HALF_OPEN에서 남은 허가 수. 확인하면서 허가를 받으므로 확인 뒤에는 쓰지 않는다. */
    int remainingPermits() {
        int permits = 0;
        while (breaker.tryAcquirePermission()) {
            permits++;
        }
        return permits;
    }

    @Test
    @DisplayName("[PAY-CB-07] OPEN이면 작업을 실행하지 않고 false다")
    void openSkipsWork() {
        breaker.transitionToOpenState();

        assertThat(circuit.runIfPermitted(works::incrementAndGet)).isFalse();

        assertThat(works).hasValue(0);
    }

    @Test
    @DisplayName("[PAY-CB-02] OPEN이면 호출은 CallNotPermittedException이고 호출 본문을 실행하지 않는다")
    void openBlocksCall() {
        breaker.transitionToOpenState();

        assertThatThrownBy(() -> circuit.call(works::incrementAndGet))
                .isInstanceOf(CallNotPermittedException.class);
        assertThat(works).hasValue(0);
    }

    @Test
    @DisplayName("[PAY-CB-07] CLOSED면 작업을 실행하고 true다")
    void closedRunsWork() {
        assertThat(circuit.runIfPermitted(works::incrementAndGet)).isTrue();

        assertThat(works).hasValue(1);
    }

    @Test
    @DisplayName("[PAY-CB-07] HALF_OPEN에서 PG를 부르지 않은 작업(선점 0행)은 받은 허가를 돌려준다")
    void unusedPermitIsReleased() {
        halfOpen();

        assertThat(circuit.runIfPermitted(works::incrementAndGet)).isTrue();

        assertThat(remainingPermits()).isEqualTo(HALF_OPEN_PERMITS);
    }

    @Test
    @DisplayName("[PAY-CB-07] 작업이 예외로 끝나도 쓰지 않은 허가를 돌려준다")
    void permitIsReleasedOnException() {
        halfOpen();

        assertThatThrownBy(
                        () ->
                                circuit.runIfPermitted(
                                        () -> {
                                            throw new IllegalStateException("선점 중 실패");
                                        }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(remainingPermits()).isEqualTo(HALF_OPEN_PERMITS);
    }

    @Test
    @DisplayName("[PAY-CB-07] 작업 안의 첫 호출은 먼저 받은 허가를 쓰고 허가를 다시 받지 않는다")
    void firstCallUsesHeldPermit() {
        halfOpen();

        circuit.runIfPermitted(() -> circuit.call(() -> "ok"));

        assertThat(breaker.getMetrics().getNumberOfBufferedCalls()).isEqualTo(1);
        assertThat(remainingPermits()).isEqualTo(HALF_OPEN_PERMITS - 1);
    }

    @Test
    @DisplayName("[PAY-CB-07] CLOSED는 호출을 허용한다(스케줄러가 그 PG 대상을 조회한다)")
    void closedPermitsCalls() {
        assertThat(circuit.permitsCalls()).isTrue();
    }

    @Test
    @DisplayName(
            "[PAY-CB-07] OPEN·FORCED_OPEN은 호출을 허용하지 않고, 확인하며 허가를 요청하지 않는다(not_permitted가 늘지 않는다)")
    void openDoesNotPermitCallsWithoutAskingForPermit() {
        breaker.transitionToOpenState();
        assertThat(circuit.permitsCalls()).isFalse();
        breaker.transitionToForcedOpenState();
        assertThat(circuit.permitsCalls()).isFalse();

        assertThat(breaker.getMetrics().getNumberOfNotPermittedCalls()).isZero();
    }

    @Test
    @DisplayName("[PAY-CB-07] HALF_OPEN은 남은 허가가 있으면 허용하고, 확인에 쓴 허가는 돌려준다")
    void halfOpenWithPermitsPermitsCallsAndReturnsPermit() {
        halfOpen();

        assertThat(circuit.permitsCalls()).isTrue();

        assertThat(remainingPermits()).isEqualTo(HALF_OPEN_PERMITS);
    }

    @Test
    @DisplayName("[PAY-CB-07] HALF_OPEN 남은 허가가 0이면 호출을 허용하지 않는다")
    void halfOpenWithoutPermitsDoesNotPermitCalls() {
        halfOpen();
        for (int i = 0; i < HALF_OPEN_PERMITS; i++) {
            breaker.tryAcquirePermission();
        }

        assertThat(circuit.permitsCalls()).isFalse();
    }

    @Test
    @DisplayName("[PAY-CB-07] 먼저 받은 허가로 나간 호출이 Error로 끝나도 실패로 기록해 허가가 새지 않는다")
    void heldPermitCallEndingWithErrorIsRecorded() {
        halfOpen();

        assertThatThrownBy(
                        () ->
                                circuit.runIfPermitted(
                                        () ->
                                                circuit.call(
                                                        () -> {
                                                            throw new StackOverflowError();
                                                        })))
                .isInstanceOf(StackOverflowError.class);

        assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
        assertThat(remainingPermits()).isEqualTo(HALF_OPEN_PERMITS - 1);
    }

    @Test
    @DisplayName("[PAY-CB-07] HALF_OPEN 마지막 허가 하나로도 작업의 첫 호출이 나간다(허가를 두 번 받지 않는다)")
    void lastPermitIsEnoughForFirstCall() {
        halfOpen();
        for (int i = 0; i < HALF_OPEN_PERMITS - 1; i++) {
            breaker.tryAcquirePermission();
        }

        assertThat(circuit.runIfPermitted(() -> circuit.call(works::incrementAndGet))).isTrue();

        assertThat(works).hasValue(1);
        assertThat(remainingPermits()).isZero();
    }

    @Test
    @DisplayName("[PAY-CB-07] 바깥 작업의 허가가 남아 있으면 안쪽 작업은 새로 받지 않고 그 허가를 쓴다(허가가 새지 않는다)")
    void nestedRunReusesOuterPermit() {
        halfOpen();

        circuit.runIfPermitted(() -> circuit.runIfPermitted(() -> circuit.call(() -> "ok")));

        assertThat(breaker.getMetrics().getNumberOfBufferedCalls()).isEqualTo(1);
        assertThat(remainingPermits()).isEqualTo(HALF_OPEN_PERMITS - 1);
    }

    @Test
    @DisplayName("[PAY-CB-07] 같은 작업의 두 번째 호출은 허가를 새로 받는다")
    void secondCallAcquiresItsOwnPermit() {
        halfOpen();

        circuit.runIfPermitted(
                () -> {
                    circuit.call(() -> "ok");
                    circuit.call(() -> "ok");
                });

        assertThat(breaker.getMetrics().getNumberOfBufferedCalls()).isEqualTo(2);
        assertThat(remainingPermits()).isEqualTo(HALF_OPEN_PERMITS - 2);
    }

    @Test
    @DisplayName("[PAY-CB-07] 먼저 받은 허가는 그 서킷의 호출에만 쓴다. 다른 PG 서킷의 호출은 자기 허가를 받는다")
    void heldPermitBelongsToItsCircuit() {
        CircuitBreaker otherBreaker = CircuitBreaker.ofDefaults("pgOther");
        PgCircuit other = new PgCircuit(otherBreaker);
        otherBreaker.transitionToOpenState();
        halfOpen();

        circuit.runIfPermitted(
                () ->
                        assertThatThrownBy(() -> other.call(() -> "ok"))
                                .isInstanceOf(CallNotPermittedException.class));

        assertThat(remainingPermits()).isEqualTo(HALF_OPEN_PERMITS);
    }

    @Test
    @DisplayName("[PAY-CB-01] 먼저 받은 허가로 한 호출도 결과 판정(recordResult)으로 집계한다")
    void heldCallRecordsResult() {
        circuit.runIfPermitted(() -> circuit.call(() -> "fail"));
        circuit.call(() -> "fail");
        circuit.call(() -> "ok");

        assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isEqualTo(2);
        assertThat(breaker.getMetrics().getNumberOfSuccessfulCalls()).isEqualTo(1);
    }
}
