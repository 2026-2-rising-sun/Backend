package com.shoppinglive.commercecore.sku.service;

import com.shoppinglive.commercecore.sku.dto.SellerSkuView;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.event.SkuSnapshotOutbox;
import com.shoppinglive.commercecore.sku.exception.SkuNotFoundException;
import com.shoppinglive.commercecore.sku.exception.SkuOwnershipConflictException;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SkuService {
    private final SkuRepository skuRepository;
    private final SkuSnapshotOutbox snapshotOutbox;

    @Transactional(readOnly = true)
    public void requireExistingSku(final long skuId) {
        if (!skuRepository.existsById(skuId)) {
            throw new SkuNotFoundException(skuId);
        }
    }

    /** 최초 저장이면 true, 동일 소속의 기존 SKU이면 false를 반환한다. */
    @Transactional
    public boolean registerSku(
            final long skuId,
            final long productId,
            final String sellerId,
            final long price,
            final int available) {
        final Sku sku = Sku.create(skuId, productId, sellerId, price, available);
        if (skuRepository.insertIfAbsent(sku) == 1) {
            return true;
        }

        final Sku existing = skuRepository.findById(skuId).orElseThrow();
        final boolean sameOwner =
                existing.getProductId() == productId && existing.getSellerId().equals(sellerId);
        if (!sameOwner) {
            throw new SkuOwnershipConflictException(skuId);
        }
        return false;
    }

    @Transactional(readOnly = true)
    public SellerSkuView getSellerSku(final long skuId, final String sellerId) {
        final Sku sku =
                skuRepository.findById(skuId).orElseThrow(() -> new SkuNotFoundException(skuId));
        verifySeller(sku, sellerId);
        return new SellerSkuView(
                sku.getSkuId(),
                sku.getProductId(),
                sku.getPrice(),
                sku.getAvailable(),
                sku.getReserved(),
                sku.isSaleEnded());
    }

    @Transactional
    public void changePrice(final long skuId, final String sellerId, final long newPrice) {
        final Sku sku = findSellerSkuForUpdate(skuId, sellerId);
        if (sku.changePrice(newPrice)) {
            snapshotOutbox.recordPriceChange(sku);
        }
    }

    @Transactional
    public void adjustAvailableStock(
            final long skuId, final String sellerId, final int quantityDelta) {
        findSellerSkuForUpdate(skuId, sellerId).adjustAvailableStock(quantityDelta);
    }

    @Transactional
    public void endSale(final long skuId, final String sellerId) {
        findSellerSkuForUpdate(skuId, sellerId).endSale();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void reserve(final long skuId, final int quantity) {
        reserveForOrder(skuId, quantity);
    }

    @Transactional(readOnly = true)
    public long getOrderProductId(final long skuId) {
        return skuRepository
                .findProductId(skuId)
                .orElseThrow(() -> new SkuNotFoundException(skuId));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long reserveForOrder(final long skuId, final int quantity) {
        final Sku sku = findSkuForUpdate(skuId);
        sku.reserve(quantity);
        return sku.getPrice();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void consume(final long skuId, final int quantity) {
        findSkuForUpdate(skuId).consume(quantity);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void release(final long skuId, final int quantity) {
        findSkuForUpdate(skuId).release(quantity);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void restock(final long skuId, final int quantity) {
        findSkuForUpdate(skuId).restock(quantity);
    }

    private Sku findSellerSkuForUpdate(final long skuId, final String sellerId) {
        final Sku sku = findSkuForUpdate(skuId);
        verifySeller(sku, sellerId);
        return sku;
    }

    private Sku findSkuForUpdate(final long skuId) {
        return skuRepository
                .findLockedBySkuId(skuId)
                .orElseThrow(() -> new SkuNotFoundException(skuId));
    }

    private void verifySeller(final Sku sku, final String sellerId) {
        if (!sku.getSellerId().equals(sellerId)) {
            throw new SkuOwnershipConflictException(sku.getSkuId());
        }
    }
}
