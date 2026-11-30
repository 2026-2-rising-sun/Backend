package com.shoppinglive.commercecore.sales.exception;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;

/** 가용 재고 조정 범위를 벗어나거나 주문 수량을 예약할 수 없으면 409로 응답한다. */
public class InsufficientStockException extends BusinessException {

    public InsufficientStockException(String message) {
        super(ErrorCode.CONFLICT, message);
    }
}
