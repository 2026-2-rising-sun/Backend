package com.shoppinglive.commercecore.cart.service;

import com.shoppinglive.commercecore.cart.dto.SelectedCartItem;
import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.repository.CartItemRepository;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class CartOrderService {
    private final CartItemRepository items;

    public List<SelectedCartItem> selectItems(String memberId, List<Long> itemIds) {
        if (itemIds == null
                || itemIds.isEmpty()
                || itemIds.size() > 100
                || itemIds.stream().anyMatch(id -> id == null || id <= 0)
                || new HashSet<>(itemIds).size() != itemIds.size()) {
            throw new IllegalArgumentException("장바구니 항목 ID는 중복 없이 1~100개를 선택해야 합니다.");
        }
        var selected = items.selectOwnedForUpdate(UUID.fromString(memberId).toString(), itemIds);
        if (selected.size() != itemIds.size()) {
            throw new CartItemNotFoundException();
        }
        return List.copyOf(selected);
    }

    public int removePurchasedSkus(String memberId, List<Long> skuIds) {
        if (skuIds == null
                || skuIds.isEmpty()
                || skuIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new IllegalArgumentException("구매한 SKU ID 목록이 필요합니다.");
        }
        return items.removePurchasedSkus(UUID.fromString(memberId).toString(), skuIds);
    }
}
