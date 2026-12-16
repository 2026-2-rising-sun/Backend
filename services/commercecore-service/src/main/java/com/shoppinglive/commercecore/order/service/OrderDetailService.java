package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.client.catalog.CatalogClient;
import com.shoppinglive.commercecore.order.client.catalog.CatalogRequestFailedException;
import com.shoppinglive.commercecore.order.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.order.client.catalog.ProductVersion;
import com.shoppinglive.commercecore.order.dto.OrderDetail;
import com.shoppinglive.commercecore.order.dto.OrderView;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 주문과 Catalog의 상품 정보를 합친다. Catalog를 기다리는 동안 DB 연결을 잡지 않도록 트랜잭션 안의 호출을 막는다. */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(propagation = Propagation.NEVER)
public class OrderDetailService {
    private final OrderQueryService orderQueryService;
    private final SkuService skuService;
    private final CatalogClient catalogClient;

    /** Catalog를 조회하지 못해도 주문은 반환한다. */
    public OrderDetail getOrderDetail(UUID memberId, String orderNumber) {
        OrderView order = orderQueryService.getOrder(memberId, orderNumber);
        return new OrderDetail(order, findProducts(order));
    }

    private Map<Long, ProductDisplay> findProducts(OrderView order) {
        List<Long> skuIds = order.items().stream().map(OrderView.Item::skuId).toList();
        Map<Long, Long> productIdsBySkuId = skuService.getProductIds(skuIds);
        List<ProductVersion> productVersions =
                order.items().stream()
                        .map(
                                item ->
                                        new ProductVersion(
                                                item.skuId(),
                                                productIdsBySkuId.get(item.skuId()),
                                                item.productVersion()))
                        .toList();
        try {
            // 한 주문에는 같은 SKU가 한 번만 있다.
            return catalogClient.findProducts(productVersions).values().stream()
                    .collect(Collectors.toMap(ProductDisplay::skuId, Function.identity()));
        } catch (CatalogRequestFailedException failure) {
            log.warn("상품 정보 없이 주문을 반환함. 주문번호={}", order.orderNumber(), failure);
            return Map.of();
        }
    }
}
