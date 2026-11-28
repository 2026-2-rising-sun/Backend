package com.shoppinglive.commercecore.sales.service;

import com.shoppinglive.commercecore.sales.dto.SalesLookup;
import com.shoppinglive.commercecore.sku.service.LegacySalesSkuAdapter;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** SKU 판매정보의 배치 조회. 조회 결과는 재고 예약이나 구매 가능 여부를 보장하지 않는다. */
@Service
public class SalesLookupService {

    /** 중복 제거 후 한 번의 SKU 조회에 허용하는 최대 상품 수. */
    public static final int MAX_PRODUCT_IDS = 100;

    private final LegacySalesSkuAdapter skuSales;

    public SalesLookupService(LegacySalesSkuAdapter skuSales) {
        this.skuSales = skuSales;
    }

    /** SKU가 없는 상품은 결과에서 빠지고, 여러 SKU를 가진 상품이 있으면 단일 판매정보를 정할 수 없어 조회가 실패한다. */
    @Transactional(readOnly = true)
    public List<SalesLookup> findByProductIds(Collection<Long> productIds) {
        Set<Long> uniqueProductIds = validateAndDeduplicate(productIds);
        if (uniqueProductIds.isEmpty()) {
            return List.of();
        }
        return skuSales.findSingleByProductIds(uniqueProductIds);
    }

    private static Set<Long> validateAndDeduplicate(Collection<Long> productIds) {
        if (productIds == null) {
            throw invalidProductIds("productIds 는 필수입니다.");
        }

        Set<Long> unique = new LinkedHashSet<>();
        for (Long productId : productIds) {
            if (productId == null) {
                throw invalidProductIds("productIds 에 빈 값이 있습니다.");
            }
            unique.add(productId);
        }

        if (unique.size() > MAX_PRODUCT_IDS) {
            throw invalidProductIds(
                    "productIds 는 최대 " + MAX_PRODUCT_IDS + "개입니다: " + unique.size());
        }
        return unique;
    }

    private static BusinessException invalidProductIds(String message) {
        return new BusinessException(ErrorCode.INVALID_REQUEST, message);
    }
}
