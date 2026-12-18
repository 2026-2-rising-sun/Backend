package com.shoppinglive.commercecore.coupon.event;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.shoppinglive.commercecore.coupon.dto.CouponDisplaySnapshot;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.entity.MemberCoupon;
import com.shoppinglive.commercecore.coupon.service.CouponSnapshotService;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.outbox.EventOutbox;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 쿠폰 등록·발급을 같은 트랜잭션에 저장한다. Catalog는 표시 정보를, Notification은 발급 알림을 처리한다. */
@Component
@RequiredArgsConstructor
public class CouponInfoOutbox {
    private static final String TOPIC = "commerce.coupon-info.v1";

    private final EventOutbox eventOutbox;
    private final CouponSnapshotService couponSnapshotService;

    public void recordCreated(CouponDefinition definition) {
        record(
                "CouponCreated",
                definition.getCouponId(),
                definition.getCreatedAt(),
                new CouponInfo(
                        couponSnapshotService.toSnapshot(definition), definition.getSellerId()));
    }

    /** 마지막 한 장을 발급했으면 소진 이벤트도 함께 저장한다. */
    public void recordIssued(CouponDefinition definition, MemberCoupon coupon) {
        CouponDisplaySnapshot snapshot = couponSnapshotService.toSnapshot(definition);
        record(
                "CouponIssued",
                definition.getCouponId(),
                coupon.getCreatedAt(),
                new IssuedCoupon(
                        snapshot,
                        definition.getSellerId(),
                        coupon.getMemberId(),
                        coupon.getId(),
                        coupon.getCreatedAt()));
        if (definition.isSoldOut()) {
            record(
                    "CouponSoldOut",
                    definition.getCouponId(),
                    coupon.getCreatedAt(),
                    new CouponInfo(snapshot, definition.getSellerId()));
        }
    }

    private void record(String eventType, String couponId, Instant occurredAt, Object payload) {
        eventOutbox.storeEvent(
                TOPIC,
                EventEnvelope.create(
                        eventType, 1, "commercecore-service", couponId, occurredAt, payload));
    }

    private record CouponInfo(@JsonUnwrapped CouponDisplaySnapshot snapshot, UUID sellerId) {}

    private record IssuedCoupon(
            @JsonUnwrapped CouponDisplaySnapshot snapshot,
            UUID sellerId,
            UUID memberId,
            String memberCouponId,
            Instant claimedAt) {}
}
