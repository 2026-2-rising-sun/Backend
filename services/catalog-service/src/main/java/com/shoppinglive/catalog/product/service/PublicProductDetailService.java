package com.shoppinglive.catalog.product.service;

import com.shoppinglive.catalog.client.commercecore.SalesDisplayStatus;
import com.shoppinglive.catalog.client.commercecore.SalesInfo;
import com.shoppinglive.catalog.client.commercecore.SalesInfoClient;
import com.shoppinglive.catalog.client.commercecore.SalesInfoUnavailableException;
import com.shoppinglive.catalog.image.ProductImageStorage;
import com.shoppinglive.catalog.product.dto.PublicProductDetail;
import com.shoppinglive.catalog.product.entity.ManagedProduct;
import com.shoppinglive.catalog.product.entity.Product;
import com.shoppinglive.catalog.product.entity.PurchaseCheck;
import com.shoppinglive.catalog.product.repository.ManagedProductRepository;
import com.shoppinglive.catalog.product.repository.ProductRepository;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import org.springframework.stereotype.Service;

/**
 * 사용자용 공개 상품 상세. Catalog에 등록한 상품은 상품 테이블을, 이전 Core 상품은 판매 사본을 함께 읽는다.
 *
 * <p>목록·직접 URL·방송 어디서 들어와도 같은 상품 id 로 이 조회를 거쳐 같은 결과를 본다. 읽기 전용이며 재고를 차감·예약하지 않는다.
 */
@Service
public class PublicProductDetailService {

    private final ProductRepository productRepository;
    private final SalesInfoClient salesInfoClient;
    private final ManagedProductRepository managedProducts;
    private final ProductImageStorage images;

    public PublicProductDetailService(
            ProductRepository productRepository,
            SalesInfoClient salesInfoClient,
            ManagedProductRepository managedProducts,
            ProductImageStorage images) {
        this.productRepository = productRepository;
        this.salesInfoClient = salesInfoClient;
        this.managedProducts = managedProducts;
        this.images = images;
    }

    /**
     * 상품이 없을 때와 판매정보가 없거나 비공개(READY·PRIVATE)일 때 같은 404 를 준다. 응답을 나누면 비공개 상품의 존재가 드러나기 때문이다.
     *
     * @throws BusinessException NOT_FOUND — 없거나 공개 대상이 아님
     * @throws SalesInfoUnavailableException 판매정보 조회 실패 (503, 구매를 막고 재시도 안내)
     */
    public PublicProductDetail getDetail(Long productId) {
        return managedProducts
                .find(productId)
                .map(this::managedDetail)
                .orElseGet(() -> replicaDetail(productId));
    }

    /** 이름·사진·버전은 상품 한 행을 한 번에 읽은 값이라 서로 다른 버전이 섞이지 않는다. */
    private PublicProductDetail managedDetail(ManagedProduct product) {
        if (product.deleted() || !product.status().displayStatus().isPubliclyVisible()) {
            throw notFound(product.productId());
        }
        return PublicProductDetail.of(
                product,
                images.urlOf(product.imageKey()),
                managedProducts.findSkus(product.productId()));
    }

    private PublicProductDetail replicaDetail(Long productId) {
        Product product =
                productRepository
                        .findById(productId)
                        .filter(p -> p.getDeletedAt() == null)
                        .orElseThrow(() -> notFound(productId));
        if (product.getInitialSkuCount() != null && product.getInitialSkuCount() > 1)
            throw new SalesInfoUnavailableException("다중 SKU 상품은 기존 단일 판매 상세로 조회할 수 없습니다.");
        SalesInfo salesInfo = salesInfoClient.findByProductId(productId).orElse(null);
        SalesDisplayStatus status = SalesDisplayStatus.from(salesInfo);
        if (!status.isPubliclyVisible()) {
            throw notFound(productId);
        }
        return PublicProductDetail.of(product, salesInfo, status);
    }

    /**
     * 주문 화면으로 넘어가기 전 수량 사전 확인. 부작용이 없고 재고를 예약·차감하지 않는다. 최종 가격·재고 검증은 주문 생성 시 Commerce 가 하므로, 여기서
     * 통과해도 주문이 실패할 수 있다. 공개 여부 규칙은 {@link #getDetail(Long)} 과 같다 (404/503).
     *
     * @param quantity 1 이상 (형식 검증은 호출 측 책임)
     */
    public PurchaseCheck checkPurchase(Long productId, int quantity) {
        return PurchaseCheck.of(getDetail(productId), quantity);
    }

    private static BusinessException notFound(Long productId) {
        return new BusinessException(ErrorCode.NOT_FOUND, "상품을 찾을 수 없습니다: " + productId);
    }
}
