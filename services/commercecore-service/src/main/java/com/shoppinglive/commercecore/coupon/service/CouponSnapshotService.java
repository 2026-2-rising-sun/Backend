package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.coupon.dto.CouponDisplaySnapshot;
import com.shoppinglive.commercecore.coupon.dto.CouponSnapshotPage;
import com.shoppinglive.commercecore.coupon.entity.CouponOffer;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import jakarta.persistence.*;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CouponSnapshotService {
    private final EntityManager entities;

    public CouponSnapshotService(EntityManager entities) {
        this.entities = entities;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CouponSnapshotPage list(String afterId, int size) {
        if (size < 1 || size > 100) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "size는 1~100 범위여야 합니다.");
        }
        String cursor = "";
        if (afterId != null) {
            requireId(afterId);
            cursor = afterId;
        }
        var found =
                entities.createQuery(
                                "from CouponOffer c where c.endsAt>:now and c.id>:after order by c.id",
                                CouponOffer.class)
                        .setParameter("now", Instant.now())
                        .setParameter("after", cursor)
                        .setMaxResults(size + 1)
                        .getResultList();
        var items = found.stream().limit(size).map(CouponOffer::snapshot).toList();
        if (found.size() > size) {
            return new CouponSnapshotPage(items, items.getLast().couponId(), true);
        }
        return new CouponSnapshotPage(items, null, false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CouponDisplaySnapshot get(String id) {
        requireId(id);
        var offer = entities.find(CouponOffer.class, id);
        if (offer == null) throw new BusinessException(ErrorCode.NOT_FOUND, "쿠폰을 찾을 수 없습니다.");
        return offer.snapshot();
    }

    private static void requireId(String id) {
        if (id == null || id.isBlank() || id.length() > 36) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST, "쿠폰 ID는 비어 있지 않은 36자 이하 문자열이어야 합니다.");
        }
    }
}
