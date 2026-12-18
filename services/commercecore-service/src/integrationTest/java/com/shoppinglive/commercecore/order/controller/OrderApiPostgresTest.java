package com.shoppinglive.commercecore.order.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.CommerceCoreServiceApplication;
import com.shoppinglive.commercecore.client.catalog.CatalogClient;
import com.shoppinglive.commercecore.client.catalog.CatalogRequestFailedException;
import com.shoppinglive.commercecore.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.client.catalog.ProductVersion;
import com.shoppinglive.commercecore.order.client.payment.ApprovalResult;
import com.shoppinglive.commercecore.order.client.payment.ApprovalResult.Outcome;
import com.shoppinglive.commercecore.order.client.payment.PaymentClient;
import com.shoppinglive.commercecore.order.client.payment.PaymentRequestFailedException;
import com.shoppinglive.commercecore.order.dto.OrderPayment;
import com.shoppinglive.commercecore.order.dto.PaymentWindow;
import com.shoppinglive.commercecore.order.dto.SellerAmount;
import com.shoppinglive.commercecore.refund.dto.RefundPaymentResult;
import com.shoppinglive.commercecore.refund.entity.RefundStatus;
import com.shoppinglive.commercecore.refund.service.RefundService;
import com.shoppinglive.commercecore.security.MemberSecuritySupport;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@Tag("postgres")
@SpringBootTest(
        classes = CommerceCoreServiceApplication.class,
        properties = {
            "shoppinglive.outbox.relay.enabled=false",
            "commercecore.sku.inventory-snapshot-delay=1h",
            "commercecore.order.deadline-delay=1h",
            "commercecore.order.approval-result-delay=1h"
        })
