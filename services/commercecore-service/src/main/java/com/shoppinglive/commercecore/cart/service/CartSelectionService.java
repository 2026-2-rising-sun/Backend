package com.shoppinglive.commercecore.cart.service;

import com.shoppinglive.commercecore.cart.dto.CartSelection;
import com.shoppinglive.commercecore.cart.dto.SelectedCartItem;
import com.shoppinglive.commercecore.cart.entity.CartItem;
import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.repository.CartItemRepository;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CartSelectionService implements CartSelectionPort {
    private static final int MAX_SELECTIONS = 100;
    private final CartItemRepository items;
    @PersistenceContext private EntityManager entityManager;

    public CartSelectionService(CartItemRepository items) {
        this.items = items;
    }

    @Override
    @Transactional(readOnly = true)
    public List<SelectedCartItem> readOwned(String memberId, List<CartSelection> selections) {
        String normalizedMemberId = normalizeMemberId(memberId);
        var sortedSelections = validateAndSortSelections(selections);
        var cartItemIds = sortedSelections.stream().map(CartSelection::itemId).toList();
        var cartItemsById = new HashMap<Long, CartItem>();
        for (CartItem item : items.findByMemberIdAndIdIn(normalizedMemberId, cartItemIds))
            cartItemsById.put(item.getId(), item);
        var selectedItems = new ArrayList<SelectedCartItem>(sortedSelections.size());
        for (var selection : sortedSelections) {
            CartItem item = cartItemsById.get(selection.itemId());
            if (item == null) throw new CartItemNotFoundException();
            item.requireSelectable(selection.version());
            selectedItems.add(snapshot(item));
        }
        return List.copyOf(selectedItems);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<SelectedCartItem> lockOwned(String memberId, List<CartSelection> selections) {
        String normalizedMemberId = normalizeMemberId(memberId);
        var sortedSelections = validateAndSortSelections(selections);
        var selectedItems = new ArrayList<SelectedCartItem>(sortedSelections.size());
        for (var selection : sortedSelections) {
            CartItem item =
                    items.lockOwned(selection.itemId(), normalizedMemberId)
                            .orElseThrow(CartItemNotFoundException::new);
            // 먼저 읽은 관리 객체가 있어도 잠근 DB 행의 최신 수량·버전으로 판정한다.
            entityManager.refresh(item, LockModeType.PESSIMISTIC_WRITE);
            item.requireSelectable(selection.version());
            selectedItems.add(snapshot(item));
        }
        return List.copyOf(selectedItems);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockCartItemsBySkuIds(String memberId, List<Long> skuIds) {
        items.lockCartItemsBySkuIds(normalizeMemberId(memberId), sortedDistinctSkuIds(skuIds));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int deleteCartItemsBySkuIds(String memberId, List<Long> skuIds) {
        return items.deleteCartItemsBySkuIds(
                normalizeMemberId(memberId), sortedDistinctSkuIds(skuIds));
    }

    private List<Long> sortedDistinctSkuIds(List<Long> skuIds) {
        if (skuIds == null
                || skuIds.isEmpty()
                || skuIds.size() > MAX_SELECTIONS
                || skuIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw invalidSelection();
        }
        return skuIds.stream().distinct().sorted().toList();
    }

    private SelectedCartItem snapshot(CartItem item) {
        return new SelectedCartItem(
                item.getId(),
                item.getSkuId(),
                item.getProductId(),
                item.getQuantity(),
                item.getVersion());
    }

    private List<CartSelection> validateAndSortSelections(List<CartSelection> selections) {
        if (selections == null || selections.isEmpty() || selections.size() > MAX_SELECTIONS) {
            throw invalidSelection();
        }
        var seenCartItemIds = new HashSet<Long>();
        for (CartSelection selection : selections) {
            if (selection == null
                    || selection.itemId() == null
                    || selection.itemId() <= 0
                    || selection.version() == null
                    || selection.version() < 0
                    || !seenCartItemIds.add(selection.itemId())) {
                throw invalidSelection();
            }
        }
        return selections.stream().sorted(Comparator.comparing(CartSelection::itemId)).toList();
    }

    private String normalizeMemberId(String memberId) {
        try {
            return UUID.fromString(memberId).toString();
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "회원 식별자가 올바르지 않습니다.");
        }
    }

    private BusinessException invalidSelection() {
        return new BusinessException(ErrorCode.INVALID_REQUEST, "장바구니 선택 항목과 버전을 확인해 주세요.");
    }
}
