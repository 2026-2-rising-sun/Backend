package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** 호출자의 구매 트랜잭션 안에서 쿠폰 예약 상태를 변경한다. */
@Service
public class CouponReservationService {
    private final EntityManager entities;
    private final Clock clock;

    @Autowired
    public CouponReservationService(EntityManager entities) {
        this(entities, Clock.systemUTC());
    }

    public CouponReservationService(EntityManager entities, Clock clock) {
        this.entities = entities;
        this.clock = clock;
    }

    public void reserve(String memberId, String couponId) {
        reserveAt(memberId, couponId, Instant.now(clock));
    }

    public void reserveAt(String memberId, String couponId, Instant at) {
        if (couponId == null) {
            return;
        }
        Instant now = at.truncatedTo(ChronoUnit.MICROS);
        int changed =
                entities.createQuery(
                                """
            update IssuedCoupon m set m.status = 'RESERVED'
            where m.memberId = :memberId and m.couponId = :couponId and m.status = 'AVAILABLE'
              and exists (select 1 from CouponOffer c where c.id = m.couponId
                          and c.startsAt <= :now and c.expiresAt > :now)
            """)
                        .setParameter("memberId", memberId)
                        .setParameter("couponId", couponId)
                        .setParameter("now", now)
                        .executeUpdate();
        if (changed != 1) {
            throw new BusinessException(ErrorCode.CONFLICT, "쿠폰을 예약할 수 없습니다. 주문서를 다시 확인해 주세요.");
        }
    }

    public void confirm(String memberId, String couponId) {
        transition(memberId, couponId, "USED");
    }

    public void confirmForOrder(String memberId, String couponId, long groupId) {
        if (couponId == null) return;
        if (entities.createQuery(
                                """
                                update IssuedCoupon set status = 'USED', usedPaymentGroupId = :groupId
                                where memberId = :memberId and couponId = :couponId and status = 'RESERVED'
                                """)
                        .setParameter("groupId", groupId)
                        .setParameter("memberId", memberId)
                        .setParameter("couponId", couponId)
                        .executeUpdate()
                != 1) throw new IllegalStateException("예약된 쿠폰의 상태가 일치하지 않습니다.");
    }

    public void restoreForOrder(String memberId, String couponId, long groupId) {
        if (couponId == null) return;
        // 과거 환불 결과가 이미 다른 주문에서 재사용한 쿠폰을 다시 풀지 못하게 한다.
        entities.createQuery(
                        """
                        update IssuedCoupon set status = 'AVAILABLE', usedPaymentGroupId = null
                        where memberId = :memberId and couponId = :couponId and status = 'USED' and usedPaymentGroupId = :groupId
                        """)
                .setParameter("memberId", memberId)
                .setParameter("couponId", couponId)
                .setParameter("groupId", groupId)
                .executeUpdate();
    }

    public void release(String memberId, String couponId) {
        transition(memberId, couponId, "AVAILABLE");
    }

    private void transition(String memberId, String couponId, String nextStatus) {
        if (couponId == null) {
            return;
        }
        int changed =
                entities.createQuery(
                                """
            update IssuedCoupon set status = :nextStatus
            where memberId = :memberId and couponId = :couponId and status = 'RESERVED'
            """)
                        .setParameter("nextStatus", nextStatus)
                        .setParameter("memberId", memberId)
                        .setParameter("couponId", couponId)
                        .executeUpdate();
        if (changed != 1) {
            throw new IllegalStateException("예약된 쿠폰의 상태가 일치하지 않습니다.");
        }
    }
}
