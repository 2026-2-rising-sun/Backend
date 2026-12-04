package com.shoppinglive.payment.client;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

/**
 * PG 하나의 서킷. 어댑터의 호출({@link #call})과 스케줄러의 선(先)허가({@link #runIfPermitted})가 같은 서킷 인스턴스를 쓴다. 서킷은
 * {@code CircuitBreakerRegistry}에서 꺼내 application.yml 설정과 지표가 붙은 것을 넣는다.
 *
 * <p>스케줄러는 마감 검사·선점 전에 허가를 받는다(PAY-CB-07). 받은 허가는 같은 스레드의 이 서킷 첫 호출이 쓰고, 호출 없이 끝나면(선점 0행 등) 돌려준다.
 * 그래서 HALF_OPEN 허용 수를 두 번 쓰지 않고, 허가 없는 건은 아무것도 바꾸지 않는다.
 */
@Slf4j
public class PgCircuit {
    private final CircuitBreaker circuitBreaker;

    /** 이 스레드가 먼저 받아 아직 쓰지 않은 허가. 서킷마다 따로 둔다. */
    private final ThreadLocal<Boolean> heldPermit = new ThreadLocal<>();

    public PgCircuit(CircuitBreaker circuitBreaker) {
        this.circuitBreaker = circuitBreaker;
        circuitBreaker
                .getEventPublisher()
                .onStateTransition(e -> logTransition(e.getStateTransition()));
    }

    public CircuitBreaker circuitBreaker() {
        return circuitBreaker;
    }

    public State state() {
        return circuitBreaker.getState();
    }

    /**
     * 지금 호출을 허용하는지. 스케줄러가 막힌 PG의 대상을 조회하지 않을 때 쓴다. OPEN·FORCED_OPEN은 허가를 요청하지 않고 false다(대기가 끝나면 자동
     * 전환한다). HALF_OPEN은 남은 허가가 있는지 받아 보고 바로 돌려준다.
     */
    public boolean permitsCalls() {
        return switch (circuitBreaker.getState()) {
            case OPEN, FORCED_OPEN -> false;
            case HALF_OPEN -> {
                if (!circuitBreaker.tryAcquirePermission()) {
                    yield false;
                }
                circuitBreaker.releasePermission();
                yield true;
            }
            default -> true;
        };
    }

    /**
     * 허가를 받았으면 work를 실행하고 true, 못 받았으면 실행하지 않고 false다. 바깥 작업이 받아 둔 허가가 아직 있으면 새로 받지 않고 그 허가로
     * 실행한다(안쪽에서 덮어써 바깥 허가가 새지 않게).
     */
    public boolean runIfPermitted(Runnable work) {
        if (heldPermit.get() != null) {
            work.run();
            return true;
        }
        if (!circuitBreaker.tryAcquirePermission()) {
            return false;
        }
        heldPermit.set(Boolean.TRUE);
        try {
            work.run();
        } finally {
            if (heldPermit.get() != null) {
                heldPermit.remove();
                circuitBreaker.releasePermission();
            }
        }
        return true;
    }

    /**
     * 서킷을 거쳐 호출하고 결과를 recordResult로 집계한다. 먼저 받은 허가가 있으면 그것을 쓴다.
     *
     * @throws CallNotPermittedException 허가가 없다. 호출 본문은 실행하지 않았다
     */
    public <T> T call(Supplier<T> call) throws CallNotPermittedException {
        if (heldPermit.get() == null) {
            return circuitBreaker.executeSupplier(call);
        }
        heldPermit.remove();
        long start = circuitBreaker.getCurrentTimestamp();
        try {
            T result = call.get();
            circuitBreaker.onResult(elapsed(start), circuitBreaker.getTimestampUnit(), result);
            return result;
        } catch (RuntimeException | Error e) {
            // 먼저 받은 허가는 기록해야 돌아온다. Error도 놓치면 HALF_OPEN 허용 수가 샌다
            circuitBreaker.onError(elapsed(start), circuitBreaker.getTimestampUnit(), e);
            throw e;
        }
    }

    private long elapsed(long start) {
        return circuitBreaker.getCurrentTimestamp() - start;
    }

    private void logTransition(CircuitBreaker.StateTransition transition) {
        String message = "PG 서킷 상태 전이: name={}, from={}, to={}";
        if (transition.getToState() == State.OPEN || transition.getToState() == State.FORCED_OPEN) {
            log.warn(
                    message,
                    circuitBreaker.getName(),
                    transition.getFromState(),
                    transition.getToState());
        } else {
            log.info(
                    message,
                    circuitBreaker.getName(),
                    transition.getFromState(),
                    transition.getToState());
        }
    }
}
