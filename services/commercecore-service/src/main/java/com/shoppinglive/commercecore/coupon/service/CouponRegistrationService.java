package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.coupon.dto.RegisterCouponRequest;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.entity.CouponTarget;
import com.shoppinglive.commercecore.coupon.event.CouponInfoOutbox;
import com.shoppinglive.commercecore.coupon.exception.InvalidCouponException;
import com.shoppinglive.commercecore.coupon.repository.CouponDefinitionRepository;
import com.shoppinglive.commercecore.coupon.repository.CouponTargetRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.time.Instant;
import java.util.HashSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CouponRegistrationService {
    private final SkuService skuService;
    private final CouponDefinitionRepository couponDefinitionRepository;
    private final CouponTargetRepository couponTargetRepository;
    private final CouponInfoOutbox couponInfoOutbox;

    @Transactional
    public String registerCoupon(UUID sellerId, RegisterCouponRequest request) {
        var definition = new CouponDefinition(sellerId, request, Instant.now());
        var skuIds = request.skuIds();
        if (new HashSet<>(skuIds).size() != skuIds.size()) {
            throw new InvalidCouponException("대상 SKU를 중복 없이 지정해 주세요.");
        }
        for (long skuId : skuIds) {
            if (skuService.getSellerSku(skuId, sellerId).saleEnded()) {
                throw new InvalidCouponException("판매 종료된 SKU에는 쿠폰을 등록할 수 없습니다.");
            }
        }
        couponDefinitionRepository.save(definition);
        String couponId = definition.getCouponId();
        couponTargetRepository.saveAll(
                skuIds.stream().map(id -> new CouponTarget(couponId, id)).toList());
        couponInfoOutbox.recordCreated(definition);
        return couponId;
    }
}
