package com.shoppinglive.commercecore.order.client.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.order.dto.OrderPayment;
import com.shoppinglive.commercecore.order.dto.PaymentWindow;
import com.shoppinglive.commercecore.order.dto.SellerAmount;
import com.shoppinglive.common.web.ServiceRestClientFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec;
import org.springframework.web.client.RestClientException;

@Component
@Slf4j
public class PaymentClient {
    private static final String PAYMENTS = "/v1/internal/payments";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(3);
    // Payment는 승인 결과를 최대 8초 안에 응답한다.
    private static final Duration APPROVAL_READ_TIMEOUT = Duration.ofSeconds(10);

    /** Payment가 PG를 호출하기 전에 거절했거나 PG에 요청이 닿지 않은 오류다. */
    private static final Set<String> NOT_CHARGED_CODES =
            Set.of(
                    "INVALID_REQUEST",
                    "PAYMENT_NOT_FOUND",
                    "ORDER_ID_MISMATCH",
                    "BUYER_MISMATCH",
                    "AMOUNT_MISMATCH",
                    "STALE_CHECKOUT",
                    "PG_UNAVAILABLE");

    private final RestClient restClient;
    private final RestClient approvalRestClient;
    private final ObjectMapper objectMapper;

    public PaymentClient(
            RestClient.Builder builder,
            ObjectMapper objectMapper,
            @Value("${commercecore.payment-client.base-url}") String baseUrl,
            @Value("${commercecore.payment-client.service-token}") String serviceToken) {
        this.restClient =
                ServiceRestClientFactory.create(
                        builder, baseUrl, serviceToken, CONNECT_TIMEOUT, READ_TIMEOUT);
        this.approvalRestClient =
                ServiceRestClientFactory.create(
                        builder, baseUrl, serviceToken, CONNECT_TIMEOUT, APPROVAL_READ_TIMEOUT);
        this.objectMapper = objectMapper;
    }

    /** 결제가 없으면 만들고, 이미 있으면 결제창만 새로 연다. */
    public PaymentWindow openPaymentWindow(OrderPayment payment) {
        try {
            Response created =
                    send(
                            restClient
                                    .post()
                                    .uri(PAYMENTS)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .body(
                                            new CreatePaymentRequest(
                                                    payment.orderNumber(),
                                                    payment.memberId(),
                                                    payment.amount(),
                                                    payment.expiresAt(),
                                                    payment.sellerAmounts())));
            if (created.status() != 200) {
                return toPaymentWindow(created);
            }
            return toPaymentWindow(
                    send(
                            restClient
                                    .post()
                                    .uri(
                                            PAYMENTS + "/{orderNumber}/checkouts",
                                            payment.orderNumber())));
        } catch (RestClientException failure) {
            throw new PaymentRequestFailedException(failure);
        }
    }

    /** 응답을 받지 못하거나 해석할 수 없으면 UNKNOWN을 반환한다. */
    public ApprovalResult approve(
            UUID memberId, String orderNumber, String paymentKey, String pgOrderId, long amount) {
        Response response;
        try {
            response =
                    send(
                            approvalRestClient
                                    .post()
                                    .uri(PAYMENTS + "/{orderNumber}/approval", orderNumber)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .body(
                                            new ApprovalRequest(
                                                    memberId, paymentKey, pgOrderId, amount)));
        } catch (RestClientException failure) {
            log.warn("승인 응답을 받지 못함. 주문번호={}", orderNumber, failure);
            return ApprovalResult.unknown();
        }
        String paymentStatus = response.data().path("status").asText();
        if (response.status() == 200 && "APPROVED".equals(paymentStatus)) {
            return ApprovalResult.approved();
        }
        if (response.status() == 422 && "DECLINED".equals(paymentStatus)) {
            return ApprovalResult.declined(response.data().path("message").asText(null));
        }
        if (NOT_CHARGED_CODES.contains(response.errorCode())) {
            log.warn(
                    "결제 전에 승인 요청이 거절됨. 주문번호={}, HTTP={}, 오류={}",
                    orderNumber,
                    response.status(),
                    response.errorCode());
            return ApprovalResult.declined(null);
        }
        logUnknownResult(orderNumber, response);
        return ApprovalResult.unknown();
    }

    /**
     * 승인을 다시 요청하지 않고 저장된 결과만 조회한다.
     *
     * @throws RestClientException Payment의 응답을 받지 못했을 때
     */
    public ApprovalResult findApprovalResult(String orderNumber) {
        Response response = send(restClient.get().uri(PAYMENTS + "/{orderNumber}", orderNumber));
        if (response.status() != 200) {
            logUnknownResult(orderNumber, response);
            return ApprovalResult.unknown();
        }
        JsonNode payment = response.data();
        return switch (payment.path("status").asText()) {
            case "APPROVED" -> ApprovalResult.approved();
            // Payment는 승인이 거절되면 결제창을 비운다. 남아 있으면 승인 요청이 아직 도착하지 않은 것이다.
            case "CREATED" ->
                    payment.has("pgOrderId") && payment.get("pgOrderId").isNull()
                            ? ApprovalResult.declined(null)
                            : ApprovalResult.unknown();
            default -> ApprovalResult.unknown();
        };
    }

    private void logUnknownResult(String orderNumber, Response response) {
        log.warn(
                "결제 결과를 확정할 수 없음. 주문번호={}, HTTP={}, 결제 상태={}, 오류={}",
                orderNumber,
                response.status(),
                response.data().path("status").asText(),
                response.errorCode());
    }

    private PaymentWindow toPaymentWindow(Response response) {
        JsonNode window = response.data();
        if (response.status() != 201 || !window.path("pgOrderId").isTextual()) {
            throw new PaymentRequestFailedException(
                    "HTTP " + response.status() + " " + response.errorCode());
        }
        return new PaymentWindow(
                window.path("pgOrderId").asText(),
                window.path("pgProvider").asText(),
                window.path("amount").asLong());
    }

    private Response send(RequestHeadersSpec<?> request) {
        return request.exchange(
                (sent, received) -> {
                    JsonNode body = objectMapper.readTree(received.getBody());
                    return new Response(
                            received.getStatusCode().value(),
                            body.path("data"),
                            body.path("error").path("code").asText());
                });
    }

    private record Response(int status, JsonNode data, String errorCode) {}

    private record CreatePaymentRequest(
            String orderRef,
            UUID buyerId,
            long amount,
            Instant expiresAt,
            List<SellerAmount> sellerAmounts) {}

    private record ApprovalRequest(
            UUID buyerId, String paymentKey, String pgOrderId, long amount) {}
}
