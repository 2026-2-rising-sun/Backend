package com.shoppinglive.payment.refund.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 환불 안의 판매자별 금액. 역정산·판매자별 분개의 기준이고 실행(#370·#386)이 성공 결과와 함께 넣는다. */
@Entity
@Table(name = "refund_item")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RefundItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "refund_id", nullable = false, updatable = false)
    private Long refundId;

    /** 이전 버전이 저장한 행과 결제에 없는 판매자 주문 번호로 온 시스템 보상은 null이다. */
    @Column(name = "seller_id", updatable = false, length = 36)
    private String sellerId;

    /** 이전 형식으로 만든 결제의 환불에만 있다. */
    @Column(name = "seller_order_number", updatable = false, length = 64)
    private String sellerOrderNumber;

    @Column(name = "amount", nullable = false, updatable = false)
    private Long amount;

    public RefundItem(long refundId, String sellerId, String sellerOrderNumber, long amount) {
        this.refundId = refundId;
        this.sellerId = sellerId;
        this.sellerOrderNumber = sellerOrderNumber;
        this.amount = amount;
    }
}
