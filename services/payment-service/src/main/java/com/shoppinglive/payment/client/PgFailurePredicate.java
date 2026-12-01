package com.shoppinglive.payment.client;

import java.util.function.Predicate;

/** 서킷의 recordResult 판정. resilience4j가 설정의 클래스 이름으로 만들므로 public 기본 생성자가 있어야 한다. */
public class PgFailurePredicate implements Predicate<Object> {
    @Override
    public boolean test(Object result) {
        return false;
    }
}
