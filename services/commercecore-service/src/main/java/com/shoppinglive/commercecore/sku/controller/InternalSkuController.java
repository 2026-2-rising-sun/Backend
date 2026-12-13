package com.shoppinglive.commercecore.sku.controller;

import com.shoppinglive.commercecore.sku.dto.SellerSkuView;
import com.shoppinglive.commercecore.sku.dto.SkuRequests.PriceChange;
import com.shoppinglive.commercecore.sku.dto.SkuRequests.Registration;
import com.shoppinglive.commercecore.sku.dto.SkuRequests.SaleEnd;
import com.shoppinglive.commercecore.sku.dto.SkuRequests.StockAdjustment;
import com.shoppinglive.commercecore.sku.service.SkuService;
import com.shoppinglive.common.core.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/internal/skus")
@RequiredArgsConstructor
public class InternalSkuController {
    private final SkuService skuService;

    @PutMapping("/{skuId}")
    public ResponseEntity<Void> register(
            @PathVariable @Positive final long skuId,
            @Valid @RequestBody final Registration request) {
        final boolean created =
                skuService.registerSku(
                        skuId,
                        request.productId(),
                        request.sellerId(),
                        request.price(),
                        request.available());
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.NO_CONTENT).build();
    }

    @GetMapping("/{skuId}")
    public ApiResponse<SellerSkuView> get(
            @PathVariable @Positive final long skuId,
            @RequestParam @NotBlank final String sellerId) {
        return ApiResponse.ok(skuService.getSellerSku(skuId, sellerId));
    }

    @PutMapping("/{skuId}/price")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePrice(
            @PathVariable @Positive final long skuId,
            @Valid @RequestBody final PriceChange request) {
        skuService.changePrice(skuId, request.sellerId(), request.price());
    }

    @PostMapping("/{skuId}/stock-adjustments")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void adjustStock(
            @PathVariable @Positive final long skuId,
            @Valid @RequestBody final StockAdjustment request) {
        skuService.adjustAvailableStock(skuId, request.sellerId(), request.quantityDelta());
    }

    @PutMapping("/{skuId}/sale-end")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void endSale(
            @PathVariable @Positive final long skuId, @Valid @RequestBody final SaleEnd request) {
        skuService.endSale(skuId, request.sellerId());
    }
}
