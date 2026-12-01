package com.shoppinglive.payment.client;

import com.shoppinglive.payment.payment.entity.Payment;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * PG별 서킷. 스케줄러·보상 취소는 결제의 pg_provider로 서킷을 골라 선점 전에 허가를 받는다(PAY-CB-07). 각 PG 클라이언트가 가진 것과 같은 {@link
 * PgCircuit} 인스턴스여야 먼저 받은 허가를 그 PG의 첫 호출이 쓴다.
 */
public class PgCircuits {
    /** 늘 허가하고 결과를 집계하지 않는 서킷(DISABLED). 레지스트리 밖이라 지표에 나오지 않는다. */
    private static final PgCircuit UNRESOLVED = unresolved();

    private final Map<PgProvider, PgCircuit> circuits;

    public PgCircuits(Map<PgProvider, PgCircuit> circuits) {
        this.circuits = Map.copyOf(circuits);
    }

    public PgCircuit forProvider(PgProvider provider) {
        return circuits.get(provider);
    }

    /**
     * 지금 호출을 허용하는 PG. 스케줄러는 이 PG마다 따로 묶음을 조회한다. 막힌 PG의 대상이 묶음 한도를 채워 다른 PG 대상이 밀리지 않게 한다(한 PG 장애가
     * 다른 PG를 막지 않는다).
     */
    public List<PgProvider> permittedProviders() {
        return Arrays.stream(PgProvider.values())
                .filter(p -> forProvider(p).permitsCalls())
                .toList();
    }

    /**
     * 결제의 PG 서킷. pg_provider를 해석할 수 없으면 서킷 허가 대상이 아니므로 늘 허가하는 서킷을 돌려준다. 작업은 PG를 해석하는 실행 경로(선점·로그)가
     * 처리한다.
     */
    public PgCircuit forPayment(Payment payment) {
        try {
            return forProvider(PgProvider.valueOf(payment.getPgProvider()));
        } catch (IllegalArgumentException | NullPointerException e) {
            return UNRESOLVED;
        }
    }

    private static PgCircuit unresolved() {
        CircuitBreaker breaker = CircuitBreaker.ofDefaults("pgUnresolved");
        breaker.transitionToDisabledState();
        return new PgCircuit(breaker);
    }
}
