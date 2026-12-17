package com.shoppinglive.analytics.behavior;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BehaviorEventParserTest {
    private static final Instant RECEIVED_AT = Instant.parse("2026-12-09T03:12:47.004Z");
    private static final String MEMBER_ID = "11111111-1111-4111-8111-111111111111";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ObjectNode purchaseClick() {
        return MAPPER.createObjectNode()
                .put("eventId", "7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e21")
                .put("eventType", "PURCHASE_CLICK")
                .put("occurredAt", "2026-12-09T03:12:45.120Z")
                .put("visitorId", "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c")
                .put("sessionId", "c3a1e2d4-5b6f-4a7c-8d9e-0f1a2b3c4d5e")
                .put("screen", "PRODUCT_DETAIL")
                .put("productId", 501)
                .put("action", "BUY_NOW")
                .put("quantity", 1);
    }

    private static boolean accepted(Consumer<ObjectNode> change) {
        ObjectNode item = purchaseClick();
        change.accept(item);
        return BehaviorEventParser.parse(item, null, RECEIVED_AT).isPresent();
    }

    @Test
    @DisplayName("구매 클릭은 설계 문서 예시와 같은 봉투가 되고 화면이 보낸 memberId와 개인정보는 담지 않는다")
    void buildsEnvelopeFromSpecExample() throws Exception {
        ObjectNode item =
                purchaseClick()
                        .put("memberId", "99999999-9999-4999-8999-999999999999")
                        .put("email", "buyer@example.com")
                        .put("userAgent", "Mozilla/5.0");

        var event = BehaviorEventParser.parse(item, MEMBER_ID, RECEIVED_AT).orElseThrow();

        assertThat(event.eventId()).isEqualTo("7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e21");
        assertThat(event.eventType()).isEqualTo("PURCHASE_CLICK");
        assertThat(event.schemaVersion()).isEqualTo(1);
        assertThat(event.source()).isEqualTo("analytics-service");
        assertThat(event.aggregateId()).isEqualTo("0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c");
        assertThat(event.occurredAt()).isEqualTo(Instant.parse("2026-12-09T03:12:45.120Z"));
        assertThat(event.payload())
                .containsExactly(
                        java.util.Map.entry("visitorId", "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c"),
                        java.util.Map.entry("sessionId", "c3a1e2d4-5b6f-4a7c-8d9e-0f1a2b3c4d5e"),
                        java.util.Map.entry("memberId", MEMBER_ID),
                        java.util.Map.entry("screen", "PRODUCT_DETAIL"),
                        java.util.Map.entry("receivedAt", RECEIVED_AT),
                        java.util.Map.entry("productId", 501L),
                        java.util.Map.entry("action", "BUY_NOW"),
                        java.util.Map.entry("quantity", 1));
    }

    @Test
    @DisplayName("방문과 상품 상세 조회의 선택 항목은 없으면 null로 남기고 비회원 memberId도 null이다")
    void optionalFieldsBecomeNull() {
        ObjectNode pageView = purchaseClick().put("eventType", "PAGE_VIEW").put("screen", "HOME");
        var page = BehaviorEventParser.parse(pageView, null, RECEIVED_AT).orElseThrow();
        assertThat(page.payload())
                .containsEntry("referrerScreen", null)
                .containsEntry("memberId", null);
        assertThat(page.payload()).doesNotContainKeys("productId", "action", "quantity");

        ObjectNode detailView = purchaseClick().put("eventType", "PRODUCT_DETAIL_VIEW");
        var detail = BehaviorEventParser.parse(detailView, null, RECEIVED_AT).orElseThrow();
        assertThat(detail.payload()).containsEntry("productId", 501L).containsEntry("entry", null);
        assertThat(detail.payload()).doesNotContainKeys("action", "quantity");
    }

    @Test
    @DisplayName("대문자 UUID는 소문자로 맞춰 같은 기록이 따로 저장되지 않게 한다")
    void normalizesUuidCase() {
        ObjectNode item = purchaseClick().put("eventId", "7B0E2C1A-4F1D-4C2E-9A51-3D7F6C0B8E21");
        assertThat(BehaviorEventParser.parse(item, null, RECEIVED_AT).orElseThrow().eventId())
                .isEqualTo("7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e21");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "eventId",
                "eventType",
                "occurredAt",
                "visitorId",
                "sessionId",
                "screen",
                "productId",
                "action",
                "quantity"
            })
    @DisplayName("필수 항목이 없으면 버린다")
    void rejectsMissingRequiredField(String field) {
        assertThat(accepted(item -> item.remove(field))).isFalse();
    }

    @Test
    @DisplayName("ID 형식, 모르는 값, 범위 밖 숫자는 버린다")
    void rejectsInvalidValues() {
        assertThat(accepted(item -> item.put("eventId", "not-a-uuid"))).isFalse();
        assertThat(accepted(item -> item.put("visitorId", "visitor-1"))).isFalse();
        assertThat(accepted(item -> item.put("sessionId", 12345))).isFalse();
        assertThat(accepted(item -> item.put("eventType", "ORDER_COMPLETED"))).isFalse();
        assertThat(accepted(item -> item.put("screen", "SELLER"))).isFalse();
        assertThat(accepted(item -> item.put("productId", 0))).isFalse();
        assertThat(accepted(item -> item.put("productId", "501"))).isFalse();
        assertThat(accepted(item -> item.put("productId", 1.5))).isFalse();
        assertThat(accepted(item -> item.put("quantity", 0))).isFalse();
        assertThat(accepted(item -> item.put("quantity", 100))).isFalse();
        assertThat(accepted(item -> item.put("quantity", 99))).isTrue();
        assertThat(accepted(item -> item.put("action", "WISH"))).isFalse();
        assertThat(
                        accepted(
                                item ->
                                        item.put("eventType", "PRODUCT_DETAIL_VIEW")
                                                .put("entry", "BANNER")))
                .isFalse();
        assertThat(
                        accepted(
                                item ->
                                        item.put("eventType", "PAGE_VIEW")
                                                .put("referrerScreen", "ADMIN")))
                .isFalse();
        assertThat(
                        accepted(
                                item ->
                                        item.put("eventType", "PAGE_VIEW")
                                                .put("referrerScreen", "ORDER_RESULT")))
                .isFalse();
        assertThat(accepted(item -> item.put("screen", "ORDER_RESULT"))).isFalse();
        assertThat(
                        accepted(
                                item ->
                                        item.put("eventType", "PAGE_VIEW")
                                                .put("referrerScreen", "CART")))
                .isTrue();
        assertThat(BehaviorEventParser.parse(MAPPER.createArrayNode(), null, RECEIVED_AT))
                .isEmpty();
    }

    private static ObjectNode bannerClick() {
        return MAPPER.createObjectNode()
                .put("eventId", "8c1f3d2b-5a2e-4d3f-8b62-4e8a7d1c9f32")
                .put("eventType", "BANNER_CLICK")
                .put("occurredAt", "2026-12-09T03:12:30.500Z")
                .put("visitorId", "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c")
                .put("sessionId", "c3a1e2d4-5b6f-4a7c-8d9e-0f1a2b3c4d5e")
                .put("screen", "HOME")
                .put("bannerId", "promo-today")
                .put("slot", "HOME_HERO")
                .put("position", 1);
    }

    private static boolean bannerAccepted(Consumer<ObjectNode> change) {
        ObjectNode item = bannerClick();
        change.accept(item);
        return BehaviorEventParser.parse(item, null, RECEIVED_AT).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"BANNER_IMPRESSION", "BANNER_CLICK"})
    @DisplayName("배너 노출과 클릭은 bannerId, slot, position만 이벤트별 항목으로 담는다")
    void buildsBannerEnvelope(String eventType) {
        ObjectNode item =
                bannerClick()
                        .put("eventType", eventType)
                        .put("productId", 501)
                        .put("linkUrl", "/today");

        var event = BehaviorEventParser.parse(item, MEMBER_ID, RECEIVED_AT).orElseThrow();

        assertThat(event.eventType()).isEqualTo(eventType);
        assertThat(event.payload())
                .containsExactly(
                        java.util.Map.entry("visitorId", "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c"),
                        java.util.Map.entry("sessionId", "c3a1e2d4-5b6f-4a7c-8d9e-0f1a2b3c4d5e"),
                        java.util.Map.entry("memberId", MEMBER_ID),
                        java.util.Map.entry("screen", "HOME"),
                        java.util.Map.entry("receivedAt", RECEIVED_AT),
                        java.util.Map.entry("bannerId", "promo-today"),
                        java.util.Map.entry("slot", "HOME_HERO"),
                        java.util.Map.entry("position", 1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"bannerId", "slot", "position"})
    @DisplayName("배너 기록에 필수 항목이 없으면 버린다")
    void rejectsBannerWithoutRequiredField(String field) {
        assertThat(bannerAccepted(item -> item.remove(field))).isFalse();
        assertThat(bannerAccepted(item -> item.putNull(field))).isFalse();
    }

    @Test
    @DisplayName("배너 기록은 홈 화면, 정해진 bannerId 형식과 자리, 1~99 순서만 받는다")
    void rejectsInvalidBannerValues() {
        assertThat(bannerAccepted(item -> item.put("screen", "PRODUCT_DETAIL"))).isFalse();
        assertThat(bannerAccepted(item -> item.put("bannerId", "Promo-Today"))).isFalse();
        assertThat(bannerAccepted(item -> item.put("bannerId", "-promo"))).isFalse();
        assertThat(bannerAccepted(item -> item.put("bannerId", "promo today"))).isFalse();
        assertThat(bannerAccepted(item -> item.put("bannerId", ""))).isFalse();
        assertThat(bannerAccepted(item -> item.put("bannerId", "a".repeat(65)))).isFalse();
        assertThat(bannerAccepted(item -> item.put("bannerId", 7))).isFalse();
        assertThat(bannerAccepted(item -> item.put("bannerId", "a".repeat(64)))).isTrue();
        assertThat(bannerAccepted(item -> item.put("bannerId", "7"))).isTrue();
        assertThat(bannerAccepted(item -> item.put("slot", "HOME_LIVE"))).isFalse();
        assertThat(bannerAccepted(item -> item.put("slot", "home_hero"))).isFalse();
        for (String slot :
                new String[] {
                    "HOME_HERO", "HOME_BRAND_TOP", "HOME_BRAND_BOTTOM", "HOME_EXHIBITION"
                }) {
            assertThat(bannerAccepted(item -> item.put("slot", slot))).isTrue();
        }
        assertThat(bannerAccepted(item -> item.put("position", 0))).isFalse();
        assertThat(bannerAccepted(item -> item.put("position", 100))).isFalse();
        assertThat(bannerAccepted(item -> item.put("position", "1"))).isFalse();
        assertThat(bannerAccepted(item -> item.put("position", 1.5))).isFalse();
        assertThat(bannerAccepted(item -> item.put("position", 99))).isTrue();
        assertThat(bannerAccepted(item -> item.put("eventId", "not-a-uuid"))).isFalse();
        assertThat(bannerAccepted(item -> item.put("occurredAt", "2026-12-09T03:17:47.005Z")))
                .isFalse();
    }

    private static ObjectNode copyClick() {
        return MAPPER.createObjectNode()
                .put("eventId", "5e3b6f4d-7c4a-4f5b-8d84-6a0c9f3e1b54")
                .put("eventType", "COPY_CLICK")
                .put("occurredAt", "2026-12-09T03:12:40.200Z")
                .put("visitorId", "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c")
                .put("sessionId", "c3a1e2d4-5b6f-4a7c-8d9e-0f1a2b3c4d5e")
                .put("screen", "HOME")
                .put("experimentKey", "benefit-label-v1")
                .put("group", "B")
                .put("copyId", "free-shipping")
                .put("productId", 501);
    }

    private static boolean copyAccepted(Consumer<ObjectNode> change) {
        ObjectNode item = copyClick();
        change.accept(item);
        return BehaviorEventParser.parse(item, null, RECEIVED_AT).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"COPY_IMPRESSION", "COPY_CLICK"})
    @DisplayName("문구 노출과 클릭은 experimentKey, group, copyId, productId만 이벤트별 항목으로 담는다")
    void buildsCopyEnvelope(String eventType) {
        ObjectNode item =
                copyClick()
                        .put("eventType", eventType)
                        .put("copyText", "배송비 0원")
                        .put("bannerId", "promo-today");

        var event = BehaviorEventParser.parse(item, MEMBER_ID, RECEIVED_AT).orElseThrow();

        assertThat(event.eventType()).isEqualTo(eventType);
        assertThat(event.payload())
                .containsExactly(
                        java.util.Map.entry("visitorId", "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c"),
                        java.util.Map.entry("sessionId", "c3a1e2d4-5b6f-4a7c-8d9e-0f1a2b3c4d5e"),
                        java.util.Map.entry("memberId", MEMBER_ID),
                        java.util.Map.entry("screen", "HOME"),
                        java.util.Map.entry("receivedAt", RECEIVED_AT),
                        java.util.Map.entry("experimentKey", "benefit-label-v1"),
                        java.util.Map.entry("group", "B"),
                        java.util.Map.entry("copyId", "free-shipping"),
                        java.util.Map.entry("productId", 501L));
    }

    @ParameterizedTest
    @ValueSource(strings = {"experimentKey", "group", "copyId", "productId"})
    @DisplayName("문구 기록에 필수 항목이 없으면 버린다")
    void rejectsCopyWithoutRequiredField(String field) {
        assertThat(copyAccepted(item -> item.remove(field))).isFalse();
        assertThat(copyAccepted(item -> item.putNull(field))).isFalse();
    }

    @Test
    @DisplayName("문구 기록은 정해진 실험 키와 문구 ID 형식, A나 B 그룹, 양의 정수 상품 ID만 받고 화면은 가리지 않는다")
    void rejectsInvalidCopyValues() {
        assertThat(copyAccepted(item -> item.put("experimentKey", "Benefit-Label-V1"))).isFalse();
        assertThat(copyAccepted(item -> item.put("experimentKey", "-benefit"))).isFalse();
        assertThat(copyAccepted(item -> item.put("experimentKey", ""))).isFalse();
        assertThat(copyAccepted(item -> item.put("experimentKey", "a".repeat(65)))).isFalse();
        assertThat(copyAccepted(item -> item.put("experimentKey", "a".repeat(64)))).isTrue();
        assertThat(copyAccepted(item -> item.put("copyId", "free_shipping"))).isFalse();
        assertThat(copyAccepted(item -> item.put("copyId", "free shipping"))).isFalse();
        assertThat(copyAccepted(item -> item.put("copyId", 1))).isFalse();
        assertThat(copyAccepted(item -> item.put("copyId", "a".repeat(65)))).isFalse();
        assertThat(copyAccepted(item -> item.put("group", "C"))).isFalse();
        assertThat(copyAccepted(item -> item.put("group", "a"))).isFalse();
        assertThat(copyAccepted(item -> item.put("group", "A"))).isTrue();
        assertThat(copyAccepted(item -> item.put("productId", 0))).isFalse();
        assertThat(copyAccepted(item -> item.put("productId", "501"))).isFalse();
        assertThat(copyAccepted(item -> item.put("productId", 1.5))).isFalse();
        assertThat(copyAccepted(item -> item.put("screen", "UNKNOWN"))).isFalse();
        assertThat(copyAccepted(item -> item.put("screen", "ORDER_RESULT"))).isFalse();
        for (String screen :
                new String[] {
                    "HOME", "PRODUCT_DETAIL", "CART", "CHECKOUT", "COUPONS", "LIVE", "OTHER"
                }) {
            assertThat(copyAccepted(item -> item.put("screen", screen))).isTrue();
        }
    }

    @Test
    @DisplayName("받은 시각보다 5분 넘게 미래이거나 24시간 넘게 과거인 기록은 버리고 경계값은 받는다")
    void rejectsOccurredAtOutsideWindow() {
        assertThat(accepted(item -> item.put("occurredAt", "2026-12-09T03:17:47.004Z"))).isTrue();
        assertThat(accepted(item -> item.put("occurredAt", "2026-12-09T03:17:47.005Z"))).isFalse();
        assertThat(accepted(item -> item.put("occurredAt", "2026-12-08T03:12:47.004Z"))).isTrue();
        assertThat(accepted(item -> item.put("occurredAt", "2026-12-08T03:12:47.003Z"))).isFalse();
        assertThat(accepted(item -> item.put("occurredAt", "어제"))).isFalse();
    }
}
