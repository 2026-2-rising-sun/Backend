package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.coupon.entity.CouponOffer;
import com.shoppinglive.commercecore.coupon.entity.IssuedCoupon;
import com.shoppinglive.commercecore.coupon.event.CouponDisplayEventPublisher;
import com.shoppinglive.commercecore.coupon.event.CouponDisplayEventPublisher.Type;
import com.shoppinglive.commercecore.coupon.exception.CouponNotEligibleException;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import jakarta.persistence.*;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class CouponClaimService {
    public record MemberCoupon(
            String id,
            String couponId,
            String name,
            long fixedDiscount,
            String status,
            Instant claimedAt,
            Instant expiresAt) {}

    public record Claim(MemberCoupon coupon, boolean created) {}

    public record AvailableCoupon(
            String id,
            String name,
            long fixedDiscount,
            int remaining,
            Instant endsAt,
            Instant expiresAt) {}

    private final CouponDisplayEventPublisher events;
    private final EntityManager entities;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final CouponHoldout holdout;

    @org.springframework.beans.factory.annotation.Autowired
    public CouponClaimService(
            EntityManager entities,
            PlatformTransactionManager manager,
            CouponDisplayEventPublisher events,
            CouponHoldout holdout) {
        this(entities, manager, Clock.systemUTC(), events, holdout);
    }

    public CouponClaimService(
            EntityManager entities,
            PlatformTransactionManager manager,
            CouponDisplayEventPublisher events) {
        this(entities, manager, Clock.systemUTC(), events, CouponHoldout.disabled());
    }

    public CouponClaimService(
            EntityManager entities,
            PlatformTransactionManager manager,
            Clock clock,
            CouponDisplayEventPublisher events) {
        this(entities, manager, clock, events, CouponHoldout.disabled());
    }

    private CouponClaimService(
            EntityManager entities,
            PlatformTransactionManager manager,
            Clock clock,
            CouponDisplayEventPublisher events,
            CouponHoldout holdout) {
        this.events = events;
        this.entities = entities;
        this.transaction = new TransactionTemplate(manager);
        this.clock = clock;
        this.holdout = holdout;
    }

    /** 비교군 회원은 쿠폰 존재 여부나 이전 수령과 관계없이 거절한다 (ADR 0484). */
    public Claim claim(String member, String couponId) {
        if (holdout.contains(member)) {
            throw new CouponNotEligibleException();
        }
        return transaction.execute(
                status -> {
                    var offer =
                            entities.find(
                                    CouponOffer.class, couponId, LockModeType.PESSIMISTIC_WRITE);
                    if (offer == null) {
                        throw new BusinessException(ErrorCode.NOT_FOUND, "쿠폰을 찾을 수 없습니다.");
                    }
                    var existingClaims = owned(member, couponId);
                    if (!existingClaims.isEmpty()) {
                        return new Claim(existingClaims.getFirst(), false);
                    }
                    Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
                    boolean becameSoldOut = offer.issueAndCheckSoldOut(now);
                    entities.persist(
                            new IssuedCoupon(UUID.randomUUID().toString(), couponId, member, now));
                    if (becameSoldOut) {
                        events.publish(Type.CouponSoldOut, couponId);
                    }
                    MemberCoupon issuedCoupon = owned(member, couponId).getFirst();
                    events.issued(member, issuedCoupon);
                    return new Claim(issuedCoupon, true);
                });
    }

    /** 비교군 회원에게는 받을 수 있는 쿠폰이 없으므로 빈 목록이다 (ADR 0484). */
    public List<AvailableCoupon> available(String member, int page, int size) {
        validatePageRequest(page, size);
        if (holdout.contains(member)) {
            return List.of();
        }
        return entities.createQuery(
                        """
             select new com.shoppinglive.commercecore.coupon.service.CouponClaimService$AvailableCoupon(
                 c.id, c.name, c.fixedDiscount, c.issuanceLimit - c.issuedCount, c.endsAt, c.expiresAt)
             from CouponOffer c
             where c.startsAt <= :now and c.endsAt > :now and c.expiresAt > :now
               and c.issuedCount < c.issuanceLimit
             and not exists(select 1 from IssuedCoupon m where m.couponId=c.id and m.memberId=:member)
             order by c.endsAt,c.id
             """,
                        AvailableCoupon.class)
                .setParameter("now", clock.instant())
                .setParameter("member", member)
                .setFirstResult(page * size)
                .setMaxResults(size)
                .getResultList();
    }

    private TypedQuery<MemberCoupon> claims(String conditions, String member) {
        return entities.createQuery(
                        """
            select new com.shoppinglive.commercecore.coupon.service.CouponClaimService$MemberCoupon(
                m.id, m.couponId, c.name, c.fixedDiscount,
                case when m.status = 'AVAILABLE' and c.expiresAt <= :now then 'EXPIRED' else m.status end,
                m.claimedAt, c.expiresAt)
            from IssuedCoupon m join CouponOffer c on c.id = m.couponId
            where m.memberId = :member
            """
                                + conditions,
                        MemberCoupon.class)
                .setParameter("member", member)
                .setParameter("now", clock.instant());
    }

    public List<MemberCoupon> list(String member, int page, int size) {
        validatePageRequest(page, size);
        return claims("order by m.claimedAt desc,m.id", member)
                .setFirstResult(page * size)
                .setMaxResults(size)
                .getResultList();
    }

    private List<MemberCoupon> owned(String member, String couponId) {
        return claims("and m.couponId=:id", member).setParameter("id", couponId).getResultList();
    }

    private static void validatePageRequest(int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "페이지 범위를 확인해 주세요.");
        }
    }
}
