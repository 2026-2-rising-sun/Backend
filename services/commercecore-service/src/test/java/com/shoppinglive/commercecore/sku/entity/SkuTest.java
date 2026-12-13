package com.shoppinglive.commercecore.sku.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.shoppinglive.commercecore.sku.exception.InvalidSkuInitializationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class SkuTest {
    @Test
    @DisplayName("Catalog에서 받은 소속과 가격으로 가용 10개·예약 0개인 SKU를 생성한다")
    void initializesTradeValues() {
        final Sku sku = Sku.create(501, 71, "seller-3", 12000, 10);

        assertThat(sku.getSkuId()).isEqualTo(501);
        assertThat(sku.getProductId()).isEqualTo(71);
        assertThat(sku.getSellerId()).isEqualTo("seller-3");
        assertThat(sku.getPrice()).isEqualTo(12000);
        assertThat(sku.getAvailable()).isEqualTo(10);
        assertThat(sku.getReserved()).isZero();
        assertThat(sku.isSaleEnded()).isFalse();
        assertThat(sku.getCreatedAt()).isNotNull().isEqualTo(sku.getUpdatedAt());
    }

    @Test
    @DisplayName("최소 가격 1원과 가용 재고 0개로도 등록할 수 있다")
    void acceptsZeroStockAndMinimumPrice() {
        assertThat(Sku.create(1, 1, "a".repeat(36), 1, 0).getAvailable()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"0,1,1,0", "1,-1,1,0", "1,1,0,0", "1,1,1,-1"})
    @DisplayName("유효하지 않은 식별자·가격·수량으로 생성할 수 없다")
    void rejectsInvalidTradeValues(
            final long skuId, final long productId, final long price, final int available) {
        assertThatExceptionOfType(InvalidSkuInitializationException.class)
                .isThrownBy(() -> Sku.create(skuId, productId, "seller", price, available));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "1234567890123456789012345678901234567"})
    @DisplayName("판매자 ID가 누락되거나 길이 제한을 넘으면 거절한다")
    void rejectsInvalidSeller(final String sellerId) {
        assertThatExceptionOfType(InvalidSkuInitializationException.class)
                .isThrownBy(() -> Sku.create(1, 1, sellerId, 100, 0));
    }
}
