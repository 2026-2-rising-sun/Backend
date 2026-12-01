package com.shoppinglive.payment.client;

import com.shoppinglive.payment.payment.entity.Payment;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * PG별 서킷. 스케줄러·보상 취소는 결제의 pg_provider로 서킷을 골라 선점 전에 허가를 받는다(PAY-CB-07). 각 PG 클라이언트가 가진 것과 같은 {@link
 * PgCircuit} 인스턴스여야 먼저 받은 허가를 그 PG의 첫 호출이 쓴다.
 */
public class PgCircuits {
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

    /** 모르는 pg_provider면 예외다. 호출자는 선점 전이라 아무것도 바꾸지 않고 끝난다. */
    public PgCircuit forPayment(Payment payment) {
        return forProvider(PgProvider.valueOf(payment.getPgProvider()));
    }
}
