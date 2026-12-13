package com.shoppinglive.commercecore.cart.service;

import com.shoppinglive.commercecore.cart.dto.CartItemView;
import com.shoppinglive.commercecore.cart.entity.CartItem;
import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.exception.DuplicateCartItemException;
import com.shoppinglive.commercecore.cart.repository.CartItemRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

@Service
@RequiredArgsConstructor
public class CartService {
    private final CartItemRepository items;
    private final SkuService skus;

    @Transactional
    public CartItemView addItem(UUID memberId, long skuId, int quantity) {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");
        CartItem item = new CartItem(memberId, skuId, quantity);
        skus.requireExistingSku(skuId);
        try {
            return CartItemView.from(items.saveAndFlush(item));
        } catch (DataIntegrityViolationException exception) {
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException violation
                        && "uk_cart_member_sku".equals(violation.getConstraintName())) {
                    throw new DuplicateCartItemException(exception);
                }
            }
            throw exception;
        }
    }

    @Transactional(readOnly = true)
    public List<CartItemView> listItems(UUID memberId) {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");
        return items.findByMemberIdOrderByIdDesc(memberId).stream()
                .map(CartItemView::from)
                .toList();
    }

    @Transactional
    public CartItemView changeQuantity(UUID memberId, long itemId, int quantity) {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");
        CartItem item = lockOwnedItem(memberId, itemId);
        item.changeQuantity(quantity);
        return CartItemView.from(item);
    }

    @Transactional
    public void removeItem(UUID memberId, long itemId) {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");
        items.delete(lockOwnedItem(memberId, itemId));
    }

    private CartItem lockOwnedItem(UUID memberId, long itemId) {
        return items.findLockedByMemberIdAndId(memberId, itemId)
                .orElseThrow(CartItemNotFoundException::new);
    }
}
