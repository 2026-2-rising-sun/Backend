package com.shoppinglive.commercecore.payment.dto;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.common.core.BusinessException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RefundSelectionTest {
    final ObjectMapper mapper = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "null",
                "[]",
                "{\"items\":[]}",
                "{\"items\":null}",
                "{\"items\":[{\"orderId\":1,\"quantity\":0}]}",
                "{\"items\":[{\"orderId\":1.0}]}",
                "{\"items\":[{\"orderId\":1,\"quantity\":2147483648}]}",
                "{\"items\":[{\"orderId\":1,\"unknown\":2}]}",
                "{\"items\":[{\"orderId\":1},{\"orderId\":1}]}",
                "{\"items\":[{\"orderId\":1}],\"cartItemIds\":[1]}",
                "{\"cartItemIds\":[1,1]}",
                "{\"items\":[{\"orderId\":1}],\"expectedAmount\":-1}",
                "{\"items\":[{\"orderId\":1}],\"expectedAmount\":1.5}",
                "{\"expectedAmount\":0}"
            })
    @DisplayName("유효하지 않은 항목·수량·금액 본문을 전체 환불로 해석하지 않는다")
    void rejectsInvalidInput(String json) throws Exception {
        var node = mapper.readTree(json);
        assertThatThrownBy(() -> RefundSelection.parse(node)).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("본문 생략은 전체 환불이며 항목 순서만 다른 입력은 같은 정규 원문이다")
    void normalizesOnlyArrayOrder() throws Exception {
        assertThat(RefundSelection.parse(null).mode()).isEqualTo("ALL");
        var original =
                RefundSelection.parse(
                        mapper.readTree(
                                "{\"items\":[{\"orderId\":2,\"quantity\":1},{\"orderId\":1}],\"expectedAmount\":0}"));
        var reordered =
                RefundSelection.parse(
                        mapper.readTree(
                                "{\"expectedAmount\":0,\"items\":[{\"orderId\":1},{\"orderId\":2,\"quantity\":1}]}"));
        assertThat(original).isEqualTo(reordered);
        assertThat(original.items().getFirst().quantity()).isNull();
    }

    @Test
    @DisplayName("장바구니 항목 ID는 오름차순으로 정렬하고 예상 금액과 선택 방식을 유지한다")
    void normalizesCartItemIdsInNumericOrder() throws Exception {
        var selection =
                RefundSelection.parse(
                        mapper.readTree(
                                """
                {"cartItemIds":[10,2],"expectedAmount":4000}
                """));
        assertThat(selection.mode()).isEqualTo("CART");
        assertThat(selection.items()).isEmpty();
        assertThat(selection.cartItemIds()).containsExactly(2L, 10L);
        assertThat(selection.expectedAmount()).isEqualTo(4000L);
    }
}
