package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.coupon.dto.CouponDisplaySnapshot;
import com.shoppinglive.commercecore.coupon.dto.CouponSnapshotPage;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.entity.CouponTarget;
import com.shoppinglive.commercecore.coupon.exception.CouponNotFoundException;
import com.shoppinglive.commercecore.coupon.repository.CouponDefinitionRepository;
import com.shoppinglive.commercecore.coupon.repository.CouponTargetRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 쿠폰 대상은 SKU지만 Catalog는 상품 단위로 표시하므로 상품 ID로 바꿔 전달한다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CouponSnapshotService {
    private final CouponDefinitionRepository couponDefinitionRepository;
    private final CouponTargetRepository couponTargetRepository;
    private final SkuService skuService;

    /** 발급이 끝나지 않은 쿠폰을 ID 순서로 조회한다. 첫 페이지의 afterId는 빈 문자열이다. */
    public CouponSnapshotPage listSnapshots(String afterId, int size) {
        List<CouponDefinition> found =
                couponDefinitionRepository
                        .findByCouponIdGreaterThanAndEndsAtGreaterThanOrderByCouponId(
                                afterId, Instant.now(), Limit.of(size + 1));
        boolean hasNext = found.size() > size;
        List<CouponDisplaySnapshot> items = toSnapshots(hasNext ? found.subList(0, size) : found);
        return new CouponSnapshotPage(items, hasNext ? items.getLast().couponId() : null, hasNext);
    }

    public CouponDisplaySnapshot getSnapshot(String couponId) {
        return toSnapshot(
                couponDefinitionRepository
                        .findById(couponId)
                        .orElseThrow(() -> new CouponNotFoundException(couponId)));
    }

    public CouponDisplaySnapshot toSnapshot(CouponDefinition definition) {
        return toSnapshots(List.of(definition)).getFirst();
    }

    private List<CouponDisplaySnapshot> toSnapshots(List<CouponDefinition> definitions) {
        List<CouponTarget> targets =
                couponTargetRepository.findByCouponIdInOrderBySkuId(
                        definitions.stream().map(CouponDefinition::getCouponId).toList());
        Map<Long, Long> productIdsBySkuId =
                skuService.getProductIds(
                        targets.stream().map(CouponTarget::getSkuId).distinct().toList());
        Map<String, List<Long>> productIdsByCouponId =
                targets.stream()
                        .collect(
                                Collectors.groupingBy(
                                        CouponTarget::getCouponId,
                                        Collectors.mapping(
                                                target -> productIdsBySkuId.get(target.getSkuId()),
                                                Collectors.collectingAndThen(
                                                        Collectors.toList(),
                                                        ids ->
                                                                ids.stream()
                                                                        .distinct()
                                                                        .sorted()
                                                                        .toList()))));
        return definitions.stream()
                .map(
                        definition ->
                                CouponDisplaySnapshot.of(
                                        definition,
                                        productIdsByCouponId.get(definition.getCouponId())))
                .toList();
    }
}
