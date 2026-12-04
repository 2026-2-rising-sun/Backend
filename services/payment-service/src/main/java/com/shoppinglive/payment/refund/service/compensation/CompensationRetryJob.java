package com.shoppinglive.payment.refund.service.compensation;

import com.shoppinglive.payment.client.PgCircuits;
import com.shoppinglive.payment.client.PgProvider;
import com.shoppinglive.payment.refund.entity.RefundPurpose;
import com.shoppinglive.payment.refund.repository.RefundRepository;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 끝나지 못한 시스템 보상을 다시 집는다(REF-EXEC-01). 호출을 허용하는 PG마다 따로 집고, 모르는 PG는 1건 집어 PG 해석 실패 처리 경로로 넘긴다. 선점과
 * 예외 처리는 실행기가 건별로 한다.
 */
@Component
@RequiredArgsConstructor
@EnableConfigurationProperties(CompensationProperties.class)
public class CompensationRetryJob {
    private final RefundRepository refunds;
    private final CompensationExecutor executor;
    private final CompensationProperties properties;
    private final PgCircuits circuits;

    public void run() {
        Instant now = Instant.now();
        String purpose = RefundPurpose.SYSTEM_COMPENSATION.name();
        for (PgProvider provider : circuits.permittedProviders()) {
            refunds.findDueOnPg(purpose, provider.name(), now, properties.batchSize())
                    .forEach(executor::execute);
        }
        refunds.findDueOnUnknownPg(purpose, PgProvider.names(), now).forEach(executor::execute);
    }
}
