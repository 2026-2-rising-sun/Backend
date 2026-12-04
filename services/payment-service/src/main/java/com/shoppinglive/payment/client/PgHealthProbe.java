package com.shoppinglive.payment.client;

import com.shoppinglive.payment.client.toss.TossResult;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * PG마다 서킷이 HALF_OPEN일 때만 없는 결제를 서킷을 거쳐 조회해 회복을 시험한다(PAY-CB-04). 실제 호출이 없어도 HALF_OPEN 판정이 끝나게 한다.
 * 404(없는 결제)는 PG가 응답한 것이라 성공으로 센다. 서킷은 파드마다 따로라 여러 인스턴스에서 돌아도 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "payment.pg.health-probe.enabled", havingValue = "true")
public class PgHealthProbe {
    private final PgCircuits circuits;
    private final PgClients clients;
    private final PgHealthProbeProperties properties;

    @Scheduled(
            fixedDelayString = "${payment.pg.health-probe.interval}",
            initialDelayString = "${payment.pg.health-probe.interval}")
    public void probe() {
        for (PgProvider provider : PgProvider.values()) {
            // OPEN·FORCED_OPEN에서는 어차피 막힌다
            if (circuits.forProvider(provider).state() != State.HALF_OPEN) {
                continue;
            }
            TossResult result = clients.forProvider(provider).probe(properties.readTimeout());
            log.info(
                    "PG 시험 조회: pgProvider={}, result={}, httpStatus={}",
                    provider,
                    result.getClass().getSimpleName(),
                    result.httpStatus());
        }
    }
}
