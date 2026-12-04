package com.shoppinglive.commercecore.payment.relay;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;

/** 결제창 재오픈 시 Payment가 새 결제를 받을 수 있는 PG가 없다고 503 PG_UNAVAILABLE로 응답한 예외다. */
public class PgUnavailableException extends BusinessException {
    public PgUnavailableException(String message) {
        super(ErrorCode.SERVICE_UNAVAILABLE, message);
    }
}
