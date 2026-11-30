package com.shoppinglive.commercecore.sales.exception;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;

/** 이미 SKU가 있는 상품의 판매 등록을 409로 거절해 기존 가격과 재고를 보존한다. */
public class SalesAlreadyRegisteredException extends BusinessException {

    public SalesAlreadyRegisteredException(Long productId) {
        super(ErrorCode.CONFLICT, "이미 판매정보가 등록된 상품입니다: productId=" + productId);
    }
}
