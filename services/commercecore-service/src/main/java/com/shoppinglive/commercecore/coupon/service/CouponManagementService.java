package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.entity.CouponOffer;
import com.shoppinglive.commercecore.coupon.event.CouponDisplayEventPublisher;
import com.shoppinglive.commercecore.coupon.event.CouponDisplayEventPublisher.Type;
import com.shoppinglive.commercecore.product.service.ProductLookup;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import jakarta.persistence.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class CouponManagementService {
    public record Page(List<CouponDefinition> items, int page, int size, long totalElements) {}

    private final CouponDisplayEventPublisher events;
    private final EntityManager entities;
    private final ProductLookup productLookup;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readTransaction;

    public CouponManagementService(
            EntityManager entities,
            ProductLookup productLookup,
            PlatformTransactionManager manager,
            CouponDisplayEventPublisher events) {
        this.events = events;
        this.entities = entities;
        this.productLookup = productLookup;
        this.transaction = new TransactionTemplate(manager);
        this.readTransaction = new TransactionTemplate(manager);
        this.readTransaction.setReadOnly(true);
        this.readTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    public Page list(String seller, int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "페이지 범위를 확인해 주세요.");
        }
        return readTransaction.execute(
                status -> {
                    List<CouponDefinition> items =
                            entities
                                    .createQuery(
                                            "from CouponOffer c where c.sellerId=:seller order by c.createdAt desc,c.id",
                                            CouponOffer.class)
                                    .setParameter("seller", seller)
                                    .setFirstResult(page * size)
                                    .setMaxResults(size)
                                    .getResultList()
                                    .stream()
                                    .map(CouponOffer::definition)
                                    .toList();
                    long count =
                            entities.createQuery(
                                            "select count(c) from CouponOffer c where c.sellerId=:seller",
                                            Long.class)
                                    .setParameter("seller", seller)
                                    .getSingleResult();
                    return new Page(items, page, size, count);
                });
    }

    public CouponDefinition get(String seller, String id) {
        return readTransaction.execute(status -> owned(seller, id, LockModeType.NONE).definition());
    }

    public CouponDefinition update(
            String seller,
            String id,
            long expectedVersion,
            String name,
            long discount,
            int limit,
            Instant start,
            Instant end,
            Instant expiration,
            List<Long> products) {
        CouponDefinition.validate(name, discount, limit, start, end, expiration, products);
        Instant storedStart = start.truncatedTo(ChronoUnit.MICROS),
                storedEnd = end.truncatedTo(ChronoUnit.MICROS),
                storedExpiration = expiration.truncatedTo(ChronoUnit.MICROS);
        CouponDefinition.validate(
                name, discount, limit, storedStart, storedEnd, storedExpiration, products);
        CouponTargets.requireOwnership(productLookup, seller, products, "본인 상품만 지정할 수 있습니다.");
        return transaction.execute(
                status -> {
                    var offer = owned(seller, id, LockModeType.PESSIMISTIC_WRITE);
                    offer.revise(
                            expectedVersion,
                            name,
                            discount,
                            limit,
                            storedStart,
                            storedEnd,
                            storedExpiration,
                            products);
                    events.publish(Type.CouponUpdated, id);
                    return offer.definition();
                });
    }

    private CouponOffer owned(String seller, String id, LockModeType lock) {
        var offer = entities.find(CouponOffer.class, id, lock);
        if (offer == null) throw new BusinessException(ErrorCode.NOT_FOUND, "쿠폰을 찾을 수 없습니다.");
        offer.requireOwner(seller);
        return offer;
    }
}
