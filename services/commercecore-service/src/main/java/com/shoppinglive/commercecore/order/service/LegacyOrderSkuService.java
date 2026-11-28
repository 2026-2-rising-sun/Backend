package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.product.service.ProductTradingService;
import com.shoppinglive.commercecore.sales.exception.SalesNotFoundException;
import com.shoppinglive.commercecore.sku.dto.SkuView;
import com.shoppinglive.commercecore.sku.service.SkuService;
import com.shoppinglive.common.core.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** 구 productId API는 SKU 하나인 상품에 한해 호환하며 거래 값은 SKU 원본에서 읽는다. */
@Service
@RequiredArgsConstructor
public class LegacyOrderSkuService {
    private final SkuService skus;
    private final ProductTradingService products;

    public SkuView requireSingleSku(Long productId) {
        return requireSingleSku(productId, null);
    }

    public SkuView requireSingleSku(Long productId, Long selectedSkuId) {
        long skuId = resolveSingleSkuId(productId, selectedSkuId);
        return skus.findBySkuIds(List.of(skuId)).stream()
                .filter(s -> s.productId().equals(productId))
                .findFirst()
                .orElseThrow(() -> new SalesNotFoundException("기본 SKU를 찾을 수 없습니다."));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<SkuView> lockForNewOrder(Map<Long, Long> selectedSkuIdByProductId) {
        var productIds = selectedSkuIdByProductId.keySet().stream().sorted().toList();
        products.lockForNewOrder(productIds);
        var skuIds = new ArrayList<Long>(productIds.size());
        for (Long productId : productIds) {
            skuIds.add(resolveSingleSkuId(productId, selectedSkuIdByProductId.get(productId)));
        }
        var lockedSkus = skus.lockForOrder(skuIds);
        for (var sku : lockedSkus)
            if (!selectedSkuIdByProductId.containsKey(sku.productId()))
                throw new BusinessException(ErrorCode.CONFLICT, "기본 SKU와 상품 참조가 다릅니다.");
        return lockedSkus;
    }

    private long resolveSingleSkuId(Long productId, Long selectedSkuId) {
        var candidates = skus.findByProductId(productId);
        if (candidates.isEmpty()) throw new SalesNotFoundException("상품의 SKU가 없습니다.");
        if (candidates.size() != 1)
            throw new BusinessException(ErrorCode.CONFLICT, "여러 SKU 상품의 공개 주문은 아직 지원하지 않습니다.");
        long skuId = candidates.getFirst().skuId();
        if (selectedSkuId != null && selectedSkuId != skuId)
            throw new BusinessException(ErrorCode.CONFLICT, "옵션 SKU의 공개 주문은 아직 지원하지 않습니다.");
        return skuId;
    }
}
