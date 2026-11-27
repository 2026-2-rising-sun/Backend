package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.entity.CouponOffer;
import com.shoppinglive.commercecore.coupon.event.CouponDisplayEventPublisher;
import com.shoppinglive.commercecore.coupon.event.CouponDisplayEventPublisher.Type;
import com.shoppinglive.commercecore.product.service.ProductLookup;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class CouponCreationService {
    private final CouponDisplayEventPublisher events;
    private final EntityManager entities;
    private final ProductLookup productLookup;
    private final TransactionTemplate transaction;

    public CouponCreationService(
            EntityManager entities,
            ProductLookup productLookup,
            PlatformTransactionManager manager,
            CouponDisplayEventPublisher events) {
        this.events = events;
        this.entities = entities;
        this.productLookup = productLookup;
        this.transaction = new TransactionTemplate(manager);
    }

    public CouponDefinition create(
            String sellerId,
            String name,
            long discount,
            int limit,
            Instant start,
            Instant end,
            Instant expiration,
            List<Long> products) {
        CouponDefinition coupon =
                CouponDefinition.create(
                        sellerId, name, discount, limit, start, end, expiration, products);
        CouponTargets.requireOwnership(
                productLookup, sellerId, products, "본인 소유 상품만 쿠폰 대상으로 지정할 수 있습니다.");
        return transaction.execute(
                status -> {
                    entities.persist(new CouponOffer(coupon));
                    events.publish(Type.CouponCreated, coupon.id());
                    return coupon;
                });
    }
}
