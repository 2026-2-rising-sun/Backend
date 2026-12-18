package com.shoppinglive.catalog.product.service;

import com.shoppinglive.catalog.image.ProductImageStorage;
import com.shoppinglive.catalog.product.dto.SellerProductResponse;
import com.shoppinglive.catalog.product.dto.UpdateProductRequest;
import com.shoppinglive.catalog.product.entity.ManagedProduct;
import com.shoppinglive.catalog.product.repository.ManagedProductRepository;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ProductEditService {
    private final ManagedProductRepository products;
    private final ProductImageStorage images;
    private final CoreSkuSync coreSkuSync;
    private final TransactionTemplate transactions;

    public ProductEditService(
            ManagedProductRepository products,
            ProductImageStorage images,
            CoreSkuSync coreSkuSync,
            PlatformTransactionManager transactionManager) {
        this.products = products;
        this.images = images;
        this.coreSkuSync = coreSkuSync;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /**
     * 보낸 항목만 바꾼다. 이름·설명·사진 중 실제로 바뀐 것이 있으면 버전을 1 올리고 같은 트랜잭션에서 이력을 남긴다.
     *
     * @param image 새 사진. 바꾸지 않으면 null
     */
    public SellerProductResponse update(
            String sellerId, long productId, UpdateProductRequest request, UploadedImage image) {
        // 파일 저장은 오래 걸릴 수 있어 상품 행을 잠그기 전에 끝낸다. 권한이 없는 요청의 파일은 저장하지 않는다.
        requireEditable(products.find(productId).orElse(null), sellerId, productId);
        String newImageKey =
                image == null
                        ? null
                        : images.save(image.content(), image.contentType(), image.filename());
        transactions.executeWithoutResult(
                status -> {
                    ManagedProduct current = lockEditable(sellerId, productId);
                    requireVersion(current, request.version());
                    save(current, request, newImageKey);
                });
        ManagedProduct product = products.find(productId).orElseThrow();
        return SellerProductResponse.of(
                product, images.urlOf(product.imageKey()), products.findSkus(productId));
    }

    private void save(ManagedProduct current, UpdateProductRequest request, String newImageKey) {
        String name = request.name() == null ? current.name() : ProductText.name(request.name());
        String description =
                request.description() == null
                        ? current.description()
                        : ProductText.description(request.description());
        String imageKey = newImageKey == null ? current.imageKey() : newImageKey;
        boolean displayChanged =
                !name.equals(current.name())
                        || !description.equals(current.description())
                        || !imageKey.equals(current.imageKey());
        String brandName =
                request.brandName() == null
                        ? current.brandName()
                        : ProductText.brandName(request.brandName());
        ManagedProduct updated =
                new ManagedProduct(
                        current.productId(),
                        current.sellerId(),
                        name,
                        description,
                        imageKey,
                        request.category() == null ? current.category() : request.category(),
                        brandName,
                        request.originalPrice() == null
                                ? current.originalPrice()
                                : request.originalPrice(),
                        request.deliveryType() == null
                                ? current.deliveryType()
                                : request.deliveryType(),
                        current.status(),
                        displayChanged ? current.version() + 1 : current.version(),
                        false);
        if (updated.equals(current)) return;
        products.updateProduct(updated);
        if (displayChanged) products.saveHistory(updated.productId());
    }

    /** 상품을 삭제하고 Core에서 모든 SKU의 판매를 끝낸다. 이전 주문이 참조하는 이력과 사진은 남긴다. */
    public void delete(String sellerId, long productId, int version) {
        transactions.executeWithoutResult(
                status -> {
                    ManagedProduct current =
                            requireOwned(
                                    products.lock(productId).orElse(null), sellerId, productId);
                    if (current.deleted()) return;
                    requireVersion(current, version);
                    products.markDeleted(productId);
                });
        coreSkuSync.syncProduct(productId);
    }

    private ManagedProduct lockEditable(String sellerId, long productId) {
        return requireEditable(products.lock(productId).orElse(null), sellerId, productId);
    }

    static ManagedProduct requireEditable(ManagedProduct product, String sellerId, long productId) {
        requireOwned(product, sellerId, productId);
        if (product.deleted()) throw notFound(productId);
        return product;
    }

    private static ManagedProduct requireOwned(
            ManagedProduct product, String sellerId, long productId) {
        if (product == null) throw notFound(productId);
        if (!product.sellerId().equals(sellerId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "본인 상품만 수정할 수 있습니다.");
        }
        return product;
    }

    private static void requireVersion(ManagedProduct product, Integer requestedVersion) {
        if (!Objects.equals(product.version(), requestedVersion)) {
            throw new BusinessException(
                    ErrorCode.CONFLICT, "다른 수정이 먼저 반영되었습니다. 최신 내용을 확인한 뒤 다시 시도해 주세요.");
        }
    }

    private static BusinessException notFound(long productId) {
        return new BusinessException(ErrorCode.NOT_FOUND, "상품을 찾을 수 없습니다: " + productId);
    }

    public record UploadedImage(byte[] content, String contentType, String filename) {}
}
