package com.shoppinglive.commercecore.regression;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.shoppinglive.commercecore.order.dto.CreateOrderCommand;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderStatus;
import com.shoppinglive.commercecore.order.repository.OrderJpaRepository;
import com.shoppinglive.commercecore.order.repository.PaymentGroupRepository;
import com.shoppinglive.commercecore.order.service.OrderCreationService;
import com.shoppinglive.commercecore.order.service.OrderService;
import com.shoppinglive.commercecore.order.service.PaymentGroupDeadlineScheduler;
import com.shoppinglive.commercecore.order.service.PaymentGroupService;
import com.shoppinglive.commercecore.product.dto.ProductSnapshot;
import com.shoppinglive.commercecore.product.service.InMemoryProductLookupStub;
import com.shoppinglive.commercecore.sales.entity.SalesStatus;
import com.shoppinglive.commercecore.sales.repository.SalesJpaRepository;
import com.shoppinglive.commercecore.sales.repository.SalesStockJpaRepository;
import com.shoppinglive.commercecore.sku.SkuFixtures;
import com.shoppinglive.commercecore.sku.dto.SkuView;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import com.shoppinglive.commercecore.sku.service.LegacySalesSkuAdapter;
import com.shoppinglive.commercecore.support.CommerceCoreSecurityTestSupport;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class CommerceCoreStateTransitionTest extends CommerceCoreSecurityTestSupport {
    @Autowired private PaymentGroupRepository paymentGroupRepository;
    @Autowired private SkuRepository skuRepository;
    @Autowired OrderCreationService creation;
    @Autowired OrderService orders;
    @Autowired PaymentGroupService groups;

    @Autowired PaymentGroupDeadlineScheduler groupExpiration;

    @Autowired LegacySalesSkuAdapter sales;
    @Autowired OrderJpaRepository orderRepository;
    @Autowired SalesJpaRepository salesRepository;
    @Autowired SalesStockJpaRepository stockRepository;
    @Autowired InMemoryProductLookupStub productLookup;
    @Autowired JdbcTemplate jdbc;

    @Autowired MockMvc mvc;
    private Long skuId;

    @BeforeEach
    void setUp() {
        clean();
        productLookup.register(new ProductSnapshot(920L, "마지막 재고", null, SELLER, true));
        SkuFixtures.product(jdbc, 920L, SELLER);
        jdbc.update("UPDATE product SET sale_enabled=TRUE WHERE id=920");
        skuId = SkuFixtures.insert(jdbc, 920, 10000, SalesStatus.ON_SALE, 1, 0);
    }

    private SkuView currentSku() {
        return SkuView.from(skuRepository.findById(skuId).orElseThrow());
    }

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM payment_delivery_request");
        orderRepository.deleteAll();
        paymentGroupRepository.deleteAll();
        stockRepository.deleteAll();
        salesRepository.deleteAll();
        jdbc.update("DELETE FROM sku");
        jdbc.update("DELETE FROM product WHERE id=920");
        productLookup.clear();
    }

    private Order create() {
        return creation.create(
                        new CreateOrderCommand(920L, 1, "구매자", "010-1234-5678", MEMBER_A, 10_000L),
                        null)
                .order();
    }

    private void release(Order order, String path) {
        switch (path) {
            case "cancel" -> orders.cancelBeforePayment(order.getOrderNumber(), MEMBER_A);
            case "expire" -> {
                jdbc.update(
                        "UPDATE payment_group SET expires_at = ? WHERE id = ?",
                        java.sql.Timestamp.from(Instant.now().minusSeconds(1)),
                        order.getPaymentGroup().getId());
                groupExpiration.run();
            }
            default -> throw new IllegalArgumentException(path);
        }
    }

    @DisplayName("마지막 예약 재고를 복구하면 다시 주문할 수 있다")
    @ParameterizedTest
    @ValueSource(strings = {"cancel", "expire"})
    void allowsNewOrderAfterRestoringLastReservedItem(String path) {
        Order order = create();
        assertThat(currentSku().status()).isEqualTo(SalesStatus.SOLD_OUT);
        release(order, path);
        assertThat(currentSku().available()).isEqualTo(1);
        assertThat(currentSku().status()).isEqualTo(SalesStatus.ON_SALE);
        assertThat(create().getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @DisplayName("재고를 복구해도 판매자가 지정한 비공개 상태를 유지한다")
    @ParameterizedTest
    @ValueSource(strings = {"cancel", "expire"})
    void preservesPrivateStatusWhenRestoringStock(String path) {
        Order order = create();
        sales.changeStatus(skuId, SalesStatus.PRIVATE, SELLER);
        release(order, path);
        assertThat(currentSku().available()).isEqualTo(1);
        assertThat(currentSku().status()).isEqualTo(SalesStatus.PRIVATE);
    }

    @DisplayName("실제 스케줄 진입점에서 재고 복구에 실패하면 주문 만료도 롤백한다")
    @Test
    void rollsBackExpirationWhenScheduledStockRestoreFails() {
        Order order = create();
        jdbc.update(
                "UPDATE payment_group SET expires_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(1)),
                order.getPaymentGroup().getId());
        jdbc.update("UPDATE sku SET reserved = 0 WHERE id = ?", skuId);
        assertThatThrownBy(
                        () -> groups.processPaymentDeadlineIfDue(order.getPaymentGroup().getId()))
                .isInstanceOf(IllegalStateException.class);
        // 묶음 스케줄러는 실패한 묶음 하나를 분리해 로그로 남긴다.
        // 해당 트랜잭션은 롤백된 상태여야 한다.
        groupExpiration.run();
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus())
                .isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(currentSku().available()).isZero();
    }

    @DisplayName("0재고 SKU는 수동 상태를 ON_SALE로 저장하고 외부에는 SOLD_OUT을 반환한다")
    @ParameterizedTest
    @EnumSource(
            value = SalesStatus.class,
            names = {"READY", "ON_SALE", "SOLD_OUT", "PRIVATE"})
    void derivesSoldOutWhenStartingZeroStockSku(SalesStatus current) throws Exception {
        String skuStatus;
        if (current == SalesStatus.SOLD_OUT) {
            skuStatus = "ON_SALE";
        } else {
            skuStatus = current.name();
        }
        jdbc.update("UPDATE sku SET sale_status=?,available=0 WHERE id=?", skuStatus, skuId);
        mvc.perform(
                        patch("/v1/sales/{id}/status", skuId)
                                .header("Authorization", sellerBearer())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"status\":\"ON_SALE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SOLD_OUT"));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT sale_status FROM sku WHERE id=?", String.class, skuId))
                .isEqualTo("ON_SALE");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT available FROM sku WHERE id=?", Integer.class, skuId))
                .isZero();
    }

    @DisplayName("판매자가 재고를 보충하면 품절만 해제하고 다른 상태는 유지한다")
    @Test
    void reopensOnlySoldOutSalesAfterStockReplenishment() {
        create();
        sales.adjustAvailable(skuId, 1, SELLER);
        assertThat(currentSku().status()).isEqualTo(SalesStatus.ON_SALE);
        sales.changeStatus(skuId, SalesStatus.PRIVATE, SELLER);
        sales.adjustAvailable(skuId, 1, SELLER);
        assertThat(currentSku().status()).isEqualTo(SalesStatus.PRIVATE);
    }

    @DisplayName("판매자가 품절을 수동 지정하면 400을 반환한다")
    @Test
    void rejectsManualSoldOutStatus() throws Exception {
        mvc.perform(
                        patch("/v1/sales/{id}/status", skuId)
                                .header("Authorization", sellerBearer())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"status\":\"SOLD_OUT\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("다른 회원의 주문 번호를 조회하면 404를 반환한다")
    void hidesAnotherMembersOrder() throws Exception {
        Order order = create();
        mvc.perform(
                        get("/v1/orders/{number}", order.getOrderNumber())
                                .header("Authorization", bearer(MEMBER_B)))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("다시 취소해도 204를 반환하고 재고는 한 번만 복구한다")
    void repeatedCancellationRestoresStockOnce() throws Exception {
        Order order = create();
        orders.cancelBeforePayment(order.getOrderNumber(), MEMBER_A);
        mvc.perform(
                        post("/v1/orders/{number}/cancel", order.getOrderNumber())
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isNoContent());
        assertThat(currentSku().available()).isEqualTo(1);
    }

    @Test
    @DisplayName("단건 주문의 옛 결제 조회·생성 경로는 404를 반환한다")
    void legacyPaymentPathsReturnNotFound() throws Exception {
        Order order = create();
        mvc.perform(
                        get("/v1/orders/{number}/payments/999", order.getOrderNumber())
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isNotFound());
        orders.cancelBeforePayment(order.getOrderNumber(), MEMBER_A);
        mvc.perform(
                        post("/v1/orders/{number}/payments", order.getOrderNumber())
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isNotFound());
    }
}
