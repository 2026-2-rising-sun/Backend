package com.shoppinglive.payment.client;

import java.util.Arrays;
import java.util.List;

public enum PgProvider {
    TOSS,
    MOCK_2;

    /** pg_provider 열에 저장하는 값 전부. 이 밖의 값은 모르는 PG다. */
    public static List<String> names() {
        return Arrays.stream(values()).map(Enum::name).toList();
    }
}
