package com.shoppinglive.payment.client;

import com.shoppinglive.payment.client.toss.TossResult;
import com.shoppinglive.payment.payment.entity.Payment;
import java.time.Duration;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class PgClients {
    /** PG를 정할 수 없을 때 쓴다. 아무것도 보내지 않으므로 기존 "보내지 않음" 재시도 규칙을 그대로 탄다. */
    private static final PgClient NOT_SENT =
            new PgClient() {
                private final TossResult result = new TossResult.NotSent("PG를 정할 수 없어 보내지 않았다");

                @Override
                public TossResult confirm(
                        String paymentKey, String orderId, long amount, String idempotencyKey) {
                    return result;
                }

                @Override
                public TossResult getPayment(String paymentKey) {
                    return result;
                }

                @Override
                public TossResult cancel(
                        String paymentKey, String cancelReason, String idempotencyKey) {
                    return result;
                }

                @Override
                public TossResult cancel(
                        String paymentKey,
                        String cancelReason,
                        String idempotencyKey,
                        Long cancelAmount) {
                    return result;
                }

                @Override
                public TossResult probe(Duration deadline) {
                    return result;
                }
            };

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

    /** 선점 때 PG를 정하지 못했으면(null) 아무것도 보내지 않고 NotSent를 돌려주는 클라이언트다. */
    public PgClient forClaim(PgProvider provider) {
        return provider == null ? NOT_SENT : forProvider(provider);
    }

    /** 복구 경로용. PG를 정할 수 없으면 원인 값을 남기고 null이다. 호출자는 보내지 못한 시도로 처리한다. */
    public PgProvider providerOrNull(Payment payment) {
        try {
            return providerForPayment(payment);
        } catch (IllegalArgumentException | IllegalStateException e) {
            log.error(
                    "PG를 정할 수 없어 호출하지 않는다: paymentId={}, pgProvider={}, reason={}",
                    payment.getId(),
                    payment.getPgProvider(),
                    e.getMessage());
            return null;
        }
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
