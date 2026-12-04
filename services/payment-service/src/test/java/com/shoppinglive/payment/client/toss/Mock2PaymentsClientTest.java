package com.shoppinglive.payment.client.toss;

/** 동일한 응답 분류를 두 번째 PG 주소에서도 검증한다. */
class Mock2PaymentsClientTest extends TossPaymentsClientTest {
    @Override
    String baseUrl() {
        return "https://mock2.test";
    }
}
