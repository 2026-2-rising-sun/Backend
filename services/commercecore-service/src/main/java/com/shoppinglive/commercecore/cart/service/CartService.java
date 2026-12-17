package com.shoppinglive.commercecore.cart.service;

import com.shoppinglive.commercecore.cart.dto.CartItemView;
import com.shoppinglive.commercecore.cart.entity.CartItem;
import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.exception.DuplicateCartItemException;
import com.shoppinglive.commercecore.cart.repository.CartItemRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

@Service
@RequiredArgsConstructor
public class CartService {
    private final CartItemRepository cartItemRepository;
    private final SkuService skuService;

    @Transactional
    public CartItemView addItem(UUID memberId, long skuId, int quantity) {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");
        CartItem item = new CartItem(memberId, skuId, quantity);
        skuService.requireExistingSku(skuId);
        if (cartItemRepository.insertIfAbsent(item) == 0) {
            throw new DuplicateCartItemException();
        }
        return CartItemView.from(item);
    }

    @Transactional(readOnly = true)
    public List<CartItemView> listItems(UUID memberId) {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");
        return cartItemRepository.findByMemberIdOrderByCreatedAtDescSkuIdAsc(memberId);
    }

    @Transactional
    public CartItemView changeQuantity(UUID memberId, long skuId, int quantity) {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");

        CartItem.requirePositiveQuantity(quantity);
        if (cartItemRepository.updateQuantity(memberId, skuId, quantity, Instant.now()) == 0) {
            throw new CartItemNotFoundException();
        }
        return new CartItemView(skuId, quantity);
    }

    @Transactional
    public void removeItem(UUID memberId, long skuId) {
        if (removeItems(memberId, List.of(skuId)) == 0) {
            throw new CartItemNotFoundException();
        }
    }

    /** 이미 지운 SKU는 건너뛰고 삭제한 건수를 반환한다. */
    @Transactional
    public int removeItems(UUID memberId, List<Long> skuIds) {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");

        if (skuIds == null
                || skuIds.isEmpty()
                || skuIds.stream().anyMatch(skuId -> skuId == null || skuId <= 0)) {
            throw new IllegalArgumentException("삭제할 SKU ID 목록이 필요합니다.");
        }
        return cartItemRepository.deleteOwnedItems(memberId, skuIds);
    }
}
