package com.shoppinglive.commercecore.product.service;

import static com.shoppinglive.commercecore.product.entity.QProduct.product;
import static com.shoppinglive.commercecore.sku.entity.QSku.sku;

import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.JPAExpressions;
import com.shoppinglive.commercecore.product.dto.*;
import com.shoppinglive.commercecore.product.dto.SalesDisplayStatus;
import com.shoppinglive.commercecore.product.dto.SellerProductDetail;
import com.shoppinglive.commercecore.product.dto.SellerProductPage;
import com.shoppinglive.commercecore.product.dto.SellerProductSummary;
import com.shoppinglive.commercecore.product.entity.Product;
import com.shoppinglive.commercecore.product.repository.ProductRepository;
import com.shoppinglive.commercecore.sales.dto.SalesLookup;
import com.shoppinglive.commercecore.sku.dto.SkuView;
import com.shoppinglive.commercecore.sku.entity.SkuSaleStatus;
import com.shoppinglive.commercecore.sku.service.LegacySalesSkuAdapter;
import com.shoppinglive.commercecore.sku.service.SkuService;
import com.shoppinglive.commercecore.storage.ImageUrlResolver;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.util.*;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 판매자 상품과 판매·재고 원본을 같은 DB에서 읽는다. */
@Service
@RequiredArgsConstructor
public class SellerProductQueryService {

    private static final Sort LATEST_FIRST =
            Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final ProductRepository productRepository;
    private final LegacySalesSkuAdapter singleSkuSales;
    private final SkuService skus;
    private final ImageUrlResolver imageUrlResolver;

    /**
     * 본인 상품의 최신 등록순 페이지. 소유자가 없는 기존 상품은 나오지 않는다. 판매정보는 페이지 상품을 모아 한 번에 조회한다 (N+1 방지).
     *
     * @throws BusinessException INVALID_REQUEST — page × size 가 int 범위를 넘으면 offset 계산이 넘친다
     */
    @Transactional(readOnly = true)
    public SellerProductPage list(String sellerId, SalesDisplayStatus status, int page, int size) {
        if ((long) page * size > Integer.MAX_VALUE) {
            if (status != null) {
                throw new BusinessException(
                        ErrorCode.INVALID_REQUEST, "판매 상태 또는 페이지 범위가 올바르지 않습니다.");
            }
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST, "page × size는 2147483647 이하여야 합니다.");
        }
        PageRequest pageable = PageRequest.of(page, size, LATEST_FIRST);
        Page<Product> products;
        if (status == null) {
            products = productRepository.findBySellerIdAndDeletedAtIsNull(sellerId, pageable);
        } else {
            products = productRepository.findAll(matchingStatus(sellerId, status), pageable);
        }
        List<Long> productIds = products.getContent().stream().map(Product::getId).toList();
        Map<Long, SalesLookup> salesByProductId = findSales(productIds);
        List<SellerProductSummary> items =
                products.getContent().stream()
                        .map(product -> summary(product, salesByProductId.get(product.getId())))
                        .toList();
        return new SellerProductPage(
                items, page, size, products.getTotalElements(), products.getTotalPages());
    }

    /**
     * @throws BusinessException NOT_FOUND — 상품이 없거나 본인 상품이 아니다. 다른 판매자 상품의 존재 여부를 드러내지 않으려고 둘을 구분하지
     *     않는다
     */
    @Transactional(readOnly = true)
    public SellerProductDetail get(Long productId, String sellerId) {
        Product product =
                productRepository
                        .findById(productId)
                        .filter(found -> sellerId.equals(found.getSellerId()))
                        .filter(found -> !found.isDeleted())
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.NOT_FOUND,
                                                "상품을 찾을 수 없습니다: " + productId));
        SalesView view = SalesView.of(findSales(List.of(productId)).get(productId));
        return new SellerProductDetail(
                product.getId(),
                product.getName(),
                product.getDescription(),
                product.getMainImageId(),
                mainImageUrl(product),
                product.getVersion(),
                product.getCreatedAt(),
                product.getUpdatedAt(),
                view.status(),
                view.price(),
                view.available(),
                product.getCategory(),
                product.isSaleEnabled());
    }

    @Transactional(readOnly = true)
    public List<SkuView> listSkus(Long productId, String sellerId) {
        productRepository
                .findById(productId)
                .filter(p -> !p.isDeleted() && sellerId.equals(p.getSellerId()))
                .orElseThrow(
                        () ->
                                new BusinessException(
                                        ErrorCode.NOT_FOUND, "상품을 찾을 수 없습니다: " + productId));
        return skus.findByProductId(productId);
    }

    private Map<Long, SalesLookup> findSales(List<Long> productIds) {
        if (productIds.isEmpty()) return Map.of();
        return singleSkuSales.findSingleByProductIds(productIds).stream()
                .collect(Collectors.toMap(SalesLookup::productId, Function.identity()));
    }

    private String mainImageUrl(Product product) {
        return imageUrlResolver.urlOf(product.getMainImageId());
    }

    /** 표시 상태와 가격·재고를 한 규칙으로 묶는다. 판매정보가 없으면 가격·재고는 null. */
    private record SalesView(SalesDisplayStatus status, Long price, Integer available) {

        static SalesView of(SalesLookup info) {
            if (info == null) {
                return new SalesView(SalesDisplayStatus.from(null), null, null);
            }
            return new SalesView(SalesDisplayStatus.from(info), info.price(), info.available());
        }
    }

    private SellerProductSummary summary(Product product, SalesLookup sale) {
        SalesView sales = SalesView.of(sale);
        return new SellerProductSummary(
                product.getId(),
                product.getName(),
                mainImageUrl(product),
                product.getCreatedAt(),
                sales.status(),
                sales.price(),
                sales.available(),
                product.isSaleEnabled());
    }

    private BooleanExpression matchingStatus(String sellerId, SalesDisplayStatus status) {
        var productSkus = JPAExpressions.selectOne().from(sku).where(sku.productId.eq(product.id));
        var onSale = sku.saleStatus.eq(SkuSaleStatus.ON_SALE);
        var matches =
                switch (status) {
                    case NOT_REGISTERED -> productSkus.notExists();
                    case ON_SALE -> productSkus.where(onSale, sku.available.gt(0)).exists();
                    case SOLD_OUT -> productSkus.where(onSale, sku.available.eq(0)).exists();
                    case READY ->
                            productSkus.where(sku.saleStatus.eq(SkuSaleStatus.READY)).exists();
                    case PRIVATE ->
                            productSkus.where(sku.saleStatus.eq(SkuSaleStatus.PRIVATE)).exists();
                    case UNKNOWN ->
                            throw new BusinessException(
                                    ErrorCode.INVALID_REQUEST, "판매 상태 또는 페이지 범위가 올바르지 않습니다.");
                };
        return product.sellerId.eq(sellerId).and(product.deletedAt.isNull()).and(matches);
    }
}
