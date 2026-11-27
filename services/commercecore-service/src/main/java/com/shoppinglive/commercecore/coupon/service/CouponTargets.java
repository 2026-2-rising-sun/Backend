package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.product.service.ProductLookup;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.util.HashMap;
import java.util.List;

final class CouponTargets {
    private CouponTargets() {}

    static void requireOwnership(
            ProductLookup lookup, String seller, List<Long> productIds, String forbiddenMessage) {
        var owners = new HashMap<Long, String>();
        for (var product : lookup.findProducts(productIds))
            owners.put(product.id(), product.sellerId());
        for (long id : productIds) {
            if (!owners.containsKey(id))
                throw new BusinessException(ErrorCode.NOT_FOUND, "대상 상품을 찾을 수 없습니다.");
            if (!seller.equals(owners.get(id)))
                throw new BusinessException(ErrorCode.FORBIDDEN, forbiddenMessage);
        }
    }
}
