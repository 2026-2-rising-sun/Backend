package com.shoppinglive.commercecore.sku.service;

import com.shoppinglive.commercecore.sales.exception.SalesNotFoundException;
import com.shoppinglive.commercecore.sku.dto.SkuView;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.entity.SkuSaleStatus;
import com.shoppinglive.commercecore.sku.event.SkuEventTracker;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SkuService {
    private final SkuRepository repository;
    private final SkuEventTracker events;

    public SkuService(SkuRepository repository, SkuEventTracker events) {
        this.repository = repository;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<SkuView> findBySkuIds(Collection<Long> skuIds) {
        return repository.findBySkuIdInOrderBySkuIdAsc(sortedIds(skuIds));
    }

    @Transactional(readOnly = true)
    public List<SkuView> findByProductId(Long productId) {
        requireId(productId);
        return repository.findByProductIdInOrderByProductIdAscSkuIdAsc(List.of(productId));
    }

    @Transactional(readOnly = true)
    public List<SkuView> findByProductIds(Collection<Long> productIds) {
        return repository.findByProductIdInOrderByProductIdAscSkuIdAsc(sortedIds(productIds));
    }

    /** 호출자가 Product를 ID순 공유 잠금·검증한 뒤 SKU를 ID순으로 잠근다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<SkuView> lockForOrder(Collection<Long> skuIds) {
        List<Long> sortedSkuIds = sortedIds(skuIds);
        var lockedSkus = repository.lockInIdOrder(sortedSkuIds);
        List<SkuView> views = lockedSkus.stream().map(SkuView::from).toList();
        if (views.size() != sortedSkuIds.size())
            throw new SalesNotFoundException("요청한 SKU를 모두 찾을 수 없습니다.");
        return views;
    }

    /** Product 존재·소유·미삭제 확인과 같은 트랜잭션으로 호출하는 내부 생성 포트다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public SkuView create(Long productId, long price, int initialAvailable, String productName) {
        requireId(productId);
        return register(Sku.create(productId, price, initialAvailable, productName));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public SkuView createOnSale(
            Long productId, long price, int available, String productName, String optionLabel) {
        requireId(productId);
        return register(Sku.createOnSale(productId, price, available, productName, optionLabel));
    }

    private SkuView register(Sku sku) {
        repository.save(sku);
        events.registered(sku.getSkuId());
        return SkuView.from(sku);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public SkuView changePrice(Long skuId, long price) {
        Sku sku = lockSkuForChange(skuId);
        boolean priceChanged = sku.changePrice(price);
        if (priceChanged) {
            events.recordMetadataChange(skuId);
        }
        return SkuView.from(sku);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public SkuView changeSaleStatus(Long skuId, SkuSaleStatus status) {
        Sku sku = lockSkuForChange(skuId);
        boolean saleStatusChanged = sku.changeSaleStatus(status);
        if (saleStatusChanged) {
            events.recordMetadataChange(skuId);
        }
        return SkuView.from(sku);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public SkuView adjustAvailable(Long skuId, int delta) {
        Sku sku = lockSkuForChange(skuId);
        sku.adjustAvailable(delta);
        return SkuView.from(sku);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void reserve(Long skuId, int quantity) {
        lockSkuForChange(skuId).reserve(quantity);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void consume(Long skuId, int quantity) {
        lockSkuForChange(skuId).consume(quantity);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void release(Long skuId, int quantity) {
        lockSkuForChange(skuId).release(quantity);
    }

    /** 호출 트랜잭션이 예약을 해제할 때까지 SKU 행을 잠근다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockAndCheckReleaseQuantity(Long skuId, long quantity) {
        return lockSkuForChange(skuId).canRelease(quantity);
    }

    /** Order가 판매된 항목에 환불 성공을 처음 적용할 때 호출한다. 만료 후 보상 환불은 제외한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restock(Long skuId, int quantity) {
        lockSkuForChange(skuId).restock(quantity);
    }

    private Sku lockSkuForChange(Long skuId) {
        requireId(skuId);
        return events.lockAndTrack(skuId);
    }

    private static List<Long> sortedIds(Collection<Long> ids) {
        Objects.requireNonNull(ids, "skuIds는 필수입니다.");
        ids.forEach(SkuService::requireId);
        return ids.stream().distinct().sorted().toList();
    }

    private static void requireId(Long id) {
        if (id == null || id <= 0) throw new IllegalArgumentException("ID는 양수여야 합니다.");
    }
}
