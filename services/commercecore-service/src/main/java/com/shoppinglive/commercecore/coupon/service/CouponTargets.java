package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.product.service.ProductLookup;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.util.HashMap;
import java.util.List;

final class CouponTargets {
    private static final int PRODUCT_QUERY_BATCH_SIZE = 1_000;

    private CouponTargets() {}

    static void requireOwnership(
            ProductLookup lookup, String seller, List<Long> productIds, String forbiddenMessage) {
        int start = 0;
        while (start < productIds.size()) {
            int end = start + Math.min(PRODUCT_QUERY_BATCH_SIZE, productIds.size() - start);
            var batch = productIds.subList(start, end);
            var sellerByProductId = new HashMap<Long, String>();
            for (var owner : lookup.findOwners(batch)) {
                sellerByProductId.put(owner.productId(), owner.sellerId());
            }
            for (long productId : batch) {
                if (!sellerByProductId.containsKey(productId)) {
                    throw new BusinessException(ErrorCode.NOT_FOUND, "대상 상품을 찾을 수 없습니다.");
                }
                if (!seller.equals(sellerByProductId.get(productId))) {
                    throw new BusinessException(ErrorCode.FORBIDDEN, forbiddenMessage);
                }
            }
            start = end;
        }
    }
}
