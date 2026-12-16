package com.shoppinglive.payment.payment.service;

import com.shoppinglive.payment.client.PgProvider;
import com.shoppinglive.payment.config.PaymentError;
import com.shoppinglive.payment.config.PaymentException;
import com.shoppinglive.payment.payment.dto.CreatePaymentRequest;
import com.shoppinglive.payment.payment.dto.SellerAmountRequest;
import com.shoppinglive.payment.payment.entity.Payment;
import com.shoppinglive.payment.payment.entity.PaymentStatus;
import com.shoppinglive.payment.payment.repository.PaymentRepository;
import com.shoppinglive.payment.payment.repository.PaymentSellerAmountRepository;
import com.shoppinglive.payment.routing.service.PgRouter;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 결제 생성·결제창·조회. PG를 부르지 않고, 시간 판단은 DB {@code now()}로 한다. 새 결제의 PG는 {@link PgRouter}가 고른다. */
@Service
public class PaymentService {
    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);
    // 토스 orderId(영문·숫자·-·_, 6–64자)에 "-{결제창 회차}"가 붙어도 64자 안에 들게 50자로 둔다.
    private static final Pattern ORDER_REF = Pattern.compile("^[A-Za-z0-9_-]{6,50}$");
    private static final String NO_PG = "지금 결제를 받을 수 있는 PG가 없습니다.";

    private final PaymentRepository payments;
    private final PaymentSellerAmountRepository sellerAmounts;
    private final JdbcTemplate jdbc;
    private final PgRouter router;
    private final BigDecimal defaultCommissionRate;

    public PaymentService(
            PaymentRepository payments,
            PaymentSellerAmountRepository sellerAmounts,
            JdbcTemplate jdbc,
            PgRouter router,
            @Value("${payment.default-commission-rate}") BigDecimal defaultCommissionRate) {
        this.payments = payments;
        this.sellerAmounts = sellerAmounts;
        this.jdbc = jdbc;
        this.router = router;
        this.defaultCommissionRate = defaultCommissionRate;
    }

    public record Created(Payment payment, boolean isNew) {}

    @Transactional
    public Created create(CreatePaymentRequest request) {
        String orderRef = request.orderRef();
        if (!ORDER_REF.matcher(orderRef).matches()) {
            throw new PaymentException(PaymentError.INVALID_ORDER_REF);
        }
        long sum = request.sellerAmounts().stream().mapToLong(SellerAmountRequest::amount).sum();
        if (sum != request.amount()) {
            throw new PaymentException(PaymentError.SUM_MISMATCH);
        }
        requireDistinctSellers(request.sellerAmounts());
        Instant now = dbNow();
        String buyerId = request.buyerId().toString();
        // 같은 orderRef가 이미 있으면 expiresAt은 보지 않는다(재시도 본문의 expiresAt이 지났어도 기존 결제로 응답).
        Payment existing = payments.findByOrderRef(orderRef).orElse(null);
        if (existing != null) {
            return reuse(existing, request.amount(), buyerId, now);
        }
        Instant expiresAt = request.expiresAt().toInstant();
        if (!expiresAt.isAfter(now)) {
            throw new PaymentException(PaymentError.INVALID_EXPIRES_AT);
        }
        // 새 orderRef만 PG를 고른다. 고를 PG가 없으면 행을 만들지 않는다(PAY-ROUTE-02)
        PgProvider pg =
                router.pick()
                        .orElseThrow(
                                () -> new PaymentException(PaymentError.PG_UNAVAILABLE, NO_PG));

        int inserted =
                payments.insertIfAbsent(
                        orderRef, buyerId, request.amount(), expiresAt, pg.name(), orderRef + "-1");
        // ON CONFLICT 대상을 생략해 다른 UNIQUE 충돌도 0행이 된다. 그때는 order_ref 행이 없으니 원인을 남긴다.
        Payment payment =
                payments.findByOrderRef(orderRef)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "결제 INSERT가 0행인데 orderRef 행이 없다: " + orderRef));
        if (inserted == 0) {
            // 동시 요청이 먼저 넣었다. 위의 기존 결제 경로와 같은 규칙으로 응답한다.
            return reuse(payment, request.amount(), buyerId, now);
        }
        // 같은 번호를 잘못 재사용한 두 요청이 반대 순서로 넣어 교착되지 않게 번호 순으로 넣는다.
        List<SellerAmountRequest> sellers =
                request.sellerAmounts().stream()
                        .sorted(
                                Comparator.comparing(
                                        SellerAmountRequest::sellerOrderNumber,
                                        Comparator.nullsFirst(Comparator.naturalOrder())))
                        .toList();
        for (SellerAmountRequest seller : sellers) {
            int saved =
                    sellerAmounts.insertIfAbsent(
                            payment.getId(),
                            seller.sellerOrderNumber(),
                            seller.sellerId().toString(),
                            seller.amount(),
                            Objects.requireNonNullElse(
                                    seller.commissionRate(), defaultCommissionRate));
            if (saved == 0) {
                // 정상 Commerce라면 생기지 않는다. 예외로 결제 행까지 되돌린다.
                log.warn(
                        "판매자 주문 번호가 다른 결제에 이미 있다: orderRef={}, sellerOrderNumber={}",
                        orderRef,
                        seller.sellerOrderNumber());
                throw new PaymentException(
                        PaymentError.INVALID_REQUEST, "판매자 주문 번호가 이미 다른 결제에 있습니다.");
            }
        }
        return new Created(payment, true);
    }

    /**
     * 결제창 회차를 올린다. PG를 다시 고를 수 있는 결제(PAY-ROUTE-06)는 고른 PG로 같은 UPDATE에서 바꾸고, 다시 고를 수 없는 결제는 저장된 PG를
     * 유지한다(PAY-ROUTE-01·02).
     */
    @Transactional
    public Payment openCheckout(String orderRef) {
        Optional<PgProvider> pg = router.pick();
        int opened =
                pg.isPresent()
                        ? payments.openCheckout(orderRef, pg.get().name())
                        : payments.openCheckoutKeepingPg(orderRef);
        if (opened == 1) {
            return payments.findByOrderRef(orderRef).orElseThrow();
        }
        Payment payment =
                payments.findByOrderRef(orderRef)
                        .orElseThrow(() -> new PaymentException(PaymentError.NOT_READY));
        if (payment.getStatus() == PaymentStatus.APPROVING
                || payment.getStatus() == PaymentStatus.UNKNOWN) {
            throw new PaymentException(PaymentError.PAYMENT_CLOSED, "결제를 처리하고 있습니다.");
        }
        // 고를 PG가 없어 0행이고 아직 열 수 있는 결제면 다시 고를 수 있는 결제다. 행은 바뀌지 않았다
        if (pg.isEmpty()
                && payment.getStatus() == PaymentStatus.CREATED
                && payment.getExpiresAt().isAfter(dbNow())) {
            throw new PaymentException(PaymentError.PG_UNAVAILABLE, NO_PG);
        }
        throw new PaymentException(PaymentError.PAYMENT_CLOSED);
    }

    @Transactional(readOnly = true)
    public Payment get(String orderRef) {
        return payments.findByOrderRef(orderRef)
                .orElseThrow(() -> new PaymentException(PaymentError.PAYMENT_NOT_FOUND));
    }

    /** 같은 orderRef 재요청: 금액·구매자만 비교하고 expiresAt·판매자 금액은 처음 값을 유지한다. */
    private static Created reuse(Payment payment, long amount, String buyerId, Instant now) {
        if (payment.getAmount() != amount || !payment.getBuyerId().equals(buyerId)) {
            throw new PaymentException(PaymentError.AMOUNT_CONFLICT);
        }
        boolean reusable =
                switch (payment.getStatus()) {
                    case CREATED -> payment.getExpiresAt().isAfter(now);
                    case APPROVING, UNKNOWN, APPROVED -> true;
                    case CANCELED, PARTIALLY_REFUNDED, REFUNDED -> false;
                };
        if (!reusable) {
            throw new PaymentException(PaymentError.PAYMENT_CLOSED);
        }
        return new Created(payment, false);
    }

    private static void requireDistinctSellers(List<SellerAmountRequest> sellers) {
        Set<UUID> sellerIds = new HashSet<>();
        Set<String> sellerOrderNumbers = new HashSet<>();
        for (SellerAmountRequest seller : sellers) {
            if (!sellerIds.add(seller.sellerId())) {
                throw new PaymentException(PaymentError.INVALID_REQUEST, "판매자 ID가 요청 안에서 겹칩니다.");
            }
            String number = seller.sellerOrderNumber();
            if (number != null && !sellerOrderNumbers.add(number)) {
                throw new PaymentException(PaymentError.INVALID_REQUEST, "판매자 주문 번호가 요청 안에서 겹칩니다.");
            }
        }
    }

    private Instant dbNow() {
        return jdbc.queryForObject("SELECT now()", OffsetDateTime.class).toInstant();
    }
}
