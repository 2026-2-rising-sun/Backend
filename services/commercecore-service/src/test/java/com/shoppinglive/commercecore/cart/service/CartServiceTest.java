package com.shoppinglive.commercecore.cart.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.shoppinglive.commercecore.cart.repository.CartItemRepository;
import com.shoppinglive.commercecore.sku.exception.SkuNotFoundException;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CartServiceTest {
    @Test
    @DisplayName("SKU 존재 확인이 실패하면 재고를 변경하거나 장바구니를 저장하지 않는다")
    void rejectsMissingSkuBeforeSaving() {
        SkuService skuService = mock(SkuService.class);
        CartItemRepository cartItemRepository = mock(CartItemRepository.class);
        doThrow(new SkuNotFoundException(11)).when(skuService).requireExistingSku(11);
        CartService cartService = new CartService(cartItemRepository, skuService);

        assertThatThrownBy(() -> cartService.addItem(UUID.randomUUID(), 11, 1))
                .isInstanceOf(SkuNotFoundException.class);
        verify(skuService).requireExistingSku(11);
        verifyNoMoreInteractions(skuService);
        verifyNoInteractions(cartItemRepository);
    }
}
