package com.shoppinglive.catalog.product.service;

import com.shoppinglive.catalog.image.ProductImageStorage;
import com.shoppinglive.catalog.product.dto.RegisterProductRequest;
import com.shoppinglive.catalog.product.dto.RegisterProductRequest.InitialSku;
import com.shoppinglive.catalog.product.dto.SellerProductResponse;
import com.shoppinglive.catalog.product.dto.SkuOption;
import com.shoppinglive.catalog.product.entity.ManagedProduct;
import com.shoppinglive.catalog.product.entity.OptionType;
import com.shoppinglive.catalog.product.repository.ManagedProductRepository;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 상품과 SKU를 Catalog에 저장한 뒤 Core에 SKU를 등록한다. Core가 응답하지 않아도 등록은 유지되고 주기 작업이 이어서 처리한다. */
@Service
public class ProductRegistrationService {
    private final ManagedProductRepository products;
    private final ProductImageStorage images;
    private final CoreSkuSync coreSkuSync;
    private final TransactionTemplate transactions;

    public ProductRegistrationService(
            ManagedProductRepository products,
            ProductImageStorage images,
            CoreSkuSync coreSkuSync,
            PlatformTransactionManager transactionManager) {
        this.products = products;
        this.images = images;
        this.coreSkuSync = coreSkuSync;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** 같은 판매자가 같은 키로 다시 요청하면 새 내용을 반영하지 않고 이미 등록한 상품을 반환한다. */
    public SellerProductResponse register(
            String sellerId,
            String registrationKey,
            RegisterProductRequest request,
            byte[] image,
            String contentType,
            String filename) {
        Optional<ManagedProduct> registered =
                products.findByRegistrationKey(sellerId, registrationKey);
        long productId =
                registered.isPresent()
                        ? registered.get().productId()
                        : save(
                                sellerId,
                                registrationKey,
                                normalize(request),
                                images.save(image, contentType, filename));
        coreSkuSync.syncProduct(productId);
        ManagedProduct product = products.find(productId).orElseThrow();
        return SellerProductResponse.of(
                product, images.urlOf(product.imageKey()), products.findSkus(productId));
    }

    private long save(
            String sellerId,
            String registrationKey,
            RegisterProductRequest request,
            String imageKey) {
        try {
            return transactions.execute(
                    status -> {
                        long productId =
                                products.insertProduct(
                                        sellerId,
                                        registrationKey,
                                        request.name(),
                                        request.description(),
                                        imageKey,
                                        request.category(),
                                        request.brandName(),
                                        request.originalPrice(),
                                        request.deliveryType());
                        products.insertSkus(productId, request.skus());
                        return productId;
                    });
        } catch (DuplicateKeyException sameRegistration) {
            // 같은 키의 동시 요청이 먼저 저장했다.
            return products.findByRegistrationKey(sellerId, registrationKey)
                    .orElseThrow(() -> sameRegistration)
                    .productId();
        }
    }

    private static RegisterProductRequest normalize(RegisterProductRequest request) {
        List<InitialSku> skus =
                request.skus().stream()
                        .map(
                                sku ->
                                        new InitialSku(
                                                normalizeOptions(sku.options()),
                                                sku.price(),
                                                sku.initialStock()))
                        .toList();
        requireDistinguishable(skus);
        return new RegisterProductRequest(
                ProductText.name(request.name()),
                ProductText.description(request.description()),
                request.category(),
                ProductText.brandName(request.brandName()),
                request.originalPrice(),
                request.deliveryType(),
                skus);
    }

    private static List<SkuOption> normalizeOptions(List<SkuOption> options) {
        return options.stream()
                .map(
                        option ->
                                new SkuOption(
                                        option.type(), ProductText.optionValue(option.value())))
                .sorted(Comparator.comparing(SkuOption::type))
                .toList();
    }

    /** 구매자가 옵션만 보고 SKU 하나를 고를 수 있어야 한다. */
    private static void requireDistinguishable(List<InitialSku> skus) {
        List<OptionType> types = typesOf(skus.getFirst());
        Set<List<SkuOption>> combinations = new HashSet<>();
        for (InitialSku sku : skus) {
            List<OptionType> skuTypes = typesOf(sku);
            if (new HashSet<>(skuTypes).size() != skuTypes.size()) {
                throw invalid("SKU 하나에 같은 종류의 옵션을 두 번 넣을 수 없습니다.");
            }
            if (!skuTypes.equals(types)) {
                throw invalid("모든 SKU는 같은 종류의 옵션을 가져야 합니다.");
            }
            if (!combinations.add(sku.options())) {
                throw invalid("SKU마다 옵션 조합이 달라야 합니다.");
            }
        }
    }

    private static List<OptionType> typesOf(InitialSku sku) {
        return sku.options().stream().map(SkuOption::type).toList();
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.INVALID_REQUEST, message);
    }
}
