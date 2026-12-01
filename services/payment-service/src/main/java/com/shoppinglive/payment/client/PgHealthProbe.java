package com.shoppinglive.payment.client;

import com.shoppinglive.payment.client.toss.TossPaymentsClient;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** HALF_OPEN일 때만 없는 결제를 조회해 PG 회복을 시험한다(PAY-CB-04). */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "payment.pg.health-probe.enabled", havingValue = "true")
public class PgHealthProbe {
    private final PgCircuit circuit;
    private final TossPaymentsClient toss;
    private final PgHealthProbeProperties properties;

    @Scheduled(
            fixedDelayString = "${payment.pg.health-probe.interval}",
            initialDelayString = "${payment.pg.health-probe.interval}")
    public void probe() {}
}
