package com.shoppinglive.commercecore.order.service;

import static org.assertj.core.api.Assertions.*;

import com.shoppinglive.commercecore.order.dto.*;
import com.shoppinglive.commercecore.order.repository.PaymentGroupRepository;
import com.shoppinglive.commercecore.payment.dto.*;
import com.shoppinglive.commercecore.payment.service.PaymentDeliveryStore;
import com.shoppinglive.commercecore.payment.service.*;
import com.shoppinglive.commercecore.support.CommerceCoreSecurityTestSupport;
import com.shoppinglive.commercecore.support.PostgresTestUrl;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@Tag("postgres")
@EnabledIfEnvironmentVariable(named = "COMMERCECORE_TEST_POSTGRES_URL", matches = ".+")
abstract class OrderSheetPostgresSupport extends CommerceCoreSecurityTestSupport {
    static final String SCHEMA = "order_sheet_" + UUID.randomUUID().toString().replace("-", "");
    static final String COUPON = "cccccccc-cccc-4ccc-8ccc-cccccccccccc";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        String url = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
        properties.add("spring.datasource.url", () -> PostgresTestUrl.withSchema(url, SCHEMA));
        properties.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        properties.add(
                "spring.datasource.username",
                () -> System.getenv("COMMERCECORE_TEST_POSTGRES_USER"));
        properties.add(
                "spring.datasource.password",
                () -> System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD"));
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired OrderSheetService sheets;
    @Autowired OrderSheetLifecycleService lifecycle;
    @Autowired PaymentGroupService legacyGroups;
    @Autowired PaymentDeliveryStore deliveries;
    @Autowired PaymentGroupRepository groups;
    @Autowired MockMvc mvc;

    @BeforeEach
    void seedOrderSheetData() {
        for (String table :
                List.of(
                        "payment_relay_refund",
                        "seller_order",
                        "order_payment_relay",
                        "refund_target_order",
                        "payment_delivery_request",
                        "refund_request",
                        "orders",
                        "payment_group",
                        "member_purchase_guard",
                        "member_coupon",
                        "coupon_target",
                        "coupon_definition",
                        "cart_item",
                        "sku",
                        "sales_stock",
                        "sales_info",
                        "product",
                        "product_image",
                        "event_outbox")) jdbc.update("DELETE FROM " + table);
        for (long productId : List.of(101L, 102L))
            jdbc.update(
                    "INSERT INTO product(id,name,description,main_image_id,seller_id,category,sale_enabled,version,created_at,updated_at) VALUES (?,?,'설명',1,?,'FASHION',TRUE,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                    productId,
                    "상품" + productId,
                    SELLER);
        seedSku(501, 101, 4000, 20);
        seedSku(502, 102, 3000, 20);
        seedSku(503, 101, 5000, 20);
        jdbc.update(
                "INSERT INTO coupon_definition(id,seller_id,name,fixed_discount,issuance_limit,issued_count,starts_at,ends_at,expires_at,version,created_at) VALUES (?,?,'쿠폰',2000,10,1,CURRENT_TIMESTAMP-INTERVAL '1 day',CURRENT_TIMESTAMP+INTERVAL '1 day',CURRENT_TIMESTAMP+INTERVAL '2 days',0,CURRENT_TIMESTAMP)",
                COUPON,
                SELLER);
        jdbc.update("INSERT INTO coupon_target(coupon_id,product_id) VALUES (?,101)", COUPON);
        jdbc.update("INSERT INTO coupon_target(coupon_id,product_id) VALUES (?,102)", COUPON);
        jdbc.update(
                "INSERT INTO member_coupon(id,coupon_id,member_id,status,claimed_at) VALUES (?,?,?,'AVAILABLE',CURRENT_TIMESTAMP)",
                UUID.randomUUID().toString(),
                COUPON,
                MEMBER_A);
    }

    void seedSku(long id, long productId, long price, int available) {
        jdbc.update(
                "INSERT INTO sku(id,product_id,price,available,reserved,sale_status,snapshot_version,product_name_snapshot,created_at,updated_at) VALUES (?,?,?,?,0,'ON_SALE',1,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                id,
                productId,
                price,
                available,
                "상품" + productId);
    }

    OrderSheetResponse createOrderSheet(int quantity) {
        return createOrderSheet(
                UUID.randomUUID().toString(),
                List.of(new CreateOrderSheetRequest.Item(501L, quantity)));
    }

    OrderSheetResponse createOrderSheet(
            String idempotencyKey, List<CreateOrderSheetRequest.Item> items) {
        return sheets.create(
                        MEMBER_A,
                        idempotencyKey,
                        new CreateOrderSheetRequest(items, null, "구매자", "01012345678"))
                .order();
    }

    long paymentGroupId(String groupNumber) {
        return groups.findByGroupNumberAndMemberId(groupNumber, MEMBER_A).orElseThrow().getId();
    }

    void movePaymentDeadlineToPast(OrderSheetResponse order) {
        jdbc.update(
                "UPDATE payment_group SET expires_at=clock_timestamp()-INTERVAL '1 second' WHERE group_number=?",
                order.orderNumber());
    }

    int available(long skuId) {
        return jdbc.queryForObject("SELECT available FROM sku WHERE id=?", Integer.class, skuId);
    }

    int reserved(long skuId) {
        return jdbc.queryForObject("SELECT reserved FROM sku WHERE id=?", Integer.class, skuId);
    }

    String couponStatus() {
        return jdbc.queryForObject(
                "SELECT status FROM member_coupon WHERE member_id=? AND coupon_id=?",
                String.class,
                MEMBER_A,
                COUPON);
    }
}
