package com.shoppinglive.commercecore.sku.service;

import com.shoppinglive.commercecore.sku.dto.SellerSkuView;
import com.shoppinglive.commercecore.sku.dto.SkuInfo;
import com.shoppinglive.commercecore.sku.dto.SkuOwner;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.event.SkuSnapshotOutbox;
import com.shoppinglive.commercecore.sku.exception.SkuNotFoundException;
import com.shoppinglive.commercecore.sku.exception.SkuOwnershipConflictException;
import com.shoppinglive.commercecore.sku.exception.SkuSaleEndedException;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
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
            final UUID sellerId,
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
    public SellerSkuView getSellerSku(final long skuId, final UUID sellerId) {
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
    public void changePrice(final long skuId, final UUID sellerId, final long newPrice) {
        final Sku sku = findSellerSkuForUpdate(skuId, sellerId);
        if (sku.changePrice(newPrice)) {
            snapshotOutbox.recordPriceChange(sku);
        }
    }

    @Transactional
    public void adjustAvailableStock(
            final long skuId, final UUID sellerId, final int quantityDelta) {
        findSellerSkuForUpdate(skuId, sellerId).adjustAvailableStock(quantityDelta);
    }

    @Transactional
    public void endSale(final long skuId, final UUID sellerId) {
        findSellerSkuForUpdate(skuId, sellerId).endSale();
    }

    /** SKU ID별 상품 ID를 반환한다. 없는 SKU가 하나라도 있으면 거절한다. */
    @Transactional(readOnly = true)
    public Map<Long, Long> getProductIds(final List<Long> skuIds) {
        final Map<Long, Long> productIdsBySkuId =
                skuRepository.findAllById(skuIds).stream()
                        .collect(Collectors.toMap(Sku::getSkuId, Sku::getProductId));
        for (final long skuId : skuIds) {
            if (!productIdsBySkuId.containsKey(skuId)) {
                throw new SkuNotFoundException(skuId);
            }
        }
        return productIdsBySkuId;
    }

    @Transactional(readOnly = true)
    public Map<Long, SkuInfo> getSkuInfos(List<Long> skuIds) {
        return skuRepository.findAllById(skuIds).stream()
                .collect(Collectors.toMap(Sku::getSkuId, SkuInfo::from));
    }

    /** 예약하지 않고 현재 판매가를 조회한다. 판매가 종료됐으면 주문할 수 없으므로 거절한다. */
    @Transactional(readOnly = true)
    public long getOrderPrice(final long skuId) {
        final Sku sku =
                skuRepository.findById(skuId).orElseThrow(() -> new SkuNotFoundException(skuId));
        if (sku.isSaleEnded()) {
            throw new SkuSaleEndedException(skuId);
        }
        return sku.getPrice();
    }

    @Transactional(readOnly = true)
    public Map<Long, UUID> getSellerIds(final List<Long> skuIds) {
        return skuRepository.findAllById(skuIds).stream()
                .collect(Collectors.toMap(Sku::getSkuId, Sku::getSellerId));
    }

    /** 나중에 잠그고 읽을 재고가 이전 값으로 남지 않도록 SKU 엔티티를 읽지 않는다. */
    @Transactional(readOnly = true)
    public Map<Long, SkuOwner> getOwners(final List<Long> skuIds) {
        return skuRepository.findOwners(skuIds).stream()
                .collect(Collectors.toMap(SkuOwner::skuId, Function.identity()));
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

    private Sku findSellerSkuForUpdate(final long skuId, final UUID sellerId) {
        final Sku sku = findSkuForUpdate(skuId);
        verifySeller(sku, sellerId);
        return sku;
    }

    private Sku findSkuForUpdate(final long skuId) {
        return skuRepository
                .findLockedBySkuId(skuId)
                .orElseThrow(() -> new SkuNotFoundException(skuId));
    }

    private void verifySeller(final Sku sku, final UUID sellerId) {
        if (!sku.getSellerId().equals(sellerId)) {
            throw new SkuOwnershipConflictException(sku.getSkuId());
        }
    }
}
