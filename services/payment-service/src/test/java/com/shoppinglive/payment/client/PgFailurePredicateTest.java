package com.shoppinglive.payment.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.payment.client.toss.TossPayment;
import com.shoppinglive.payment.client.toss.TossResult;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** 판정표(400-cb-policy "실패로 셀 결과")의 행마다 서킷 집계를 확인한다. */
class PgFailurePredicateTest {

    /** 판정표 행. 운영 빈 배선 테스트(PgCircuitWiringTest)도 같은 표를 쓴다. */
    public static Stream<Arguments> table() {
        return Stream.of(
                Arguments.of("NotSent 응답 없음(연결 실패·키 없음)", new TossResult.NotSent("연결 실패"), true),
                Arguments.of("NotSent 401 우리 키 오류", new TossResult.NotSent("HTTP 401", 401), true),
                Arguments.of(
                        "NotSent 400 INVALID_API_KEY",
                        new TossResult.NotSent("HTTP 400 INVALID_API_KEY", 400),
                        true),
                Arguments.of(
                        "NotSent 403 API_KEY_ACCESS_DENIED",
                        new TossResult.NotSent("HTTP 403 API_KEY_ACCESS_DENIED", 403),
                        true),
                Arguments.of(
                        "NotSent 키 미설정",
                        new TossResult.NotSent("payment.toss.secret-key 미설정"),
                        true),
                Arguments.of("Unknown 응답 없음(읽기 타임아웃)", new TossResult.Unknown("응답 데드라인 초과"), true),
                Arguments.of("Unknown 500", new TossResult.Unknown("HTTP 500", 500), true),
                Arguments.of("Unknown 503", new TossResult.Unknown("HTTP 503", 503), true),
                Arguments.of("Unknown 599", new TossResult.Unknown("HTTP 599", 599), true),
                Arguments.of("Unknown 408", new TossResult.Unknown("HTTP 408", 408), true),
                Arguments.of("Unknown 429", new TossResult.Unknown("HTTP 429", 429), true),
                Arguments.of(
                        "Unknown 400 ALREADY_PROCESSING_REQUEST",
                        new TossResult.Unknown("HTTP 400 ALREADY_PROCESSING_REQUEST", 400),
                        false),
                Arguments.of(
                        "Unknown 403 FORBIDDEN_CONSECUTIVE_REQUEST",
                        new TossResult.Unknown("HTTP 403 FORBIDDEN_CONSECUTIVE_REQUEST", 403),
                        false),
                Arguments.of(
                        "Unknown 409 IDEMPOTENT_REQUEST_PROCESSING",
                        new TossResult.Unknown("HTTP 409 IDEMPOTENT_REQUEST_PROCESSING", 409),
                        false),
                Arguments.of(
                        "Unknown 404 오류 code 없음",
                        new TossResult.Unknown("HTTP 404 오류 code를 읽지 못함", 404),
                        false),
                Arguments.of(
                        "Unknown 200 상태 불일치",
                        new TossResult.Unknown("HTTP 200 결제 상태 불일치", 200),
                        false),
                Arguments.of(
                        "Unknown 3xx 분류하지 못한 응답",
                        new TossResult.Unknown("분류하지 못한 HTTP 302", 302),
                        false),
                Arguments.of(
                        "Declined 404 없는 결제(시험 조회)",
                        new TossResult.Declined("NOT_FOUND_PAYMENT", "없음", 404),
                        false),
                Arguments.of(
                        "Declined 400 카드 거절",
                        new TossResult.Declined("REJECT_CARD_PAYMENT", "거절", 400),
                        false),
                Arguments.of(
                        "Success",
                        new TossResult.Success(
                                new TossPayment("pk", "o", "DONE", 1000, null, true)),
                        false));
    }

    @ParameterizedTest(name = "{0} → 실패 {2}")
    @MethodSource("table")
    @DisplayName("[PAY-CB-01] NotSent는 항상, Unknown은 응답 없음·5xx·408·429만 실패로 센다")
    void classifies(String row, TossResult result, boolean failure) {
        assertThat(new PgFailurePredicate().test(result)).as(row).isEqualTo(failure);
    }

    @org.junit.jupiter.api.Test
    @DisplayName("[PAY-CB-01] TossResult가 아닌 값은 실패로 세지 않는다")
    void otherValuesAreNotFailures() {
        assertThat(new PgFailurePredicate().test(null)).isFalse();
        assertThat(new PgFailurePredicate().test("x")).isFalse();
    }
}
