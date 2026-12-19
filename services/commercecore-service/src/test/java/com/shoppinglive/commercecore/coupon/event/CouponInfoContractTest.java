package com.shoppinglive.commercecore.coupon.event;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.shoppinglive.commercecore.coupon.dto.CouponDisplaySnapshot;
import com.shoppinglive.commercecore.coupon.dto.RegisterCouponRequest;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.entity.MemberCoupon;
import com.shoppinglive.commercecore.coupon.service.CouponSnapshotService;
import com.shoppinglive.commercecore.support.ContractSamples;
import com.shoppinglive.common.outbox.EventOutbox;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CouponInfoContractTest {
    private static final Instant NOW = Instant.parse("2026-12-18T03:00:00Z");

    @Test
    @DisplayName("쿠폰 등록·발급·소진 봉투를 계약 검사 표본으로 저장한다")
    void writesCouponInfoSamples() throws Exception {
        EventOutbox eventOutbox = mock(EventOutbox.class);
        CouponSnapshotService snapshots = mock(CouponSnapshotService.class);
        when(snapshots.toSnapshot(any()))
                .thenAnswer(
                        call ->
                                CouponDisplaySnapshot.of(
                                        call.getArgument(0, CouponDefinition.class),
                                        List.of(501L)));
        CouponInfoOutbox outbox = new CouponInfoOutbox(eventOutbox, snapshots);
        // 한 장짜리 쿠폰이라 첫 발급에서 소진 이벤트까지 저장한다.
        CouponDefinition definition =
                new CouponDefinition(
                        UUID.randomUUID(),
                        new RegisterCouponRequest(
                                "정액 할인",
                                2000,
                                1,
                                NOW,
                                NOW.plusSeconds(3600),
                                NOW.plusSeconds(86400),
                                List.of(505L)),
                        NOW);

        outbox.recordCreated(definition);
        definition.issue(NOW);
        outbox.recordIssued(
                definition, new MemberCoupon(definition.getCouponId(), UUID.randomUUID(), NOW));

        ContractSamples.write(
                eventOutbox,
                "commerce.coupon-info.v1",
                "commerce-coupon-info.yaml",
                "CouponCreated",
                "CouponIssued",
                "CouponSoldOut");
    }
}
