package com.shoppinglive.payment.client;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.function.Supplier;

/** PG 하나의 서킷. 어댑터의 호출과 스케줄러의 선(先)허가를 같은 서킷 인스턴스로 다룬다. */
public class PgCircuit {
    private final CircuitBreaker circuitBreaker;

    public PgCircuit(CircuitBreaker circuitBreaker) {
        this.circuitBreaker = circuitBreaker;
    }

    public CircuitBreaker circuitBreaker() {
        return circuitBreaker;
    }

    public boolean runIfPermitted(Runnable work) {
        work.run();
        return true;
    }

    public <T> T call(Supplier<T> call) throws CallNotPermittedException {
        return call.get();
    }
}
