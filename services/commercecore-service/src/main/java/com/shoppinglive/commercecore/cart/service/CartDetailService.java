package com.shoppinglive.commercecore.cart.service;

import com.shoppinglive.commercecore.cart.dto.CartItemView;
import com.shoppinglive.commercecore.cart.dto.CartResponse;
import com.shoppinglive.commercecore.client.catalog.CatalogClient;
import com.shoppinglive.commercecore.client.catalog.CatalogRequestFailedException;
import com.shoppinglive.commercecore.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.sku.dto.SkuInfo;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Catalog를 기다리는 동안 DB 연결을 잡지 않도록 트랜잭션 안의 호출을 막는다. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class CartDetailService {
    private final CartService cartService;
    private final SkuService skuService;
    private final CatalogClient catalogClient;

    /**
     * 장바구니에 현재 가격·재고와 상품 정보를 합친다.
     *
     * @throws CatalogRequestFailedException 상품 정보를 조회하지 못했을 때. 상품명 없이 보여주지 않는다.
     */
    public CartResponse getCart(UUID memberId) {
        List<CartItemView> cartItems = cartService.listItems(memberId);
        List<Long> skuIds = cartItems.stream().map(CartItemView::skuId).toList();
        Map<Long, SkuInfo> skusById = skuService.getSkuInfos(skuIds);
        Map<Long, ProductDisplay> productsBySkuId = catalogClient.findCurrentProducts(skuIds);
        return new CartResponse(
                cartItems.stream()
                        .map(
                                cartItem ->
                                        CartResponse.Item.of(
                                                cartItem,
                                                skusById.get(cartItem.skuId()),
                                                productsBySkuId.get(cartItem.skuId())))
                        .toList());
    }
}
