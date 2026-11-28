package com.shoppinglive.commercecore.product.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.product.dto.*;
import com.shoppinglive.commercecore.product.dto.ProductBundleResponse.RegisteredSku;
import com.shoppinglive.commercecore.product.dto.RegisterProductBundleRequest.InitialSku;
import com.shoppinglive.commercecore.product.entity.*;
import com.shoppinglive.commercecore.product.event.ProductSnapshotPublisher;
import com.shoppinglive.commercecore.product.repository.*;
import com.shoppinglive.commercecore.sku.service.SkuService;
import com.shoppinglive.commercecore.storage.*;
import com.shoppinglive.common.core.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import org.hibernate.LockOptions;
import org.hibernate.jpa.SpecHints;
import org.slf4j.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ProductBundleRegistrationService {
    private static final Logger log =
            LoggerFactory.getLogger(ProductBundleRegistrationService.class);
    private static final String INVALID_OPTION_LABEL = "다중 SKU는 서로 다른 옵션 표시명(1~255자)이 필요합니다.";
    private final EntityManager entities;
    private final TransactionTemplate transactions;
    private final ProductRepository products;
    private final ProductImageRepository images;
    private final ProductSnapshotPublisher events;
    private final SkuService skus;
    private final ImageValidator validator;
    private final ImageStorage storage;
    private final ImageUrlResolver urls;
    private final ObjectMapper mapper;

    public ProductBundleRegistrationService(
            EntityManager entities,
            PlatformTransactionManager manager,
            ProductRepository products,
            ProductImageRepository images,
            ProductSnapshotPublisher events,
            SkuService skus,
            ImageValidator validator,
            ImageStorage storage,
            ImageUrlResolver urls,
            ObjectMapper mapper) {
        this.entities = entities;
        this.transactions = new TransactionTemplate(manager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.products = products;
        this.images = images;
        this.events = events;
        this.skus = skus;
        this.validator = validator;
        this.storage = storage;
        this.urls = urls;
        this.mapper = mapper;
    }

    public ProductBundleResponse register(
            String seller,
            String idempotencyKey,
            RegisterProductBundleRequest input,
            byte[] content,
            String contentType,
            String filename) {
        if (seller == null
                || seller.isBlank()
                || seller.length() > 36
                || idempotencyKey == null
                || idempotencyKey.isBlank()
                || idempotencyKey.length() > 64) {
            throw invalid("판매자와 X-Idempotency-Key(1~64자)가 필요합니다.");
        }
        var request = normalize(input);
        var image = validator.validate(content, contentType, filename);
        String displayFilename = displayFilename(filename);
        String fingerprint = fingerprint(request, content, displayFilename);
        // 파일을 쓰기 전에 복구 위치를 별도 커밋한다. 요청 행 잠금은 저장·DB 커밋·정리와 재시도를 직렬화한다.
        var registrationKey = new ProductRegistration.Key(seller, idempotencyKey);
        reserveRegistration(registrationKey, fingerprint, image);
        try {
            return transactions.execute(
                    status -> {
                        var row = lockRegistration(registrationKey);
                        if (!row.matches(fingerprint)) {
                            throw new BusinessException(
                                    ErrorCode.CONFLICT, "같은 멱등키에 다른 등록 내용을 사용할 수 없습니다.");
                        }
                        if (row.response() != null) {
                            return decode(row.response());
                        }
                        var response =
                                registerProduct(
                                        seller,
                                        request,
                                        image,
                                        row.storageKey(),
                                        displayFilename,
                                        content);
                        row.complete(encode(response));
                        return response;
                    });
        } catch (RuntimeException failure) {
            // 커밋 결과가 불명확해도 완료 행을 확인하기 전에는 파일을 지우지 않는다.
            try {
                var committed = recoverRegistration(registrationKey, fingerprint);
                if (committed != null) {
                    return committed;
                }
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
                log.warn("등록 실패 후 파일 정리 보류: 판매자={}, 키={}", seller, idempotencyKey, cleanupFailure);
            }
            throw failure;
        }
    }

    private void reserveRegistration(
            ProductRegistration.Key registrationKey, String fingerprint, ValidatedImage image) {
        String storageKey = "registration-" + UUID.randomUUID() + "." + image.format().extension();
        transactions.executeWithoutResult(
                status ->
                        entities.createQuery(
                                        """
                        insert into ProductRegistration (sellerId, requestKey, fingerprint, storageKey, updatedAt)
                        values (:seller, :key, :fingerprint, :storageKey, instant)
                        on conflict (sellerId, requestKey) do nothing
                        """)
                                .setParameter("seller", registrationKey.sellerId())
                                .setParameter("key", registrationKey.requestKey())
                                .setParameter("fingerprint", fingerprint)
                                .setParameter("storageKey", storageKey)
                                .executeUpdate());
    }

    private ProductBundleResponse recoverRegistration(
            ProductRegistration.Key registrationKey, String fingerprint) {
        return transactions.execute(
                status -> {
                    var row = lockRegistration(registrationKey);
                    if (!row.matches(fingerprint)) return null;
                    if (row.response() != null) return decode(row.response());
                    deleteUnreferenced(row.storageKey());
                    return null;
                });
    }

    private ProductBundleResponse registerProduct(
            String seller,
            RegisterProductBundleRequest request,
            ValidatedImage image,
            String storageKey,
            String displayFilename,
            byte[] content) {
        if (!storage.exists(storageKey)) {
            storage.store(
                    storageKey,
                    new ByteArrayInputStream(content),
                    content.length,
                    image.format().contentType());
        }
        var savedImage =
                images.saveAndFlush(
                        new ProductImage(
                                storageKey,
                                image.format(),
                                image.sizeBytes(),
                                image.width(),
                                image.height(),
                                displayFilename));
        var product =
                products.saveAndFlush(
                        Product.registerForSale(
                                request.name(),
                                request.description(),
                                savedImage.getId(),
                                seller,
                                request.category(),
                                request.skus().size()));
        var registered = registerSkus(product, request.skus());
        events.publish(product);
        return new ProductBundleResponse(
                product.getId(),
                savedImage.getId(),
                urls.urlOf(savedImage.getId()),
                true,
                List.copyOf(registered));
    }

    private List<RegisteredSku> registerSkus(Product product, List<InitialSku> skusToRegister) {
        var registered = new ArrayList<RegisteredSku>();
        for (var sku : skusToRegister) {
            var created =
                    skus.createOnSale(
                            product.getId(),
                            sku.price(),
                            sku.initialStock(),
                            product.getName(),
                            sku.optionLabel());
            registered.add(
                    new RegisteredSku(
                            created.skuId(),
                            sku.optionLabel(),
                            created.price(),
                            created.available(),
                            created.reserved(),
                            created.status()));
        }
        return registered;
    }

    /** 중단된 요청은 1시간 뒤 정리한다. 활성 등록이 잠근 행은 건너뛰고 참조가 없는 전용 파일만 지운다. */
    @Scheduled(
            initialDelayString = "${commercecore.product.registration-cleanup-delay-ms:60000}",
            fixedDelayString = "${commercecore.product.registration-cleanup-delay-ms:60000}")
    public void cleanupAbandoned() {
        transactions.executeWithoutResult(
                status -> {
                    var rows =
                            entities.createQuery(
                                            """
                                    from ProductRegistration
                                    where response is null and updatedAt < instant - 1 hour
                                    order by updatedAt
                                    """,
                                            ProductRegistration.class)
                                    .setMaxResults(50)
                                    .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                                    .setHint(
                                            SpecHints.HINT_SPEC_LOCK_TIMEOUT,
                                            LockOptions.SKIP_LOCKED)
                                    .getResultList();
                    for (var row : rows) {
                        try {
                            deleteUnreferenced(row.storageKey());
                            entities.createQuery(
                                            "update ProductRegistration r set r.updatedAt = instant where r = :row")
                                    .setParameter("row", row)
                                    .executeUpdate();
                        } catch (ImageStorageException failure) {
                            log.warn("미완료 등록 이미지 정리 재시도 예정: key={}", row.storageKey(), failure);
                        }
                    }
                });
    }

    private void deleteUnreferenced(String storageKey) {
        // 메타데이터가 존재하면 다른 상품이 공유했을 가능성까지 보존한다.
        if (!images.existsByStorageKey(storageKey)) storage.delete(storageKey);
    }

    private ProductRegistration lockRegistration(ProductRegistration.Key registrationKey) {
        return Objects.requireNonNull(
                entities.find(
                        ProductRegistration.class,
                        registrationKey,
                        LockModeType.PESSIMISTIC_WRITE));
    }

    private RegisterProductBundleRequest normalize(RegisterProductBundleRequest request) {
        if (request == null
                || request.skus() == null
                || request.skus().isEmpty()
                || request.skus().size() > 100) {
            throw invalid("SKU는 1~100개가 필요합니다.");
        }
        boolean multipleSkus = request.skus().size() > 1;
        var optionLabels = new HashSet<String>();
        var normalizedSkus = new ArrayList<InitialSku>();
        for (var sku : request.skus()) {
            if (sku == null
                    || sku.price() == null
                    || sku.price() <= 0
                    || sku.initialStock() == null
                    || sku.initialStock() < 0) {
                throw invalid("SKU 가격은 양수, 초기 재고는 0 이상이어야 합니다.");
            }
            String label = normalizeOptionLabel(sku.optionLabel(), multipleSkus);
            if (!optionLabels.add(label)) {
                throw invalid(INVALID_OPTION_LABEL);
            }
            normalizedSkus.add(new InitialSku(label, sku.price(), sku.initialStock()));
        }
        return new RegisterProductBundleRequest(
                ProductRegistrationService.requireName(request.name()),
                ProductRegistrationService.requireDescription(request.description()),
                request.category(),
                List.copyOf(normalizedSkus));
    }

    private static String normalizeOptionLabel(String optionLabel, boolean multipleSkus) {
        String label = Objects.toString(optionLabel, "").strip();
        if (label.length() > 255 || (multipleSkus && label.isEmpty())) {
            throw invalid(INVALID_OPTION_LABEL);
        }
        if (label.isEmpty()) {
            return null;
        }
        return label;
    }

    private String fingerprint(
            RegisterProductBundleRequest request, byte[] content, String displayFilename) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(encode(request).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(Objects.toString(displayFilename, "").getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            return HexFormat.of().formatHex(digest.digest(content));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private String encode(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("등록 결과 직렬화 실패", failure);
        }
    }

    private ProductBundleResponse decode(String value) {
        try {
            return mapper.readValue(value, ProductBundleResponse.class);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("등록 결과 복원 실패", failure);
        }
    }

    /** 묶음 등록의 멱등 지문과 이미지 행은 같은 파일명을 쓴다. 빈 이름은 빈 문자열로 두고 긴 이름은 앞쪽 255자를 보존한다. */
    private static String displayFilename(String value) {
        if (value == null) return null;
        String name = value.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "").strip();
        return name.substring(
                0,
                name.offsetByCodePoints(0, Math.min(255, name.codePointCount(0, name.length()))));
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.INVALID_REQUEST, message);
    }
}
