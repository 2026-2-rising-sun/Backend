package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.shoppinglive.commercecore.coupon.dto.CouponSettings;
import com.shoppinglive.commercecore.coupon.event.CouponDisplayEventPublisher;
import com.shoppinglive.commercecore.product.dto.ProductOwner;
import com.shoppinglive.commercecore.product.service.ProductLookup;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;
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
            new CouponSettings("쿠폰", 1L, 1, startsAt, endsAt, endsAt, List.of(2L, 1L));

    @Test
    @DisplayName("첫 상품이 다른 판매자 소유면 뒤 상품이 없어도 권한 오류를 반환하고 쿠폰을 저장하지 않는다")
    void rejectsAnotherSellersProductBeforeStartingTransaction() {
        when(products.findOwners(settings.productIds()))
                .thenReturn(List.of(new ProductOwner(2L, "other")));

        assertThatThrownBy(() -> service.create("seller", settings))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        verifyNoInteractions(entities, transactions);
    }

    @Test
    @DisplayName("첫 상품이 없으면 뒤 상품이 다른 판매자 소유여도 조회 오류를 반환하고 쿠폰을 저장하지 않는다")
    void rejectsMissingProductBeforeStartingTransaction() {
        when(products.findOwners(settings.productIds()))
                .thenReturn(List.of(new ProductOwner(1L, "other")));

        assertThatThrownBy(() -> service.create("seller", settings))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        verifyNoInteractions(entities, transactions);
    }

    @Test
    @DisplayName("대상 상품이 65,536개이면 나누어 조회하고 마지막 상품의 누락을 쿠폰 저장 전에 검출한다")
    void checksLargeTargetListInBatchesBeforeStartingTransaction() {
        long lastProductId = 65_536L;
        var productIds = LongStream.rangeClosed(1, lastProductId).boxed().toList();
        var largeCoupon = new CouponSettings("쿠폰", 1L, 1, startsAt, endsAt, endsAt, productIds);
        var checkedIds = new ArrayList<Long>();
        when(products.findOwners(anyList()))
                .thenAnswer(
                        invocation -> {
                            List<Long> batch = invocation.getArgument(0);
                            assertThat(batch.size()).isLessThan(productIds.size());
                            checkedIds.addAll(batch);
                            return batch.stream()
                                    .filter(id -> id != lastProductId)
                                    .map(id -> new ProductOwner(id, "seller"))
                                    .toList();
                        });

        assertThatThrownBy(() -> service.create("seller", largeCoupon))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        assertThat(checkedIds).isEqualTo(productIds);
        verifyNoInteractions(entities, transactions);
    }
}
