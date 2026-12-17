package com.shoppinglive.catalog.product.service;

import com.shoppinglive.catalog.client.commercecore.CoreSkuClient;
import com.shoppinglive.catalog.client.commercecore.CoreSkuRequestException;
import com.shoppinglive.catalog.product.repository.ManagedProductRepository;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 판매자의 가격·재고 변경을 원본을 가진 Core에 전달한다. Core를 호출하는 동안에는 DB 트랜잭션을 열지 않는다. */
@Service
public class SellerSkuService {
    private static final Logger log = LoggerFactory.getLogger(SellerSkuService.class);

    private final ManagedProductRepository products;
    private final CoreSkuClient core;
    private final TransactionTemplate transactions;

    public SellerSkuService(
            ManagedProductRepository products,
            CoreSkuClient core,
            PlatformTransactionManager transactionManager) {
        this.products = products;
        this.core = core;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** Core를 먼저 바꾼다. 그 뒤 Catalog 저장에 실패하면 같은 가격으로 다시 요청해 맞춘다. */
    public void changePrice(String sellerId, long productId, long skuId, long price) {
        requireEditableSku(sellerId, productId, skuId);
        try {
            core.changePrice(skuId, sellerId, price);
        } catch (CoreSkuRequestException failure) {
            throw toBusinessException(failure, skuId, "가격 변경 결과를 확인하지 못했습니다. 같은 가격으로 다시 시도해 주세요.");
        }
        transactions.executeWithoutResult(
                status -> {
                    products.lock(productId);
                    products.updatePrice(productId, skuId, price);
                });
    }

    /** 같은 요청을 다시 보내면 두 번 적용되므로 실패해도 재시도하지 않는다. 화면의 재고는 Core의 이벤트를 받아 바꾼다. */
    public void adjustStock(String sellerId, long productId, long skuId, int quantityDelta) {
        requireEditableSku(sellerId, productId, skuId);
        try {
            core.adjustStock(skuId, sellerId, quantityDelta);
        } catch (CoreSkuRequestException failure) {
            throw toBusinessException(
                    failure,
                    skuId,
                    "재고가 변경됐는지 확인하지 못했습니다. 다시 요청하면 두 번 적용될 수 있으니 현재 재고를 먼저 확인해 주세요.");
        }
    }

    private void requireEditableSku(String sellerId, long productId, long skuId) {
        ProductEditService.requireEditable(
                products.find(productId).orElse(null), sellerId, productId);
        boolean registered =
                products.findCoreSynced(productId, skuId).orElseThrow(() -> notFound(skuId));
        if (!registered) {
            throw new BusinessException(
                    ErrorCode.CONFLICT, "상품을 등록하는 중이라 아직 바꿀 수 없습니다. 잠시 후 다시 시도해 주세요.");
        }
    }

    /** Core가 거절한 것이 분명하지 않으면 적용됐을 수도 있으므로 결과를 모른다고 안내한다. */
    private static BusinessException toBusinessException(
            CoreSkuRequestException failure, long skuId, String unknownResultMessage) {
        return switch (failure.status()) {
            case 400 ->
                    new BusinessException(
                            ErrorCode.INVALID_REQUEST, "입력한 값을 적용할 수 없습니다. 재고는 0보다 작아질 수 없습니다.");
            case 404 -> notFound(skuId);
            case 409 -> new BusinessException(ErrorCode.CONFLICT, "다른 판매자의 SKU입니다.");
            default -> {
                log.error("Core 가격·재고 변경 결과를 알 수 없음: SKU={}", skuId, failure);
                yield new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, unknownResultMessage);
            }
        };
    }

    private static BusinessException notFound(long skuId) {
        return new BusinessException(ErrorCode.NOT_FOUND, "SKU를 찾을 수 없습니다: " + skuId);
    }
}
