package com.shoppinglive.payment.client;

import com.shoppinglive.payment.client.toss.TossResult;
import java.util.function.Predicate;

/**
 * 서킷의 recordResult 판정(PAY-CB-01). 돈의 분류와 별개로 "이 PG가 지금 건강한가"로 센다. NotSent는 항상 실패, Unknown은 응답이 없거나
 * 5xx·408·429일 때만 실패, 나머지(Success·Declined·그 밖의 Unknown)는 PG가 응답했으므로 성공이다.
 *
 * <p>resilience4j가 설정의 클래스 이름으로 만들므로 public 기본 생성자가 있어야 한다.
 */
public class PgFailurePredicate implements Predicate<Object> {
    @Override
    public boolean test(Object result) {
        return switch (result) {
            case TossResult.NotSent notSent -> true;
            case TossResult.Unknown unknown -> unhealthy(unknown.httpStatus());
            case null, default -> false;
        };
    }

    private static boolean unhealthy(Integer status) {
        return status == null || status >= 500 || status == 408 || status == 429;
    }
}
