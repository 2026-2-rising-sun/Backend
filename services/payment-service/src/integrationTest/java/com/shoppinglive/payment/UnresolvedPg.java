package com.shoppinglive.payment;

import com.shoppinglive.payment.client.PgClients;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 결제의 저장 PG를 정할 수 없게 만든다. MOCK_2는 설정이 빠진 것처럼 PgClients의 MOCK_2 클라이언트를 비우고, close에서 되돌린다. 컨텍스트를 따로
 * 띄우지 않으려고 공유 빈을 잠시 바꾸므로 반드시 try-with-resources로 쓴다.
 */
final class UnresolvedPg implements AutoCloseable {
    private final PgClients clients;
    private final Object mock2;

    private UnresolvedPg(PgClients clients) {
        this.clients = clients;
        this.mock2 = ReflectionTestUtils.getField(clients, "mock2");
    }

    static UnresolvedPg of(String provider, long paymentId, JdbcTemplate jdbc, PgClients clients) {
        jdbc.update("UPDATE payment SET pg_provider = ? WHERE id = ?", provider, paymentId);
        UnresolvedPg unresolved = new UnresolvedPg(clients);
        if ("MOCK_2".equals(provider)) {
            ReflectionTestUtils.setField(clients, "mock2", null);
        }
        return unresolved;
    }

    /** PG를 정하지 못한 원인 값이 남은 ERROR 줄 수. */
    static long causeLogs(String output, long paymentId, String provider) {
        return output.lines()
                .filter(l -> l.contains("PG를 정할 수 없"))
                .filter(l -> l.contains("paymentId=" + paymentId + ","))
                .filter(l -> l.contains("pgProvider=" + provider))
                .count();
    }

    @Override
    public void close() {
        ReflectionTestUtils.setField(clients, "mock2", mock2);
    }
}