@AutoConfigureMockMvc
class OrderApiPostgresTest extends MemberSecuritySupport {
    private static final UUID SELLER_ID = UUID.fromString("3f2a1c00-0000-4000-8000-000000000001");
    private static final AtomicLong SKU_IDS = new AtomicLong(1000);
    private static final String SCHEMA =
            "order_api_" + UUID.randomUUID().toString().replace("-", "");
    private static final String URL = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
    private static final String USER = System.getenv("COMMERCECORE_TEST_POSTGRES_USER");
    private static final String PASSWORD = System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> URL);
        properties.add("spring.datasource.username", () -> USER);
        properties.add("spring.datasource.password", () -> PASSWORD);
        properties.add("spring.datasource.hikari.schema", () -> SCHEMA);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @AfterAll
    static void removeSchema() throws Exception {
        try (Connection connection = DriverManager.getConnection(URL, USER, PASSWORD);
                Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private SkuService skuService;
    @Autowired private RefundService refundService;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private CatalogClient catalogClient;
    @MockitoBean private PaymentClient paymentClient;

    private final UUID memberId = UUID.randomUUID();
    private final long skuId = SKU_IDS.incrementAndGet();

    @BeforeEach
    void prepareProductAndPayment() {
        // 재고 10개, 1,000원
        skuService.registerSku(skuId, 8, SELLER_ID, 1000, 10);
        stubCatalog(true);
        when(paymentClient.openPaymentWindow(any()))
                .thenReturn(new PaymentWindow("pg-1", "TOSS", 2000));
        stubApproval(Outcome.APPROVED, null);
    }

    private void stubCatalog(boolean orderable) {
        when(catalogClient.findProducts(anyList()))
                .thenAnswer(
                        invocation -> {
                            List<ProductVersion> requested = invocation.getArgument(0);
                            return requested.stream()
                                    .collect(
                                            Collectors.toMap(
                                                    Function.identity(),
                                                    product -> display(product, orderable)));
                        });
    }

    private static ProductDisplay display(ProductVersion product, boolean orderable) {
        return new ProductDisplay(
                product.skuId(),
                product.version(),
                "반팔 티셔츠",
                "https://cdn/1.png",
                orderable,
                List.of(new ProductDisplay.Option("COLOR", "흰색")),
                null,
                null);
    }

    private void stubApproval(Outcome outcome, String message) {
        when(paymentClient.approve(any(), anyString(), anyString(), anyString(), anyLong()))
                .thenReturn(new ApprovalResult(outcome, message));
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String body)
            throws Exception {
        return mvc.perform(
                request.header(HttpHeaders.AUTHORIZATION, bearer(memberId.toString(), "USER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body));
    }

    private ResultActions read(String path, Object... variables) throws Exception {
        return send(get(path, variables), "");
    }

    private ResultActions create(String items) throws Exception {
        return create(UUID.randomUUID().toString(), items);
    }

    private ResultActions create(String requestKey, String items) throws Exception {
        return send(
                post("/v1/orders").header("X-Idempotency-Key", requestKey),
                "{\"cartOrder\":false,\"items\":[%s]}".formatted(items));
    }

    private String item(int quantity) {
        return item(quantity, "null");
    }

    private String item(int quantity, String memberCouponId) {
        return "{\"skuId\":%d,\"productVersion\":1,\"quantity\":%d,\"memberCouponId\":%s}"
                .formatted(skuId, quantity, memberCouponId);
    }

    private JsonNode data(ResultActions result) throws Exception {
        byte[] body =
                result.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return objectMapper.readTree(body).path("data");
    }

    /** 2개, 상품 2,000원과 배송비 3,000원인 주문서의 주문번호 */
    private String draft() throws Exception {
        return data(create(item(2))).path("orderNumber").asText();
    }

    private ResultActions checkout(String orderNumber, long amount) throws Exception {
        return send(
                post("/v1/orders/{number}/checkout", orderNumber),
                "{\"amount\":%d}".formatted(amount));
    }

    private ResultActions approve(String orderNumber) throws Exception {
        return send(
                post("/v1/orders/{number}/approval", orderNumber),
                "{\"paymentKey\":\"key\",\"pgOrderId\":\"pg-1\"}");
    }

    private String paidOrder() throws Exception {
        String orderNumber = draft();
        checkout(orderNumber, 5000).andExpect(status().isOk());
        approve(orderNumber).andExpect(jsonPath("$.data.status").value("PAID"));
        return orderNumber;
    }

    private ResultActions changeItems(String orderNumber, String items) throws Exception {
        return send(
                put("/v1/orders/{number}/items", orderNumber), "{\"items\":[%s]}".formatted(items));
    }

    private ResultActions refund(String orderNumber, long orderItemId, int quantity)
            throws Exception {
        return send(
                post("/v1/orders/{number}/refunds", orderNumber)
                        .header("X-Idempotency-Key", UUID.randomUUID().toString()),
                "{\"items\":[{\"orderItemId\":%d,\"quantity\":%d}]}"
                        .formatted(orderItemId, quantity));
    }

    private long firstItemId(String orderNumber) throws Exception {
        return data(read("/v1/orders/{number}", orderNumber)).at("/items/0/orderItemId").asLong();
    }

    private static void expectError(ResultActions result, int status, String code)
            throws Exception {
        result.andExpect(status().is(status))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value(code));
    }

    @Test
    @DisplayName("주문서를 만들고 수량을 바꾼 뒤 결제하면 새 주문번호로 결제가 끝나고 상품 정보가 함께 보인다")
    void ordersAndPays() throws Exception {
        String requestKey = UUID.randomUUID().toString();
        JsonNode created = data(create(requestKey, item(1)));
        assertThat(created.path("status").asText()).isEqualTo("DRAFT");
        assertThat(created.path("paymentAmount").asLong()).isEqualTo(4000);
        assertThat(created.at("/items/0/product/name").asText()).isEqualTo("반팔 티셔츠");
        assertThat(created.at("/items/0/product/options/0/value").asText()).isEqualTo("흰색");
        assertThat(created.at("/items/0/productId").asLong()).isEqualTo(8);
        assertThat(created.has("id")).isFalse();
        String firstNumber = created.path("orderNumber").asText();
        assertThat(data(create(requestKey, item(1))).path("orderNumber").asText())
                .isEqualTo(firstNumber);

        checkout(firstNumber, 4000)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.paymentWindow.pgOrderId").value("pg-1"));
        JsonNode changed = data(changeItems(firstNumber, item(2)));
        String orderNumber = changed.path("orderNumber").asText();
        assertThat(orderNumber).isNotEqualTo(firstNumber);
        assertThat(changed.path("paymentAmount").asLong()).isEqualTo(5000);
        expectError(read("/v1/orders/{number}", firstNumber), 404, "NOT_FOUND");

        checkout(orderNumber, 5000).andExpect(status().isOk());
        approve(orderNumber)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAID"));
        read("/v1/orders/{number}", orderNumber)
                .andExpect(jsonPath("$.data.status").value("PAID"))
                .andExpect(jsonPath("$.data.paymentUnconfirmed").value(false))
                .andExpect(jsonPath("$.data.items[0].status").value("PAID"))
                .andExpect(jsonPath("$.data.items[0].refundableQuantity").value(2));
        checkout(orderNumber, 5000)
                .andExpect(jsonPath("$.data.status").value("PAID"))
                .andExpect(jsonPath("$.data.paymentWindow").isEmpty());
    }

    @Test
    @DisplayName("승인이 거절되면 사유와 함께 결제 대기로 돌아가고 결과를 모르면 확인 중으로 응답한다")
    void reportsDeclinedAndUnknownApproval() throws Exception {
        String orderNumber = draft();
        checkout(orderNumber, 5000).andExpect(status().isOk());
        stubApproval(Outcome.DECLINED, "한도 초과");
        approve(orderNumber)
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.declineMessage").value("한도 초과"));
        stubApproval(Outcome.UNKNOWN, null);
        approve(orderNumber).andExpect(jsonPath("$.data.status").value("PROCESSING"));
        expectError(changeItems(orderNumber, item(1)), 409, "ORDER_NOT_EDITABLE");
    }

    @Test
    @DisplayName("로그인하지 않으면 거절하고, 다른 회원의 주문은 없는 주문과 같게 응답하며 판매자도 주문할 수 있다")
    void allowsOnlyOrderOwner() throws Exception {
        mvc.perform(get("/v1/orders"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        mvc.perform(get("/v1/orders").header(HttpHeaders.AUTHORIZATION, "Bearer invalid"))
                .andExpect(status().isUnauthorized());

        String orderNumber = paidOrder();
        long orderItemId = firstItemId(orderNumber);
        String other = bearer(UUID.randomUUID().toString(), "SELLER");
        mvc.perform(get("/v1/orders").header(HttpHeaders.AUTHORIZATION, other))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));
        String refundBody =
                "{\"items\":[{\"orderItemId\":%d,\"quantity\":1}]}".formatted(orderItemId);
        List<MockHttpServletRequestBuilder> requests =
                List.of(
                        get("/v1/orders/{number}", orderNumber),
                        get("/v1/orders/{number}/refunds", orderNumber),
                        post("/v1/orders/{number}/checkout", orderNumber)
                                .content("{\"amount\":5000}"),
                        post("/v1/orders/{number}/refunds", orderNumber)
                                .header("X-Idempotency-Key", "other")
                                .content(refundBody));
        for (MockHttpServletRequestBuilder request : requests) {
            expectError(
                    mvc.perform(
                            request.header(HttpHeaders.AUTHORIZATION, other)
                                    .contentType(MediaType.APPLICATION_JSON)),
                    404,
                    "NOT_FOUND");
        }
    }

    @Test
    @DisplayName("고객이 다르게 행동해야 하는 실패는 서로 다른 오류 코드로 알린다")
    void distinguishesFailures() throws Exception {
        String orderNumber = draft();
        expectError(checkout(orderNumber, 4900), 409, "AMOUNT_CHANGED");
        String tooMany = data(create(item(11))).path("orderNumber").asText();
        expectError(checkout(tooMany, 11000), 409, "OUT_OF_STOCK");
        expectError(create(item(1, "\"" + UUID.randomUUID() + "\"")), 409, "COUPON_UNAVAILABLE");

        stubCatalog(false);
        expectError(create(item(1)), 409, "PRODUCT_NOT_ORDERABLE");
        when(catalogClient.findProducts(anyList()))
                .thenThrow(new CatalogRequestFailedException("HTTP 503"));
        expectError(create(item(1)), 503, "SERVICE_UNAVAILABLE");
        read("/v1/orders/{number}", orderNumber)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentAmount").value(5000))
                .andExpect(jsonPath("$.data.items[0].productId").value(8))
                .andExpect(jsonPath("$.data.items[0].product").isEmpty());

        when(paymentClient.openPaymentWindow(any()))
                .thenThrow(new PaymentRequestFailedException("HTTP 503"));
        expectError(checkout(orderNumber, 5000), 503, "SERVICE_UNAVAILABLE");
    }

    @Test
    @DisplayName("할인액이 상품 금액보다 크거나 같은 쿠폰은 사용할 수 없는 쿠폰으로 알린다")
    void rejectsCouponCoveringWholeAmount() throws Exception {
        String couponId = UUID.randomUUID().toString();
        String memberCouponId = UUID.randomUUID().toString();
        jdbc.update(
                """
                INSERT INTO coupon_definition VALUES (?, ?, '전액 할인', 1000, 10, 1,
                    now() - interval '1 day', now() + interval '1 day', now() + interval '1 day', now(), now())
                """,
                couponId,
                SELLER_ID.toString());
        jdbc.update("INSERT INTO coupon_target VALUES (?, ?)", couponId, skuId);
        jdbc.update(
                "INSERT INTO member_coupon VALUES (?, ?, ?, 'AVAILABLE', now(), now())",
                memberCouponId,
                couponId,
                memberId.toString());
        String coupon = "\"" + memberCouponId + "\"";
        expectError(create(item(1, coupon)), 409, "COUPON_UNAVAILABLE");
        create(item(2, coupon))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentAmount").value(4000))
                .andExpect(jsonPath("$.data.items[0].memberCouponId").value(memberCouponId));
    }

    @Test
    @DisplayName("판매자 두 곳의 상품을 주문하면 결제 금액에 배송비 6,000원이 더해지고 응답에 배송비가 보인다")
    void addsShippingFeePerSeller() throws Exception {
        long otherSkuId = SKU_IDS.incrementAndGet();
        skuService.registerSku(
                otherSkuId, 9, UUID.fromString("3f2a1c00-0000-4000-8000-000000000002"), 500, 10);
        String other =
                "{\"skuId\":%d,\"productVersion\":1,\"quantity\":1,\"memberCouponId\":null}"
                        .formatted(otherSkuId);
        JsonNode created = data(create(item(1) + "," + other));
        assertThat(created.path("shippingFee").asLong()).isEqualTo(6000);
        assertThat(created.path("paymentAmount").asLong()).isEqualTo(1000 + 500 + 6000);
        String orderNumber = created.path("orderNumber").asText();
        checkout(orderNumber, 7500).andExpect(status().isOk());
        var payment = org.mockito.ArgumentCaptor.forClass(OrderPayment.class);
        verify(paymentClient).openPaymentWindow(payment.capture());
        assertThat(payment.getValue().sellerAmounts())
                .extracting(SellerAmount::amount)
                .containsExactlyInAnyOrder(4000L, 3500L);
    }

    @Test
    @DisplayName("값이 없거나 형식이 틀린 요청은 주문을 만들지 않고 잘못된 요청으로 응답한다")
    void rejectsInvalidRequests() throws Exception {
        String invalid = "INVALID_REQUEST";
        expectError(create(""), 400, invalid);
        expectError(create("null"), 400, invalid);
        expectError(create(item(0)), 400, invalid);
        expectError(create(item(1) + "," + item(2)), 400, invalid);
        expectError(create(item(1, "\"coupon\"")), 400, invalid);
        expectError(create(" ", item(1)), 400, invalid);
        expectError(create("k".repeat(129), item(1)), 400, invalid);
        expectError(
                send(post("/v1/orders"), "{\"cartOrder\":false,\"items\":[%s]}".formatted(item(1))),
                400,
                invalid);
        expectError(
                send(
                        post("/v1/orders").header("X-Idempotency-Key", "key"),
                        "{\"items\":[%s]}".formatted(item(1))),
                400,
                invalid);
        jdbc.update("UPDATE sku SET price = 5000000000 WHERE sku_id = ?", skuId);
        expectError(create(item(Integer.MAX_VALUE)), 400, invalid);
        expectError(read("/v1/orders?size=51"), 400, invalid);
        expectError(read("/v1/orders?page=-1"), 400, invalid);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from orders where member_id = ?",
                                Long.class,
                                memberId.toString()))
                .isZero();
    }

    @Test
    @DisplayName("주문 내역은 최근 주문부터 보여주고 주문서와 결제 없이 만료된 주문은 빼며 상품 정보는 한 번만 조회한다")
    void listsOrderHistory() throws Exception {
        draft();
        String paid = paidOrder();
        String pending = draft();
        checkout(pending, 5000).andExpect(status().isOk());
        String expired = draft();
        jdbc.update("update orders set status='EXPIRED' where order_number=?", expired);
        String unconfirmed = draft();
        jdbc.update(
                "update orders set status='EXPIRED', processing_expires_at=now() where order_number=?",
                unconfirmed);
        clearInvocations(catalogClient);

        JsonNode firstPage = data(read("/v1/orders?size=2"));
        assertThat(firstPage.path("totalElements").asLong()).isEqualTo(3);
        assertThat(firstPage.path("totalPages").asInt()).isEqualTo(2);
        assertThat(firstPage.path("items").findValuesAsText("orderNumber"))
                .containsExactly(unconfirmed, pending);
        assertThat(firstPage.at("/items/0/paymentUnconfirmed").asBoolean()).isTrue();
        assertThat(firstPage.at("/items/1/paymentUnconfirmed").asBoolean()).isFalse();
        assertThat(firstPage.at("/items/1/items/0/product/name").asText()).isEqualTo("반팔 티셔츠");
        verify(catalogClient, times(1)).findProducts(List.of(new ProductVersion(skuId, 8, 1)));

        JsonNode secondPage = data(read("/v1/orders?size=2&page=1"));
        assertThat(secondPage.path("items").findValuesAsText("orderNumber")).containsExactly(paid);
    }

    @Test
    @DisplayName("환불을 신청하면 처리 중인 수량이 환불 가능 수량에서 빠지고 결과에 따라 환불된 수량이 바뀐다")
    void tracksRefundQuantities() throws Exception {
        String orderNumber = paidOrder();
        long orderItemId = firstItemId(orderNumber);
        JsonNode receipt = data(refund(orderNumber, orderItemId, 1));
        assertThat(receipt.path("status").asText()).isEqualTo("PENDING");
        assertThat(receipt.path("amount").asLong()).isEqualTo(1000);
        assertThat(receipt.path("shippingAmount").asLong()).isZero();
        expectQuantities(orderNumber, 0, 1);
        expectError(refund(orderNumber, orderItemId, 2), 409, "REFUND_NOT_ALLOWED");
        read("/v1/orders/{number}/refunds", orderNumber)
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].completedAt").isEmpty());

        applyRefundResult(receipt, orderNumber, RefundStatus.SUCCEEDED, 1000);
        expectQuantities(orderNumber, 1, 1);
        JsonNode failed = data(refund(orderNumber, orderItemId, 1));
        assertThat(failed.path("amount").asLong()).isEqualTo(4000);
        assertThat(failed.path("shippingAmount").asLong()).isEqualTo(3000);
        applyRefundResult(failed, orderNumber, RefundStatus.FAILED, 0);
        expectQuantities(orderNumber, 1, 1);
        read("/v1/orders/{number}/refunds", orderNumber)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].status").value("FAILED"))
                .andExpect(jsonPath("$.data[0].shippingAmount").value(3000))
                .andExpect(jsonPath("$.data[1].shippingAmount").value(0))
                .andExpect(jsonPath("$.data[1].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data[1].amount").value(1000))
                .andExpect(jsonPath("$.data[1].completedAt").isNotEmpty())
                .andExpect(jsonPath("$.data[1].items[0].orderItemId").value(orderItemId));

        jdbc.update(
                "update orders set paid_at = now() - interval '168 hours' where order_number=?",
                orderNumber);
        expectQuantities(orderNumber, 1, 0);
        expectError(refund(orderNumber, orderItemId, 1), 409, "REFUND_NOT_ALLOWED");
    }

    @Test
    @DisplayName("결제하지 않은 본인 주문은 환불할 수 없다고 알리고 같은 품목을 두 번 적은 신청은 잘못된 요청으로 응답한다")
    void rejectsInvalidRefunds() throws Exception {
        String unpaid = draft();
        expectError(refund(unpaid, firstItemId(unpaid), 1), 409, "REFUND_NOT_ALLOWED");
        String paid = paidOrder();
        long orderItemId = firstItemId(paid);
        String duplicated = "{\"orderItemId\":%d,\"quantity\":1}".formatted(orderItemId);
        expectError(
                send(
                        post("/v1/orders/{number}/refunds", paid)
                                .header("X-Idempotency-Key", "duplicated"),
                        "{\"items\":[%s,%s]}".formatted(duplicated, duplicated)),
                400,
                "INVALID_REQUEST");
        expectQuantities(paid, 0, 2);
    }

    private void applyRefundResult(
            JsonNode receipt, String orderNumber, RefundStatus status, long amount) {
        refundService.applyPaymentResult(
                new RefundPaymentResult(
                        receipt.path("requestId").asLong(), orderNumber, status, amount));
    }

    private void expectQuantities(String orderNumber, int refunded, int refundable)
            throws Exception {
        read("/v1/orders/{number}", orderNumber)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].refundedQuantity").value(refunded))
                .andExpect(jsonPath("$.data.items[0].refundableQuantity").value(refundable));
    }
}
