package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.coupon.dto.CouponItemDiscount;
import com.shoppinglive.commercecore.coupon.dto.CouponItemSelection;
import com.shoppinglive.commercecore.coupon.entity.*;
import com.shoppinglive.commercecore.coupon.exception.InvalidCouponException;
import com.shoppinglive.commercecore.coupon.repository.*;
import java.time.Instant;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.util.Assert;

@Service
@RequiredArgsConstructor
public class CouponRedemptionService {
    private final MemberCouponRepository memberCouponRepository;
    private final CouponDefinitionRepository couponDefinitionRepository;
    private final CouponTargetRepository couponTargetRepository;

    /** 주문과 쿠폰이 같은 시각으로 기한을 판단하도록 호출자의 시각을 받는다. 예약하지 않는다. */
    @Transactional(readOnly = true)
    public List<CouponItemDiscount> preview(
            UUID memberId, List<CouponItemSelection> items, Instant now) {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");
        return applySelections(memberId, items, false, now);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<CouponItemDiscount> reserve(
            UUID memberId, List<CouponItemSelection> items, Instant now) {
        return applySelections(memberId, items, true, now);
    }

    /** 발급 쿠폰 ID별 쿠폰 ID를 반환한다. 나중에 잠그고 읽을 상태가 이전 값으로 남지 않도록 엔티티를 읽지 않는다. */
    @Transactional(readOnly = true)
    public Map<String, String> getCouponIds(List<String> memberCouponIds) {
        return memberCouponRepository.findCouponIds(memberCouponIds).stream()
                .collect(
                        Collectors.toMap(
                                MemberCouponRepository.IssuedCouponId::getId,
                                MemberCouponRepository.IssuedCouponId::getCouponId));
    }

    private List<CouponItemDiscount> applySelections(
            UUID memberId, List<CouponItemSelection> items, boolean reserve, Instant now) {
        var selectedCouponIds = new TreeSet<String>();
        var itemIds = new HashSet<Long>();
        for (var item : items) {
            if (!itemIds.add(item.itemId()) || item.quantity() <= 0 || item.unitPrice() <= 0) {
                throw new InvalidCouponException("품목 번호, 수량과 단가를 확인해 주세요.");
            }
            if (item.memberCouponId() != null && !selectedCouponIds.add(item.memberCouponId())) {
                throw new InvalidCouponException("같은 발급 쿠폰을 두 품목에 적용할 수 없습니다.");
            }
        }
        // 같은 쿠폰들을 서로 다른 품목 순서로 요청해도 잠금 순서를 유지한다.
        var couponsById = new HashMap<String, MemberCoupon>();
        for (String id : selectedCouponIds) {
            var owned =
                    reserve
                            ? memberCouponRepository.findLockedByIdAndMemberId(id, memberId)
                            : memberCouponRepository.findByIdAndMemberId(id, memberId);
            couponsById.put(id, owned.orElseThrow(CouponRedemptionService::missingCoupon));
        }
        var result = new ArrayList<CouponItemDiscount>();
        for (var item : items) {
            long discount = 0;
            if (item.memberCouponId() != null) {
                var coupon = couponsById.get(item.memberCouponId());
                coupon.requireAvailable();
                var key = new CouponTarget.Key(coupon.getCouponId(), item.skuId());
                if (!couponTargetRepository.existsById(key)) {
                    throw new InvalidCouponException("쿠폰 적용 대상 SKU가 아닙니다.");
                }
                var definition =
                        couponDefinitionRepository
                                .findById(coupon.getCouponId())
                                .orElseThrow(CouponRedemptionService::missingCoupon);
                discount = definition.discountFor(item.unitPrice(), item.quantity(), now);
                if (reserve) {
                    coupon.reserve(now);
                }
            }
            result.add(new CouponItemDiscount(item.itemId(), item.memberCouponId(), discount));
        }
        return List.copyOf(result);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void confirmUse(UUID memberId, List<String> memberCouponIds) {
        changeLinkedCoupons(memberId, memberCouponIds, MemberCoupon::confirmUse);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void release(UUID memberId, List<String> memberCouponIds) {
        changeLinkedCoupons(memberId, memberCouponIds, MemberCoupon::release);
    }

    private void changeLinkedCoupons(
            UUID memberId, List<String> ids, BiConsumer<MemberCoupon, Instant> change) {
        var sortedCouponIds = new TreeSet<>(ids);
        if (sortedCouponIds.size() != ids.size()) {
            throw new InvalidCouponException("발급 쿠폰이 중복되었습니다.");
        }
        Instant now = Instant.now();
        for (String id : sortedCouponIds) {
            var coupon =
                    memberCouponRepository
                            .findLockedByIdAndMemberId(id, memberId)
                            .orElseThrow(CouponRedemptionService::missingCoupon);
            change.accept(coupon, now);
        }
    }

    private static InvalidCouponException missingCoupon() {
        return new InvalidCouponException("적용할 쿠폰을 찾을 수 없습니다.");
    }

    /** 전량 환불된 품목을 잠근 호출자가 현재 연결된 쿠폰만 전달하고 같은 트랜잭션에서 연결을 해제한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restore(UUID memberId, List<String> memberCouponIds) {
        changeLinkedCoupons(memberId, memberCouponIds, MemberCoupon::restore);
    }
}
