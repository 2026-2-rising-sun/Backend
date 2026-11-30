package com.shoppinglive.commercecore.order.entity;

/** 주문 상태와 허용 동작을 정의한다. */
public enum OrderStatus {
    /** 주문 생성·주문번호 발급·재고 확보 완료. 결제 시작·취소·만료 가능. */
    PENDING_PAYMENT,
    /** 결제 처리 중이거나 결과 미확정. 확보 재고 유지. */
    PAYMENT_CONFIRMING,
    /** 시스템 보상 결과 대기. 진입 시 예약을 해제하고, 예약 상태가 맞지 않으면 보상 완료 때 다시 시도한다. */
    COMPENSATION_PENDING,
    /** 결제 성공 확정. 추가 재고 차감 없음. */
    PAID,
    /** 결제 실패 확정. 확보 재고 반환됨. */
    FAILED,
    /** 결제 전 사용자 취소 또는 검증된 시스템 보상 완료. 확보 재고 반환됨. */
    CANCELLED,
    /** 미결제 만료. 확보 재고 반환됨. */
    EXPIRED,
    /** 결제 성공 주문의 환불 완료. 판매 완료 재고를 복구했다. */
    REFUNDED,
    /** 일부 항목 또는 수량의 환불이 성공했다. */
    PARTIALLY_REFUNDED,
    /** 이전 정책의 사용자 환불 결과 대기. 새 환불은 쓰지 않고 기존 행의 결과 반영만 이 상태를 처리한다. 진행 상태는 refund_request가 가진다. */
    CANCEL_PENDING;
}
