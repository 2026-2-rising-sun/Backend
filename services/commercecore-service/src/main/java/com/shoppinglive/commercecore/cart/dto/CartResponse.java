package com.shoppinglive.commercecore.cart.dto;

import com.shoppinglive.commercecore.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.sku.dto.SkuInfo;
import java.util.List;
import java.util.UUID;

public record CartResponse(List<Item> items) {
    /** product는 Catalog에 없는 SKU일 때만 null이다. */
    public record Item(
            long skuId,
            long productId,
            UUID sellerId,
            int quantity,
            long unitPrice,
            Long originalPrice,
            String brandName,
            int available,
            Status status,
            Product product) {
        public static Item of(CartItemView cartItem, SkuInfo sku, ProductDisplay product) {
            return new Item(
                    cartItem.skuId(),
                    sku.productId(),
                    sku.sellerId(),
                    cartItem.quantity(),
                    sku.price(),
                    product == null ? null : product.originalPrice(),
                    product == null ? null : product.brandName(),
                    sku.available(),
                    Status.of(cartItem, sku, product),
                    product == null ? null : Product.from(product));
        }
    }

    /** 화면 안내용이다. 주문할 수 있는지는 주문서를 만들 때와 결제할 때 다시 확인한다. */
    public enum Status {
        ORDERABLE,
        /** 재고가 담은 수량보다 적다. */
        OUT_OF_STOCK,
        NOT_ORDERABLE;

        private static Status of(CartItemView cartItem, SkuInfo sku, ProductDisplay product) {
            if (product == null || !product.orderable() || sku.saleEnded()) {
                return NOT_ORDERABLE;
            }
            return sku.available() < cartItem.quantity() ? OUT_OF_STOCK : ORDERABLE;
        }
    }

    /** version은 주문서를 만들 때 productVersion으로 보낸다. */
    public record Product(
            int version, String name, String imageUrl, List<ProductDisplay.Option> options) {
        private static Product from(ProductDisplay product) {
            return new Product(
                    product.version(), product.name(), product.imageUrl(), product.options());
        }
    }
}
