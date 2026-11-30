package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.cart.entity.CartItem;
import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.repository.CartItemRepository;
import com.shoppinglive.commercecore.coupon.service.CouponPreviewService;
import com.shoppinglive.commercecore.order.dto.CartOrderCommand;
import com.shoppinglive.commercecore.order.dto.CreateOrderCommand;
import com.shoppinglive.commercecore.order.dto.OrderCreationResult;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderAmounts;
import com.shoppinglive.commercecore.order.exception.OrderAmountMismatchException;
import com.shoppinglive.commercecore.order.exception.OrderNotAcceptableException;
import com.shoppinglive.commercecore.order.repository.OrderJpaRepository;
import com.shoppinglive.commercecore.product.dto.ProductSnapshot;
import com.shoppinglive.commercecore.product.exception.ProductNotFoundException;
import com.shoppinglive.commercecore.product.service.ProductLookup;
import com.shoppinglive.commercecore.sales.exception.InsufficientStockException;
import com.shoppinglive.commercecore.sales.exception.SalesNotFoundException;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 단일 상품 주문을 생성하고 재고를 예약한다. 상품명은 미리 조회하되, 주문에 저장할 가격과 수량은 SKU를 잠근 뒤 검증한다. 같은 회원의 재요청은 구매 잠금 안에서 다시
 * 확인하고 주문 저장과 재고 예약을 함께 커밋한다.
 */
@Service
public class OrderCreationService {

    private static final Logger log = LoggerFactory.getLogger(OrderCreationService.class);

    /** 주문번호 난수 충돌 시 재시도 횟수. 하루 100 만 개 공간이라 1 회 이상 걸릴 일은 드물다. */
    private static final int ORDER_NUMBER_RETRY = 3;

    /** 멱등키 직렬화용 잠금 개수. 자세한 이유는 {@link #lockFor(String)} 주석 참고. */
    private static final int LOCK_STRIPES = 64;

    private final Object[] idempotencyLocks = createLockStripes();

    private final OrderJpaRepository orderRepository;
    private final LegacyOrderSkuService legacyOrderSkus;
    private final com.shoppinglive.commercecore.sku.service.SkuService skus;
    private final ProductLookup productLookup;
    private final OrderNumberGenerator orderNumberGenerator;
    private final CartItemRepository cartItems;
    private final TransactionTemplate transactionTemplate;
    @PersistenceContext private EntityManager entityManager;
    private final OrderTimeSource time;
    private final java.time.Duration expiration;
    private final PurchaseGuard purchaseGuard;
    private final PaymentGroupService paymentGroups;

    public OrderCreationService(
            OrderJpaRepository orderRepository,
            LegacyOrderSkuService legacyOrderSkus,
            com.shoppinglive.commercecore.sku.service.SkuService skus,
            ProductLookup productLookup,
            OrderNumberGenerator orderNumberGenerator,
            CartItemRepository cartItems,
            TransactionTemplate transactionTemplate,
            PurchaseGuard purchaseGuard,
            PaymentGroupService paymentGroups,
            OrderTimeSource time,
            @org.springframework.beans.factory.annotation.Value(
                            "${commercecore.order.expiration.duration:PT10M}")
                    java.time.Duration expiration) {
        this.orderRepository = orderRepository;
        this.legacyOrderSkus = legacyOrderSkus;
        this.skus = skus;
        this.productLookup = productLookup;
        this.orderNumberGenerator = orderNumberGenerator;
        this.cartItems = cartItems;
        this.transactionTemplate = transactionTemplate;
        this.time = time;
        this.expiration = expiration;
        this.purchaseGuard = purchaseGuard;
        this.paymentGroups = paymentGroups;
    }

