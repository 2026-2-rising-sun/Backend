package com.shoppinglive.commercecore.order.dto;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CreateOrderCommandTest {
    @Test
    @DisplayName("요청 키가 없거나 비었거나 128자를 넘으면 주문 요청을 만들 수 없다")
    void rejectsInvalidRequestKey() {
        for (String requestKey : new String[] {null, " ", "k".repeat(129)}) {
            assertThatThrownBy(() -> commandWithKey(requestKey))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("주문 키가 올바르지 않습니다.");
        }
        assertThatCode(() -> commandWithKey("k".repeat(128))).doesNotThrowAnyException();
    }

    private CreateOrderCommand commandWithKey(String requestKey) {
        return new CreateOrderCommand(UUID.randomUUID(), requestKey, false, List.of(), 0);
    }
}
