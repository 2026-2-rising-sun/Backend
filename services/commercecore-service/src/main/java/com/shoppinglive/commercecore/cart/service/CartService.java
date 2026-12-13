package com.shoppinglive.commercecore.cart.service;

import com.shoppinglive.commercecore.cart.dto.CartItemView;
import com.shoppinglive.commercecore.cart.entity.CartItem;
import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.exception.DuplicateCartItemException;
import com.shoppinglive.commercecore.cart.repository.CartItemRepository;
import com.shoppinglive.commercecore.sku.exception.SkuNotFoundException;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CartService {
    private final CartItemRepository items;
    private final SkuRepository skus;

    @Transactional
    public CartItemView addItem(String memberId, long skuId, int quantity) {
        CartItem item = new CartItem(memberId, skuId, quantity);
        if (!skus.existsById(skuId)) {
            throw new SkuNotFoundException(skuId);
        }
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
    public List<CartItemView> listItems(String memberId) {
        return items.findByMemberIdOrderByIdDesc(UUID.fromString(memberId).toString()).stream()
                .map(CartItemView::from)
                .toList();
    }

    @Transactional
    public CartItemView changeQuantity(String memberId, long itemId, int quantity) {
        CartItem item = lockOwnedItem(memberId, itemId);
        item.changeQuantity(quantity);
        return CartItemView.from(item);
    }

    @Transactional
    public void removeItem(String memberId, long itemId) {
        items.delete(lockOwnedItem(memberId, itemId));
    }

    private CartItem lockOwnedItem(String memberId, long itemId) {
        return items.findLockedByMemberIdAndId(UUID.fromString(memberId).toString(), itemId)
                .orElseThrow(CartItemNotFoundException::new);
    }
}
