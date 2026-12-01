package com.shoppinglive.payment.client;

import com.shoppinglive.payment.payment.entity.Payment;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class PgClients {
    private final PgClient toss;
    private final PgClient mock2;

    public PgClients(PgClient toss, PgClient mock2) {
        this.toss = Objects.requireNonNull(toss, "toss");
        this.mock2 = mock2;
    }

    public PgClient forProvider(PgProvider provider) {
        return switch (provider) {
            case TOSS -> toss;
            case MOCK_2 -> {
                if (mock2 == null) {
                    throw new IllegalStateException(
                            "MOCK_2 PG 설정이 없습니다: payment.pg.mock2.base-url과 secret-key가 필요합니다");
                }
                yield mock2;
            }
        };
    }

    /** 새 결제의 후보가 될 수 있는지. MOCK_2는 설정이 있을 때만이다(PAY-ROUTE-01). */
    public boolean isConfigured(PgProvider provider) {
        return switch (provider) {
            case TOSS -> true;
            case MOCK_2 -> mock2 != null;
        };
    }

    public PgClient forPayment(Payment payment) {
        return forProvider(providerOf(payment));
    }

    /** 결제에 저장된 PG. 모르는 값이면 토스로 대체하지 않고 예외다(PAY-ROUTE-03). */
    public PgProvider providerOf(Payment payment) {
        String stored = payment.getPgProvider();
        try {
            return PgProvider.valueOf(stored);
        } catch (IllegalArgumentException | NullPointerException e) {
            log.error("알 수 없는 결제 PG: paymentId={}, pgProvider={}", payment.getId(), stored);
            throw new IllegalArgumentException("알 수 없는 결제 PG: " + stored, e);
        }
    }
}
