package com.shoppinglive.commercecore.sales.controller;

import com.shoppinglive.commercecore.sales.dto.AdjustStockRequest;
import com.shoppinglive.commercecore.sales.dto.ChangePriceRequest;
import com.shoppinglive.commercecore.sales.dto.ChangeStatusRequest;
import com.shoppinglive.commercecore.sales.dto.RegisterSalesRequest;
import com.shoppinglive.commercecore.sales.dto.SalesLookupResponse;
import com.shoppinglive.commercecore.sales.dto.SalesResponse;
import com.shoppinglive.commercecore.sales.dto.SalesStockResponse;
import com.shoppinglive.commercecore.sales.service.SalesLookupService;
import com.shoppinglive.commercecore.sku.dto.SkuView;
import com.shoppinglive.commercecore.sku.service.LegacySalesSkuAdapter;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 상품별 단일 SKU의 가격·재고·판매 상태를 제공하는 기존 판매 API. */
@RestController
@RequestMapping("/v1/sales")
public class SalesController {

    private final LegacySalesSkuAdapter singleSkuSales;
    private final SalesLookupService salesLookupService;

    public SalesController(
            LegacySalesSkuAdapter singleSkuSales, SalesLookupService salesLookupService) {
        this.singleSkuSales = singleSkuSales;
        this.salesLookupService = salesLookupService;
    }

    /** 쉼표나 반복 파라미터로 받은 상품 ID를 조회한다. 성공 응답은 단일 SKU가 있는 상품의 배열이다. */
    @GetMapping
    public List<SalesLookupResponse> findByProductIds(
            @RequestParam(name = "productIds", required = false) List<String> productIds) {
        return salesLookupService.findByProductIds(parseProductIds(productIds)).stream()
                .map(SalesLookupResponse::from)
                .toList();
    }

    /** 숫자가 아닌 항목을 오류 응답에 포함하기 위해 문자열로 받아 해석한다. */
    private static List<Long> parseProductIds(List<String> productIds) {
        if (productIds == null) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "productIds 는 필수입니다.");
        }

        List<Long> parsed = new ArrayList<>(productIds.size());
        for (String token : productIds) {
            if (token == null || token.isBlank()) {
                continue;
            }
            try {
                parsed.add(Long.parseLong(token.strip()));
            } catch (NumberFormatException e) {
                throw new BusinessException(
                        ErrorCode.INVALID_REQUEST, "productIds 는 숫자여야 합니다: " + token, e);
            }
        }
        return parsed;
    }

    /** 상품의 첫 SKU를 판매 준비 상태로 등록한다. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SalesResponse register(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @Valid @RequestBody RegisterSalesRequest request) {
        SkuView registered =
                singleSkuSales.register(
                        request.productId(),
                        request.price(),
                        request.initialStock(),
                        seller.memberId());
        return SalesResponse.from(registered);
    }

    @PatchMapping("/{id}/price")
    public SalesResponse changePrice(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @PathVariable Long id,
            @Valid @RequestBody ChangePriceRequest request) {
        SkuView updated = singleSkuSales.changePrice(id, request.price(), seller.memberId());
        return SalesResponse.from(updated);
    }

    @GetMapping("/{id}/stock")
    public SalesStockResponse getStock(
            @AuthenticationPrincipal AuthenticatedUser seller, @PathVariable Long id) {
        SkuView stock = singleSkuSales.getStock(id, seller.memberId());
        return SalesStockResponse.from(stock);
    }

    /** 가용 재고를 조정한다. 조정 결과가 허용 범위를 벗어나면 409로 응답한다. */
    @PatchMapping("/{id}/stock")
    public SalesStockResponse adjustStock(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @PathVariable Long id,
            @Valid @RequestBody AdjustStockRequest request) {
        SkuView updated = singleSkuSales.adjustAvailable(id, request.delta(), seller.memberId());
        return SalesStockResponse.from(updated);
    }

    /** 판매자는 ON_SALE 또는 PRIVATE를 지정할 수 있다. */
    @PatchMapping("/{id}/status")
    public SalesResponse changeStatus(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @PathVariable Long id,
            @Valid @RequestBody ChangeStatusRequest request) {
        SkuView updated = singleSkuSales.changeStatus(id, request.status(), seller.memberId());
        return SalesResponse.from(updated);
    }
}
