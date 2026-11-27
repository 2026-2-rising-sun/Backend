package com.shoppinglive.commercecore.product.service;

import com.shoppinglive.commercecore.product.dto.*;
import com.shoppinglive.commercecore.product.entity.Product;
import com.shoppinglive.commercecore.product.repository.ProductRepository;
import com.shoppinglive.commercecore.sales.dto.SalesLookup;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.entity.SkuSaleStatus;
import com.shoppinglive.commercecore.sku.service.SkuSalesService;
import com.shoppinglive.commercecore.storage.ImageUrlResolver;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 판매자 상품의 표시 상태를 SKU 판매 의도와 가용 재고로 판정한다. */
@Service
public class SellerProductCatalogQueryService {
    private final ProductRepository products;
    private final ImageUrlResolver images;
    private final SkuSalesService singleSales;

    public SellerProductCatalogQueryService(
            ProductRepository products, ImageUrlResolver images, SkuSalesService singleSales) {
        this.products = products;
        this.images = images;
        this.singleSales = singleSales;
    }

    @Transactional(readOnly = true)
    public SellerProductPage sellerList(
            String sellerId, SalesDisplayStatus status, int page, int size) {
        if (status == SalesDisplayStatus.UNKNOWN || (long) page * size > Integer.MAX_VALUE) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "판매 상태 또는 페이지 범위가 올바르지 않습니다.");
        }
        Page<Product> found =
                products.findAll(matchingStatus(sellerId, status), latestFirst(page, size));
        return pageOf(found, salesByProduct(found), page, size);
    }

    private PageRequest latestFirst(int page, int size) {
        return PageRequest.of(
                page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
    }

    private Map<Long, SalesLookup> salesByProduct(Page<Product> products) {
        List<Long> ids = products.stream().map(Product::getId).toList();
        return singleSales.findSingleByProductIds(ids).stream()
                .collect(Collectors.toMap(SalesLookup::productId, Function.identity()));
    }

    private SellerProductPage pageOf(
            Page<Product> found, Map<Long, SalesLookup> sales, int page, int size) {
        List<SellerProductSummary> rows =
                found.stream()
                        .map(product -> summary(product, sales.get(product.getId())))
                        .toList();
        return new SellerProductPage(
                rows, page, size, found.getTotalElements(), found.getTotalPages());
    }

    private SellerProductSummary summary(Product product, SalesLookup sale) {
        return new SellerProductSummary(
                product.getId(),
                product.getName(),
                images.urlOf(product.getMainImageId()),
                product.getCreatedAt(),
                SalesDisplayStatus.from(sale),
                sale == null ? null : sale.price(),
                sale == null ? null : sale.available(),
                product.isSaleEnabled());
    }

    private Specification<Product> matchingStatus(String sellerId, SalesDisplayStatus status) {
        return (product, query, builder) -> {
            var matchingSku = query.subquery(Long.class);
            var sku = matchingSku.from(Sku.class);
            var sameProduct = builder.equal(sku.get("productId"), product.get("id"));
            matchingSku
                    .select(sku.get("productId"))
                    .where(
                            status == SalesDisplayStatus.NOT_REGISTERED
                                    ? sameProduct
                                    : builder.and(
                                            sameProduct,
                                            builder.equal(
                                                    sku.get("saleStatus"), saleIntent(status)),
                                            availability(sku, builder, status)));
            var exists = builder.exists(matchingSku);
            return builder.and(
                    builder.equal(product.get("sellerId"), sellerId),
                    builder.isNull(product.get("deletedAt")),
                    status == SalesDisplayStatus.NOT_REGISTERED ? builder.not(exists) : exists);
        };
    }

    private SkuSaleStatus saleIntent(SalesDisplayStatus status) {
        return switch (status) {
            case ON_SALE, SOLD_OUT -> SkuSaleStatus.ON_SALE;
            case PRIVATE -> SkuSaleStatus.PRIVATE;
            default -> SkuSaleStatus.READY;
        };
    }

    private Predicate availability(
            Root<Sku> sku, CriteriaBuilder builder, SalesDisplayStatus status) {
        return switch (status) {
            case ON_SALE -> builder.greaterThan(sku.<Integer>get("available"), 0);
            case SOLD_OUT -> builder.equal(sku.get("available"), 0);
            default -> builder.conjunction();
        };
    }
}
