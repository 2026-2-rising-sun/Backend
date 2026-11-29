package com.shoppinglive.live.analytics.service;

import static com.shoppinglive.live.analytics.service.EngagementRecorder.timestamp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 결제 성공 주문을 방송 상호작용에 귀속하고, 결제 시각에 방송 중이던 연결 상품 주문을 따로 남긴다. 기본 키와 {@code ON CONFLICT} 로 한 번만 남겨
 * 재전달에도 결과가 같다.
 */
@Service
public class PaymentAttributionService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Duration attributionWindow;

    public PaymentAttributionService(
            JdbcTemplate jdbc,
            ObjectMapper mapper,
            @Value("${live.analytics.attribution-window:PT24H}") Duration attributionWindow) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.attributionWindow = attributionWindow;
    }

    public record PaidOrder(String orderNumber, Long productId, long amount, int quantity) {}

    public record PaymentSucceeded(
            String groupNumber,
            String memberId,
            Instant paidAt,
            String couponId,
            List<PaidOrder> orders) {}

    /** 새로 남긴 귀속 행 수를 돌려준다. 0 이면 재전달이거나 귀속할 방송 상호작용이 없다. */
    @Transactional
    public int attribute(PaymentSucceeded payment) {
        int recorded = 0;
        for (PaidOrder order : payment.orders()) {
            if (order.productId() == null) continue;
            recorded += attributeOrder(payment, order);
            recordWindowOrder(payment, order);
        }
        if (payment.couponId() != null) recorded += attributeCoupon(payment);
        return recorded;
    }

    // 마지막 클릭 귀속: 결제 직전 창 안에서 같은 회원이 같은 상품을 누른 가장 최근 방송.
    private int attributeOrder(PaymentSucceeded payment, PaidOrder order) {
        var clicks =
                jdbc.query(
                        """
                        SELECT broadcast_id, occurred_at FROM broadcast_interaction
                         WHERE member_id = ? AND product_id = ?
                           AND type IN ('PRODUCT_DETAIL_CLICK', 'PRODUCT_BUY_CLICK')
                           AND occurred_at >= ? AND occurred_at <= ?
                         ORDER BY occurred_at DESC, id DESC
                         LIMIT 1
                        """,
                        (rs, row) ->
                                new Click(rs.getLong(1), rs.getObject(2, OffsetDateTime.class)),
                        payment.memberId(),
                        order.productId(),
                        timestamp(payment.paidAt().minus(attributionWindow)),
                        timestamp(payment.paidAt()));
        if (clicks.isEmpty()) return 0;
        Click click = clicks.get(0);
        return jdbc.update(
                """
                INSERT INTO broadcast_attributed_order
                    (order_number, broadcast_id, member_id, product_id, amount, quantity,
                     payment_group_number, clicked_at, paid_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """,
                order.orderNumber(),
                click.broadcastId(),
                payment.memberId(),
                order.productId(),
                order.amount(),
                order.quantity(),
                payment.groupNumber(),
                click.occurredAt(),
                timestamp(payment.paidAt()));
    }

    // 방송 시간 내 거래: 시청·클릭과 무관하게 결제 시각에 방송 중이었고 이 상품을 연결한 모든 방송에 남긴다.
    private void recordWindowOrder(PaymentSucceeded payment, PaidOrder order) {
        var onAir =
                jdbc.queryForList(
                        """
                        SELECT b.id FROM broadcast_product p
                          JOIN broadcast b ON b.id = p.broadcast_id
                         WHERE p.product_id = ? AND b.started_at <= ?
                           AND (b.ended_at IS NULL OR ? <= b.ended_at)
                        """,
                        Long.class,
                        order.productId(),
                        timestamp(payment.paidAt()),
                        timestamp(payment.paidAt()));
        for (Long broadcastId : onAir) {
            jdbc.update(
                    """
                    INSERT INTO broadcast_window_order
                        (broadcast_id, order_number, payment_group_number, member_id, product_id,
                         amount, quantity, paid_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT DO NOTHING
                    """,
                    broadcastId,
                    order.orderNumber(),
                    payment.groupNumber(),
                    payment.memberId(),
                    order.productId(),
                    order.amount(),
                    order.quantity(),
                    timestamp(payment.paidAt()));
        }
    }

    // 결제에 쓴 쿠폰을 같은 회원이 가장 최근에 방송 프로모션에서 받은 기록에 연결한다.
    private int attributeCoupon(PaymentSucceeded payment) {
        var claims =
                jdbc.query(
                        """
                        SELECT i.promotion_id, p.attributes
                          FROM broadcast_interaction i
                          JOIN broadcast_promotion p ON p.id = i.promotion_id
                         WHERE i.member_id = ? AND i.type = 'PROMOTION_CLAIM'
                           AND i.occurred_at <= ?
                         ORDER BY i.occurred_at DESC, i.id DESC
                        """,
                        (rs, row) -> new Claim(rs.getLong(1), rs.getString(2)),
                        payment.memberId(),
                        timestamp(payment.paidAt()));
        for (Claim claim : claims) {
            if (!payment.couponId().equalsIgnoreCase(couponPolicyId(claim.attributes()))) continue;
            return jdbc.update(
                    """
                    INSERT INTO broadcast_promotion_coupon_use
                        (promotion_id, member_id, payment_group_number, used_at)
                    VALUES (?, ?, ?, ?)
                    ON CONFLICT DO NOTHING
                    """,
                    claim.promotionId(),
                    payment.memberId(),
                    payment.groupNumber(),
                    timestamp(payment.paidAt()));
        }
        return 0;
    }

    // 프론트 promotionCouponId 와 같은 해석: COUPON_DROP attributes 의 couponPolicyId.
    private String couponPolicyId(String attributes) {
        try {
            JsonNode value = mapper.readTree(attributes).path("couponPolicyId");
            return value.isTextual() ? value.textValue() : "";
        } catch (JsonProcessingException unreadable) {
            return "";
        }
    }

    private record Click(long broadcastId, OffsetDateTime occurredAt) {}

    private record Claim(long promotionId, String attributes) {}
}
