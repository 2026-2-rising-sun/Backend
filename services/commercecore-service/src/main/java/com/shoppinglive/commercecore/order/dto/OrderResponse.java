package com.shoppinglive.commercecore.order.dto;

import com.shoppinglive.commercecore.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderItem;
import java.time.Instant;
import java.util.List;

/** paymentUnconfirmed는 결제 결과를 확인하지 못하고 만료됐다는 뜻이다. 결제됐다면 환불되므로 고객에게 안내해야 한다. */
public record OrderResponse(
        String orderNumber,
        Order.Status status,
        long totalAmount,
        long discountAmount,
        long shippingFee,
        long paymentAmount,
        Instant createdAt,
        Instant expiresAt,
        boolean paymentUnconfirmed,
        List<Item> items) {
    /** product는 Catalog에서 불러오지 못하면 null이다. */
    public record Item(
            long orderItemId,
            long skuId,
            long productId,
            int productVersion,
            int quantity,
            long unitPrice,
            long discountAmount,
            String memberCouponId,
            OrderItem.Status status,
            int refundedQuantity,
            int refundableQuantity,
            Product product) {
        private static Item from(OrderDetail.Item detail) {
            OrderView.Item item = detail.orderItem();
            return new Item(
                    item.id(),
                    item.skuId(),
                    detail.productId(),
                    item.productVersion(),
                    item.quantity(),
                    item.unitPrice(),
                    item.discountAmount(),
                    item.memberCouponId(),
                    item.status(),
                    detail.refundQuantities().refunded(),
                    detail.refundQuantities().refundable(),
                    detail.product() == null ? null : Product.from(detail.product()));
        }
    }

    /** 이름과 사진은 주문 당시 버전의 값이고, 옵션은 현재 값이다. */
    public record Product(String name, String imageUrl, List<ProductDisplay.Option> options) {
        private static Product from(ProductDisplay product) {
            return new Product(product.name(), product.imageUrl(), product.options());
        }
    }

    public static OrderResponse from(OrderDetail detail) {
        OrderView order = detail.order();
        return new OrderResponse(
                order.orderNumber(),
                order.status(),
                order.totalAmount(),
                order.discountAmount(),
                order.shippingFee(),
                order.totalAmount() - order.discountAmount() + order.shippingFee(),
                order.createdAt(),
                order.expiresAt(),
                // 거절이 확인된 주문은 processingExpiresAt을 비우므로, 남아 있으면 결과를 모른 채 끝난 것이다.
                order.status() == Order.Status.EXPIRED && order.processingExpiresAt() != null,
                detail.items().stream().map(Item::from).toList());
    }
}