    /**
     * 주문을 만들고 재고를 배정한다.
     *
     * @param command 주문 생성 입력
     * @param idempotencyKey 클라이언트가 보낸 멱등키 ({@code X-Idempotency-Key}). {@code null} 이면 멱등 처리를 하지
     *     않으므로 재전송이 별개 주문이 된다
     * @return 새로 만든 주문, 또는 멱등키로 찾은 기존 주문
     * @throws BusinessException 입력 제약 위반 (400)
     * @throws SalesNotFoundException 판매정보가 없는 상품 (404)
     * @throws ProductNotFoundException 로컬 상품 원본에 상품이 없음 (404)
     * @throws OrderNotAcceptableException 판매 중이 아닌 상품 (409)
     * @throws OrderAmountMismatchException 확인한 금액과 현재 금액이 다름 (409)
     * @throws InsufficientStockException 배정할 재고가 없음 (409)
     */
    public OrderCreationResult create(CreateOrderCommand command, String idempotencyKey) {
        command.validate();
        purchaseGuard.ensureMemberLockRow(command.memberId());
        validateKey(idempotencyKey, false);

        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return doCreate(command, null);
        }
        // 같은 멱등키 요청을 한 줄로 세운다. 이유는 lockFor 주석 참고.
        synchronized (lockFor(command.memberId() + ":" + idempotencyKey)) {
            return doCreate(command, idempotencyKey);
        }
    }

    /** 선택한 항목 하나당 주문 하나를 생성한다. 항목이 삭제된 후에도 재요청 결과를 재현할 수 있다. */
    public OrderCreationResult createFromCart(
            String memberId, Long itemId, CartOrderCommand request, String idempotencyKey) {
        validateKey(idempotencyKey, true);
        purchaseGuard.ensureMemberLockRow(memberId);
        synchronized (lockFor(memberId + ":" + idempotencyKey)) {
            Optional<Order> replay = findByIdempotencyKey(memberId, idempotencyKey);
            if (replay.isPresent()) {
                return replayCart(itemId, request, replay.get());
            }
            try {
                CartItem item =
                        cartItems
                                .findByIdAndMemberId(itemId, memberId)
                                .orElseThrow(CartItemNotFoundException::new);
                CreateOrderCommand command =
                        new CreateOrderCommand(
                                item.getProductId(),
                                item.getQuantity(),
                                request.buyerName(),
                                request.buyerPhone(),
                                memberId,
                                request.expectedTotalAmount(),
                                itemId,
                                item.getVersion());
                command.validate();
                return doCreate(command, idempotencyKey);
            } catch (CartItemNotFoundException e) {
                // 다른 인스턴스가 동일한 요청을 먼저 커밋하고 항목을 삭제했을 수 있다.
                Optional<Order> concurrent = findByIdempotencyKey(memberId, idempotencyKey);
                if (concurrent.isPresent()) {
                    return replayCart(itemId, request, concurrent.get());
                }
                throw e;
            }
        }
    }

    private OrderCreationResult replayCart(Long itemId, CartOrderCommand request, Order order) {
        if (!Objects.equals(order.getSourceCartItemId(), itemId)
                || !Objects.equals(order.getBuyerName(), request.buyerName())
                || !Objects.equals(order.getBuyerPhone(), request.buyerPhone())
                || !Objects.equals(
                        order.getRequestedTotalAmount(), request.expectedTotalAmount())) {
            throw new BusinessException(ErrorCode.CONFLICT, "이미 다른 주문 요청에 사용된 멱등키입니다.");
        }
        return replayResult(order);
    }

    private void validateKey(String key, boolean required) {
        if ((required && (key == null || key.isBlank()))
                || (key != null && (key.isBlank() || key.length() > 64))) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "멱등키는 1~64자여야 합니다.");
        }
    }

    private OrderCreationResult doCreate(CreateOrderCommand command, String idempotencyKey) {
        // 재전송이면 새 주문을 만들지 않고 기존 결과로 연결한다. 응답을 놓친 사용자가 다시
        // 눌러도 주문이 둘로 늘지 않는다.
        Optional<Order> replay = findByIdempotencyKey(command.memberId(), idempotencyKey);
        if (replay.isPresent()) {
            return replayMatching(command, replay.get());
        }

        // 트랜잭션 밖. 주문에 남길 상품명을 확정하지 못하면 재고를 건드리기 전에 멈춘다.
        ProductSnapshot product =
                productLookup
                        .findProduct(command.productId())
                        .orElseThrow(() -> new ProductNotFoundException(command.productId()));

        for (int attempt = 1; attempt <= ORDER_NUMBER_RETRY; attempt++) {
            try {
                return createOrReplayWithPurchaseLock(command, product, idempotencyKey);
            } catch (DataIntegrityViolationException e) {
                if (violatesUniqueConstraint(e, "uk_orders_member_idempotency")) {
                    // 실패한 트랜잭션이 종료된 뒤 다른 요청이 커밋한 주문을 조회한다.
                    Optional<Order> concurrent =
                            findByIdempotencyKey(command.memberId(), idempotencyKey);
                    if (concurrent.isPresent()) {
                        return replayMatching(command, concurrent.get());
                    }
                    throw e;
                }
                if (!violatesUniqueConstraint(e, "uk_orders_order_number")) {
                    throw e;
                }
                log.warn("주문 번호 중복으로 재시도: 시도 횟수={}/{}", attempt, ORDER_NUMBER_RETRY);
            }
        }

        throw new BusinessException(ErrorCode.INTERNAL_ERROR, "주문번호를 발급하지 못했습니다. 잠시 후 다시 시도해 주세요.");
    }

    private boolean violatesUniqueConstraint(Throwable failure, String expectedName) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (!(cause instanceof ConstraintViolationException violation)
                    || !"23505".equals(violation.getSQLState())
                    || violation.getConstraintName() == null) {
                continue;
            }
            String name = violation.getConstraintName().replace("\"", "");
            name = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
            if (name.equals(expectedName)) {
                return true;
            }
            // H2는 명명된 UNIQUE 제약 대신 자동 생성한 인덱스 이름을 보고한다.
            if (violation.getSQLException().getClass().getName().startsWith("org.h2.")
                    && name.matches(expectedName + "_index_[0-9a-f]+(?:_[0-9]+)?")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 검증·배정·저장을 한 트랜잭션으로 처리한다.
     *
     * <p>판매정보를 여기서 다시 읽는 이유: 주문서(주문 1)에서 본 값은 스냅샷일 뿐이고, 그 사이 가격이 바뀌었거나 판매가 중단됐을 수 있다. 명세 주문 2 의 "최종
     * 생성 때 다시 검증한다".
     */
    private OrderCreationResult createOrReplayWithPurchaseLock(
            CreateOrderCommand command, ProductSnapshot product, String idempotencyKey) {

        return transactionTemplate.execute(
                status -> {
                    purchaseGuard.lock(command.memberId());
                    Optional<Order> existing =
                            findByIdempotencyKey(command.memberId(), idempotencyKey);
                    if (existing.isPresent()) {
                        return replayMatching(command, existing.get());
                    }
                    purchaseGuard.requireNoActivePurchase(command.memberId());
                    CartItem selected = lockSourceCartItem(command);
                    var selectedSkuIdByProductId = new java.util.HashMap<Long, Long>();
                    Long selectedSkuId = null;
                    Long selectedCartVersion = null;
                    if (selected != null) {
                        selectedSkuId = selected.getSkuId();
                        selectedCartVersion = selected.getVersion();
                    }
                    selectedSkuIdByProductId.put(command.productId(), selectedSkuId);
                    var lockedSku =
                            legacyOrderSkus.lockForNewOrder(selectedSkuIdByProductId).getFirst();
                    if (!lockedSku.status().canAcceptNewOrder())
                        throw new OrderNotAcceptableException(lockedSku.status());
                    long unitPrice = lockedSku.price();
                    long totalAmount = OrderAmounts.total(unitPrice, command.quantity());
                    command.verifyExpectedAmount(totalAmount);
                    CouponPreviewService.Preview coupon;
                    if (command.couponId() == null) {
                        coupon = new CouponPreviewService.Preview(null, 0L, totalAmount, Map.of());
                    } else {
                        coupon =
                                paymentGroups.previewSingle(
                                        command.memberId(),
                                        command.couponId(),
                                        command.productId(),
                                        totalAmount);
                    }

                    // 재고 예약 전에 INSERT 하여 중복 요청을 uk_orders_member_idempotency 로 차단한다.
                    // 같은 JVM 의 요청은 lockFor(String) 로 직렬화한다. 실패하면 INSERT 와 예약이 함께 롤백된다.
                    Order order =
                            Order.createForSku(
                                    orderNumberGenerator.generate(),
                                    lockedSku.skuId(),
                                    command.productId(),
                                    product.sellerId(),
                                    command.quantity(),
                                    unitPrice,
                                    command.buyerName(),
                                    command.buyerPhone(),
                                    command.memberId(),
                                    product.name(),
                                    idempotencyKey,
                                    time.now().plus(expiration),
                                    command.sourceCartItemId(),
                                    command.expectedTotalAmount(),
                                    coupon.discountAmount());
                    order.recordSourceCartVersion(command.sourceCartItemVersion());
                    order = orderRepository.saveAndFlush(order);

                    skus.reserve(lockedSku.skuId(), command.quantity());
                    if (coupon.couponId() == null) {
                        paymentGroups.bindSingle(order, idempotencyKey, selectedCartVersion);
                    } else {
                        paymentGroups.bindSingle(
                                order,
                                idempotencyKey,
                                selectedCartVersion,
                                coupon.couponId(),
                                coupon.discountAmount());
                    }
                    return OrderCreationResult.created(order);
                });
    }

    private CartItem lockSourceCartItem(CreateOrderCommand command) {
        if (command.sourceCartItemId() == null) return null;
        CartItem selected =
                cartItems
                        .lockOwned(command.sourceCartItemId(), command.memberId())
                        .orElseThrow(CartItemNotFoundException::new);
        if (entityManager != null) {
            entityManager.refresh(selected);
        }
        if (!Objects.equals(selected.getProductId(), command.productId())
                || !Objects.equals(selected.getQuantity(), command.quantity())
                || !Objects.equals(selected.getVersion(), command.sourceCartItemVersion())) {
            throw new BusinessException(ErrorCode.CONFLICT, "장바구니가 변경되었습니다. 다시 확인해 주세요.");
        }
        return selected;
    }

    /** 멱등키만으로 다른 구매자의 주문 결과를 공개하지 않는다. 충돌 경로에도 같은 검증을 쓴다. */
    private OrderCreationResult replayMatching(CreateOrderCommand command, Order order) {
        boolean sameProduct = Objects.equals(order.getProductIdSnapshot(), command.productId());
        if (order.getProductIdSnapshot() == null)
            sameProduct =
                    skus.findBySkuIds(List.of(order.getTradeSkuId())).stream()
                            .anyMatch(sku -> Objects.equals(sku.productId(), command.productId()));
        if (!Objects.equals(order.getMemberId(), command.memberId())
                || !Objects.equals(order.getSourceCartItemId(), command.sourceCartItemId())
                || !sameProduct
                || !Objects.equals(order.getQuantity(), command.quantity())
                || !Objects.equals(order.getBuyerName(), command.buyerName())
                || !Objects.equals(order.getBuyerPhone(), command.buyerPhone())
                || !Objects.equals(order.getRequestedTotalAmount(), command.expectedTotalAmount())
                || !Objects.equals(couponIdOf(order), command.couponId())) {
            throw new BusinessException(ErrorCode.CONFLICT, "이미 다른 주문 요청에 사용된 멱등키입니다.");
        }
        return replayResult(order);
    }

    private static String couponIdOf(Order order) {
        if (order.getPaymentGroup() == null) return null;
        return order.getPaymentGroup().getCouponId();
    }

    private OrderCreationResult replayResult(Order order) {
        if (order.getPaymentGroup() != null) {
            paymentGroups.processPaymentDeadlineIfDue(order.getPaymentGroup().getId());
            return OrderCreationResult.replayed(
                    orderRepository.findById(order.getId()).orElseThrow());
        }
        return OrderCreationResult.replayed(order);
    }

    private Optional<Order> findByIdempotencyKey(String memberId, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return orderRepository.findByMemberIdAndIdempotencyKey(memberId, idempotencyKey);
    }

    /**
     * 회원과 멱등키의 조합으로 JVM 안에서 공유할 잠금을 고른다. 해시가 같은 잠금을 가리키면 서로 다른 요청도 차례로 실행된다.
     *
     * <p>서로 다른 인스턴스에서 같은 요청이 들어오면 주문 생성 트랜잭션이 회원 구매 잠금 행을 잠그고 멱등키를 다시 조회한다. 먼저 커밋된 주문이 요청과 일치하면 그
     * 주문을 반환한다. DB의 회원별 멱등키 유일 제약도 중복 저장을 막는다.
     */
    private Object lockFor(String idempotencyKey) {
        return idempotencyLocks[Math.floorMod(idempotencyKey.hashCode(), LOCK_STRIPES)];
    }

    private static Object[] createLockStripes() {
        Object[] stripes = new Object[LOCK_STRIPES];
        for (int i = 0; i < LOCK_STRIPES; i++) {
            stripes[i] = new Object();
        }
        return stripes;
    }
}
