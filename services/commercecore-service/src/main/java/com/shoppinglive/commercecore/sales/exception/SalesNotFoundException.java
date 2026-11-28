package com.shoppinglive.commercecore.sales.exception;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;

/** 요청한 상품이나 SKU가 없으면 판매 API가 404로 응답한다. */
public class SalesNotFoundException extends BusinessException {

    public SalesNotFoundException(String message) {
        super(ErrorCode.NOT_FOUND, message);
    }
}
