package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.coupon.dto.ClaimableCouponResponse;
import com.shoppinglive.commercecore.coupon.dto.MemberCouponResponse;
import com.shoppinglive.commercecore.coupon.dto.SellerCouponPageResponse;
import com.shoppinglive.commercecore.coupon.dto.SellerCouponResponse;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.entity.CouponTarget;
import com.shoppinglive.commercecore.coupon.entity.MemberCoupon;
import com.shoppinglive.commercecore.coupon.exception.CouponNotFoundException;
import com.shoppinglive.commercecore.coupon.exception.CouponOwnershipException;
import com.shoppinglive.commercecore.coupon.repository.CouponDefinitionRepository;
import com.shoppinglive.commercecore.coupon.repository.CouponTargetRepository;
import com.shoppinglive.commercecore.coupon.repository.MemberCouponRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CouponQueryService {
    private final CouponDefinitionRepository couponDefinitionRepository;
    private final CouponTargetRepository couponTargetRepository;
    private final MemberCouponRepository memberCouponRepository;

    /** 발급 중이고 수량이 남았으며 이 회원이 아직 받지 않은 쿠폰을 마감이 빠른 순서로 조회한다. */
    public List<ClaimableCouponResponse> listClaimableCoupons(UUID memberId, int page, int size) {
        return couponDefinitionRepository
                .findClaimable(memberId, Instant.now(), PageRequest.of(page, size))
                .stream()
                .map(ClaimableCouponResponse::from)
                .toList();
    }

    public List<MemberCouponResponse> listMemberCoupons(UUID memberId, int page, int size) {
        return toMemberCoupons(
                memberCouponRepository.findByMemberIdOrderByCreatedAtDescIdAsc(
                        memberId, PageRequest.of(page, size)));
    }

    public MemberCouponResponse getMemberCoupon(UUID memberId, String memberCouponId) {
        MemberCoupon coupon =
                memberCouponRepository
                        .findByIdAndMemberId(memberCouponId, memberId)
                        .orElseThrow(() -> new CouponNotFoundException(memberCouponId));
        return toMemberCoupons(List.of(coupon)).getFirst();
    }

    public SellerCouponPageResponse listSellerCoupons(UUID sellerId, int page, int size) {
        Page<CouponDefinition> definitions =
                couponDefinitionRepository.findBySellerIdOrderByCreatedAtDescCouponIdAsc(
                        sellerId, PageRequest.of(page, size));
        Map<String, List<Long>> skuIdsByCouponId =
                findSkuIds(definitions.map(CouponDefinition::getCouponId).getContent());
        return new SellerCouponPageResponse(
                definitions
                        .map(
                                definition ->
                                        SellerCouponResponse.of(
                                                definition,
                                                skuIdsByCouponId.get(definition.getCouponId())))
                        .getContent(),
                page,
                size,
                definitions.getTotalElements());
    }

    public SellerCouponResponse getSellerCoupon(UUID sellerId, String couponId) {
        CouponDefinition definition =
                couponDefinitionRepository
                        .findById(couponId)
                        .orElseThrow(() -> new CouponNotFoundException(couponId));
        if (!definition.getSellerId().equals(sellerId)) {
            throw new CouponOwnershipException(couponId);
        }
        return SellerCouponResponse.of(definition, findSkuIds(List.of(couponId)).get(couponId));
    }

    private List<MemberCouponResponse> toMemberCoupons(List<MemberCoupon> coupons) {
        List<String> couponIds = coupons.stream().map(MemberCoupon::getCouponId).toList();
        Map<String, CouponDefinition> definitionsById =
                couponDefinitionRepository.findAllById(couponIds).stream()
                        .collect(
                                Collectors.toMap(
                                        CouponDefinition::getCouponId, Function.identity()));
        Map<String, List<Long>> skuIdsByCouponId = findSkuIds(couponIds);
        Instant now = Instant.now();
        return coupons.stream()
                .map(
                        coupon ->
                                MemberCouponResponse.of(
                                        coupon,
                                        definitionsById.get(coupon.getCouponId()),
                                        skuIdsByCouponId.get(coupon.getCouponId()),
                                        now))
                .toList();
    }

    private Map<String, List<Long>> findSkuIds(List<String> couponIds) {
        return couponTargetRepository.findByCouponIdInOrderBySkuId(couponIds).stream()
                .collect(
                        Collectors.groupingBy(
                                CouponTarget::getCouponId,
                                Collectors.mapping(CouponTarget::getSkuId, Collectors.toList())));
    }
}
