package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.shoppinglive.commercecore.coupon.dto.CouponSettings;
import com.shoppinglive.commercecore.coupon.event.CouponDisplayEventPublisher;
import com.shoppinglive.commercecore.product.dto.ProductSnapshot;
import com.shoppinglive.commercecore.product.service.ProductLookup;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

class CouponCreationServiceTest {
    private final EntityManager entities = mock(EntityManager.class);
    private final ProductLookup products = mock(ProductLookup.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final CouponCreationService service =
            new CouponCreationService(
                    entities, products, transactions, mock(CouponDisplayEventPublisher.class));
    private final Instant startsAt = Instant.parse("2026-10-09T00:00:00Z");
    private final Instant endsAt = startsAt.plusSeconds(60);
    private final CouponSettings settings =
            new CouponSettings("쿠폰", 1L, 1, startsAt, endsAt, endsAt, List.of(1L));

    @Test
    @DisplayName("다른 판매자의 상품이면 권한 오류를 반환하고 쿠폰을 저장하지 않는다")
    void rejectsAnotherSellersProductBeforeStartingTransaction() {
        when(products.findProducts(List.of(1L)))
                .thenReturn(List.of(new ProductSnapshot(1L, "상품", null, "other")));

        assertThatThrownBy(() -> service.create("seller", settings))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        verifyNoInteractions(entities, transactions);
    }

    @Test
    @DisplayName("없는 상품이면 조회 오류를 반환하고 쿠폰을 저장하지 않는다")
    void rejectsMissingProductBeforeStartingTransaction() {
        when(products.findProducts(List.of(1L))).thenReturn(List.of());

        assertThatThrownBy(() -> service.create("seller", settings))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        verifyNoInteractions(entities, transactions);
    }
}
