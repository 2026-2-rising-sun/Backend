package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.coupon.dto.RegisterCouponRequest;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.entity.CouponTarget;
import com.shoppinglive.commercecore.coupon.exception.InvalidCouponException;
import com.shoppinglive.commercecore.coupon.repository.CouponDefinitionRepository;
import com.shoppinglive.commercecore.coupon.repository.CouponTargetRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashSet;

@Service
@RequiredArgsConstructor
public class CouponRegistrationService {
    private final SkuService skus;
    private final CouponDefinitionRepository definitions;
    private final CouponTargetRepository targets;

    @Transactional
    public String registerCoupon(String sellerId, RegisterCouponRequest request) {
        var definition = new CouponDefinition(sellerId, request, Instant.now());
        var skuIds = request.skuIds();
        if (skuIds.isEmpty() || new HashSet<>(skuIds).size() != skuIds.size()) {
            throw new InvalidCouponException("대상 SKU를 중복 없이 지정해 주세요.");
        }
        for (long skuId : skuIds) {
            if (skus.getSellerSku(skuId, sellerId).saleEnded()) {
                throw new InvalidCouponException("판매 종료된 SKU에는 쿠폰을 등록할 수 없습니다.");
            }
        }
        definitions.save(definition);
        String couponId = definition.getCouponId();
        targets.saveAll(skuIds.stream().map(id -> new CouponTarget(couponId, id)).toList());
        return couponId;
    }
}
