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

    public PgClient forPayment(Payment payment) {
        return forProvider(providerForPayment(payment));
    }

    public PgProvider providerForPayment(Payment payment) {
        String stored = payment.getPgProvider();
        try {
            PgProvider provider = PgProvider.valueOf(stored);
            forProvider(provider);
            return provider;
        } catch (IllegalArgumentException | NullPointerException e) {
            log.error("알 수 없는 결제 PG: paymentId={}, pgProvider={}", payment.getId(), stored);
            throw new IllegalArgumentException("알 수 없는 결제 PG: " + stored, e);
        }
    }
}
