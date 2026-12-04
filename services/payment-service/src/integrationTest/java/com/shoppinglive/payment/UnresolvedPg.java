package com.shoppinglive.payment;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 저장 PG를 모르는 값으로 바꿔 PG를 정할 수 없는 결제를 만든다. 미설정 MOCK_2도 운영 코드에서는 같은 null 경로라 {@code
 * PgClientRoutingTest}의 단위 테스트에서 본다.
 */
final class UnresolvedPg {
    static final String PROVIDER = "UNKNOWN_PG";

    private UnresolvedPg() {}

    static void set(JdbcTemplate jdbc, long paymentId) {
        jdbc.update("UPDATE payment SET pg_provider = ? WHERE id = ?", PROVIDER, paymentId);
    }

    /** PG를 정하지 못한 원인 값이 남은 ERROR 줄 수. */
    static long causeLogs(String output, long paymentId) {
        return output.lines()
                .filter(l -> l.contains("PG를 정할 수 없"))
                .filter(l -> l.contains("paymentId=" + paymentId + ","))
                .filter(l -> l.contains("pgProvider=" + PROVIDER))
                .count();
    }
}
