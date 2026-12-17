package com.shoppinglive.catalog.client.commercecore;

/** Core의 SKU 요청이 실패했다. 이유에 따라 나머지 SKU를 계속 처리할지 정한다. */
public final class CoreSkuRequestException extends RuntimeException {
    private final Reason reason;
    private final int status;

    CoreSkuRequestException(Reason reason, int status, Throwable cause) {
        super("Core SKU 요청 실패: " + reason, cause);
        this.reason = reason;
        this.status = status;
    }

    /** Core가 응답한 HTTP 상태 코드. 응답을 받지 못했으면 0이다. */
    public int status() {
        return status;
    }

    public Reason reason() {
        return reason;
    }

    public enum Reason {
        /** 연결·시간 초과·인증 실패. 다른 SKU도 실패한다. */
        UNAVAILABLE,
        /** 5xx. 이 SKU만 다음에 다시 시도한다. */
        SERVER_ERROR,
        /** 4xx. 다시 보내도 같은 결과라 확인이 필요하다. */
        REJECTED
    }
}
