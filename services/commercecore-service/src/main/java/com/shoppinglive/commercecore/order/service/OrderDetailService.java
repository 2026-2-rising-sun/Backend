package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.client.catalog.CatalogClient;
import com.shoppinglive.commercecore.order.client.catalog.CatalogRequestFailedException;
import com.shoppinglive.commercecore.order.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.order.client.catalog.ProductVersion;
import com.shoppinglive.commercecore.order.dto.OrderDetail;
import com.shoppinglive.commercecore.order.dto.OrderView;
import com.shoppinglive.commercecore.refund.dto.RefundQuantities;
import com.shoppinglive.commercecore.refund.service.RefundQueryService;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 주문에 Catalog의 상품 정보와 환불 수량을 합친다. Catalog를 조회하지 못해도 주문은 반환한다.
 *
 * <p>Catalog를 기다리는 동안 DB 연결을 잡지 않도록 트랜잭션 안의 호출을 막는다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(propagation = Propagation.NEVER)
public class OrderDetailService {
    private final OrderQueryService orderQueryService;
    private final RefundQueryService refundQueryService;
    private final SkuService skuService;
    private final CatalogClient catalogClient;

    public OrderDetail getOrderDetail(UUID memberId, String orderNumber) {
        return addDetails(orderQueryService.getOrder(memberId, orderNumber));
    }

    public Page<OrderDetail> listOrderDetails(UUID memberId, int page, int size) {
        Page<OrderView> orders = orderQueryService.listOrders(memberId, page, size);
        return new PageImpl<>(
                addDetails(orders.getContent()), orders.getPageable(), orders.getTotalElements());
    }

    public OrderDetail addDetails(OrderView order) {
        return addDetails(List.of(order)).getFirst();
    }

    private List<OrderDetail> addDetails(List<OrderView> orders) {
        List<OrderView.Item> orderItems =
                orders.stream().flatMap(order -> order.items().stream()).toList();
        Map<Long, Long> productIdsBySkuId =
                skuService.getProductIds(
                        orderItems.stream().map(OrderView.Item::skuId).distinct().toList());
        Map<ProductVersion, ProductDisplay> products = findProducts(orderItems, productIdsBySkuId);
        Map<Long, RefundQuantities> refundQuantitiesByItemId =
                refundQueryService.findQuantities(orders);
        return orders.stream()
                .map(
                        order ->
                                new OrderDetail(
                                        order,
                                        order.items().stream()
                                                .map(
                                                        item ->
                                                                new OrderDetail.Item(
                                                                        item,
                                                                        productIdsBySkuId.get(
                                                                                item.skuId()),
                                                                        products.get(
                                                                                productVersion(
                                                                                        item,
                                                                                        productIdsBySkuId)),
                                                                        refundQuantitiesByItemId
                                                                                .get(item.id())))
                                                .toList()))
                .toList();
    }

    private Map<ProductVersion, ProductDisplay> findProducts(
            List<OrderView.Item> orderItems, Map<Long, Long> productIdsBySkuId) {
        List<ProductVersion> productVersions =
                orderItems.stream()
                        .map(item -> productVersion(item, productIdsBySkuId))
                        .distinct()
                        .toList();
        try {
            return catalogClient.findProducts(productVersions);
        } catch (CatalogRequestFailedException failure) {
            log.warn("상품 정보 없이 주문을 반환함. 상품 버전 {}개", productVersions.size(), failure);
            return Map.of();
        }
    }

    private static ProductVersion productVersion(
            OrderView.Item item, Map<Long, Long> productIdsBySkuId) {
        return new ProductVersion(
                item.skuId(), productIdsBySkuId.get(item.skuId()), item.productVersion());
    }
}
