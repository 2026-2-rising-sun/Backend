package com.shoppinglive.commercecore.order.service;

import static com.shoppinglive.commercecore.payment.relay.PaymentRelayContract.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.order.dto.CreateOrderSheetRequest;
import com.shoppinglive.commercecore.order.repository.OrderJpaRepository;
import com.shoppinglive.commercecore.payment.relay.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.*;

@SpringBootTest(
        properties = {
            "commerce.commission-rate=0.1250",
            "commercecore.product.lookup.mode=local",
            "commercecore.payment-relay.recovery-enabled=false"
        })
@AutoConfigureMockMvc
class OrderSheetListPostgresTest extends OrderSheetPostgresSupport {
    static final long PAYMENT_ID = 7001;
    static final long PAYABLE_AMOUNT = 11000;
    @Autowired PaymentRelayService relay;
    @Autowired PaymentRelayDispatcher relayDispatcher;
    @Autowired ObjectMapper mapper;
    @MockitoBean PaymentRelayClient remote;
    @MockitoSpyBean OrderJpaRepository orderRepository;

    @BeforeEach
    void preparesPaymentWithoutPartner() {
        when(remote.create(any()))
                .thenAnswer(
                        i -> {
                            Create body = i.getArgument(0);
                            return new Reply<>(
                                    201,
                                    true,
                                    new Created(
                                            PAYMENT_ID,
                                            "CREATED",
                                            body.orderRef() + "-1",
                                            "TOSS",
                                            body.amount(),
                                            body.expiresAt()),
                                    null,
                                    null);
                        });
    }

    @Test
    @DisplayName("다른 회원의 주문서는 목록에 나오지 않는다")
    void excludesOtherMembersOrderSheets() throws Exception {
        String number = createRelay(MEMBER_A, "member-a");

        assertThat(listNumbers(MEMBER_A, 0, 20)).containsExactly(number);
        var otherMember = list(MEMBER_B, 0, 20);
        assertThat(otherMember.path("items")).isEmpty();
        assertThat(otherMember.path("totalElements").asLong()).isZero();
    }

    @Test
    @DisplayName("예전 결제 묶음과 결제 연동 행이 없는 주문서는 오류 없이 목록에서 빠진다")
    void excludesLegacyGroupsAndOrderSheetsWithoutRelay() throws Exception {
        long cart =
                jdbc.queryForObject(
                        "INSERT INTO cart_item(member_id,product_id,sku_id,quantity,version,created_at,updated_at) VALUES(?,102,502,1,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) RETURNING id",
                        Long.class,
                        MEMBER_A);
        var legacy =
                legacyGroups.create(
                        MEMBER_A,
                        List.of(new PaymentGroupService.Selection(cart, 0L)),
                        "구매자",
                        "01012345678",
                        3000,
                        "legacy");
        legacyGroups.cancel(MEMBER_A, legacy.group().groupNumber());
        String withoutRelay = createOrderSheet(1).orderNumber();
        assertThat(
                        jdbc.queryForList(
                                "SELECT policy_version FROM payment_group ORDER BY id",
                                Short.class))
                .containsExactly((short) 0, (short) 1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM order_payment_relay r JOIN payment_group g ON g.id=r.payment_group_id WHERE g.group_number=?",
                                Long.class,
                                withoutRelay))
                .isZero();

        var page = list(MEMBER_A, 0, 20);

        assertThat(page.path("items")).isEmpty();
        assertThat(page.path("totalElements").asLong()).isZero();
    }

    @Test
    @DisplayName("보상·늦은 승인 환불이 없는 FAILED·EXPIRED·결제 전 CANCELLED 주문서는 목록과 전체 건수에서 빠진다")
    void excludesFailedExpiredAndCancelledWithoutMoneyTrace() throws Exception {
        String expired = createRelay(MEMBER_A, "expired");
        expire(expired);
        String cancelled = createRelay(MEMBER_A, "cancelled");
        lifecycle.cancel(MEMBER_A, cancelled);
        String failed = createRelay(MEMBER_A, "failed");
        jdbc.update("UPDATE payment_group SET status='FAILED' WHERE group_number=?", failed);

        var page = list(MEMBER_A, 0, 20);

        assertThat(page.path("items")).isEmpty();
        assertThat(page.path("totalElements").asLong()).isZero();
        assertThat(page.path("totalPages").asInt()).isZero();
    }

    @Test
    @DisplayName("결제 전 취소 뒤 늦은 승인으로 보상된 CANCELLED 주문서는 목록에 나오고 보상 상태를 함께 보인다")
    void includesCancelledOrderSheetCompensatedForLateApproval() throws Exception {
        String number = createRelay(MEMBER_A, "cancelled-late");
        relayDispatcher.dispatch(relay.prepare(MEMBER_A, number));
        lifecycle.cancel(MEMBER_A, number);
        assertThat(
                        relay.applyPaymentApproval(
                                new Approved(PAYMENT_ID, number, PAYABLE_AMOUNT, Instant.now())))
                .isTrue();

        var page = list(MEMBER_A, 0, 20);
        var item = page.path("items").get(0);

        assertThat(page.path("totalElements").asLong()).isEqualTo(1);
        assertThat(item.path("order").path("orderNumber").asText()).isEqualTo(number);
        assertThat(item.path("order").path("status").asText()).isEqualTo("CANCELLED");
        assertThat(item.path("payment").path("compensation").path("requestId").asText())
                .isNotBlank();
        assertThat(item.path("payment").path("refundStatus").asText()).isEqualTo("REQUESTED");
    }

    @Test
    @DisplayName("기한 만료 뒤 늦은 승인으로 보상된 EXPIRED 주문서는 목록에 나오고 보상 상태를 함께 보인다")
    void includesExpiredOrderSheetCompensatedForLateApproval() throws Exception {
        String number = createRelay(MEMBER_A, "late");
        relayDispatcher.dispatch(relay.prepare(MEMBER_A, number));
        expire(number);
        assertThat(
                        relay.applyPaymentApproval(
                                new Approved(PAYMENT_ID, number, PAYABLE_AMOUNT, Instant.now())))
                .isTrue();

        var item = list(MEMBER_A, 0, 20).path("items").get(0);

        assertThat(item.path("order").path("orderNumber").asText()).isEqualTo(number);
        assertThat(item.path("order").path("status").asText()).isEqualTo("EXPIRED");
        assertThat(item.path("payment").path("compensation").path("requestId").asText())
                .isNotBlank();
        assertThat(item.path("payment").path("refundStatus").asText()).isEqualTo("REQUESTED");
    }

    @Test
    @DisplayName("예전 방식 늦은 승인 환불 이력이 있는 EXPIRED 주문서는 목록에 나온다")
    void includesExpiredOrderSheetWithLegacyLateApprovalRefund() throws Exception {
        String number = createRelay(MEMBER_A, "legacy-late");
        expire(number);
        jdbc.update(
                "INSERT INTO payment_relay_refund(refund_request_id,payment_group_id,remote_payment_id,amount,reason,status,approved_at,requested_at) VALUES('late-7001',?,7001,11000,'LATE_APPROVAL','REQUESTED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                paymentGroupId(number));

        var item = list(MEMBER_A, 0, 20).path("items").get(0);

        assertThat(item.path("order").path("orderNumber").asText()).isEqualTo(number);
        assertThat(item.path("order").path("status").asText()).isEqualTo("EXPIRED");
        assertThat(item.path("payment").path("refundStatus").asText()).isEqualTo("REQUESTED");
    }

    @Test
    @DisplayName("최신순으로 페이지를 나누고 한 주문서의 상품 주문은 한 원소에 모두 담으며 상품 주문은 페이지당 한 번만 조회한다")
    void pagesNewestFirstWithAllItemsOfEachOrderSheet() throws Exception {
        // 결제 전 취소만으로는 목록에서 빠지므로 늦은 승인 환불 이력을 남겨 보이게 한다.
        String first = createRelay(MEMBER_A, "first");
        cancelWithLateApprovalRefund(first);
        String second = createRelay(MEMBER_A, "second");
        cancelWithLateApprovalRefund(second);
        String third = createRelay(MEMBER_A, "third");
        clearInvocations(orderRepository);

        var firstPage = list(MEMBER_A, 0, 2);

        verify(orderRepository, times(1))
                .findByPaymentGroupIdInOrderByPaymentGroupIdAscIdAsc(any());
        verify(orderRepository, never()).findByPaymentGroupIdOrderByIdAsc(any());
        assertThat(numbers(firstPage)).containsExactly(third, second);
        assertThat(firstPage.path("totalElements").asLong()).isEqualTo(3);
        assertThat(firstPage.path("totalPages").asInt()).isEqualTo(2);
        for (JsonNode item : firstPage.path("items")) {
            assertThat(item.path("order").path("items"))
                    .extracting(orderItem -> orderItem.path("skuId").asLong())
                    .containsExactly(501L, 502L);
        }
        var secondPage = list(MEMBER_A, 1, 2);
        assertThat(numbers(secondPage)).containsExactly(first);
        assertThat(secondPage.path("page").asInt()).isEqualTo(1);
        assertThat(secondPage.path("size").asInt()).isEqualTo(2);
    }

    @Test
    @DisplayName("상품 주문 행이 없는 주문서가 섞여도 목록 전체가 실패하지 않고 빈 상품 목록으로 보인다")
    void listsOrderSheetWithoutOrderRowsAsEmptyItems() throws Exception {
        String number = createRelay(MEMBER_A, "no-orders");
        long groupId = paymentGroupId(number);
        jdbc.update("DELETE FROM payment_delivery_request WHERE payment_group_id=?", groupId);
        jdbc.update("DELETE FROM orders WHERE payment_group_id=?", groupId);

        var item = list(MEMBER_A, 0, 20).path("items").get(0);

        assertThat(item.path("order").path("orderNumber").asText()).isEqualTo(number);
        assertThat(item.path("order").path("items")).isEmpty();
    }

    @Test
    @DisplayName("목록의 원소는 주문서 단건 조회 응답과 필드 단위로 같다")
    void itemMatchesSingleOrderSheetView() throws Exception {
        String number = createRelay(MEMBER_A, "same-view");
        relayDispatcher.dispatch(relay.prepare(MEMBER_A, number));

        var item = list(MEMBER_A, 0, 20).path("items").get(0);
        var single =
                mapper.readTree(
                        mvc.perform(
                                        get("/v1/order-sheets/{number}", number)
                                                .header("Authorization", bearer(MEMBER_A)))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());

        assertThat(item).isEqualTo(single);
    }

    @Test
    @DisplayName("페이지 범위를 벗어나거나 page × size가 int 범위를 넘으면 400, 인증이 없으면 401이다")
    void rejectsOutOfRangePageAndMissingToken() throws Exception {
        for (String[] query :
                new String[][] {{"-1", "20"}, {"0", "0"}, {"0", "101"}, {"21474837", "100"}})
            mvc.perform(
                            get("/v1/order-sheets")
                                    .param("page", query[0])
                                    .param("size", query[1])
                                    .header("Authorization", bearer(MEMBER_A)))
                    .andExpect(status().isBadRequest());
        mvc.perform(get("/v1/order-sheets")).andExpect(status().isUnauthorized());
    }

    String createRelay(String member, String key) {
        return relay.create(
                        member,
                        key,
                        new RelayOrderRequest(
                                List.of(
                                        new CreateOrderSheetRequest.Item(501L, 2),
                                        new CreateOrderSheetRequest.Item(502L, 1)),
                                null,
                                "구매자",
                                "01012345678",
                                PAYABLE_AMOUNT,
                                null,
                                null))
                .number();
    }

    void cancelWithLateApprovalRefund(String number) {
        lifecycle.cancel(MEMBER_A, number);
        jdbc.update(
                "INSERT INTO payment_relay_refund(refund_request_id,payment_group_id,remote_payment_id,amount,reason,status,approved_at,requested_at) VALUES(?,?,?,11000,'LATE_APPROVAL','REQUESTED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                "late-" + number,
                paymentGroupId(number),
                PAYMENT_ID + paymentGroupId(number));
    }

    void expire(String number) {
        jdbc.update(
                "UPDATE payment_group SET expires_at=clock_timestamp()-INTERVAL '1 second' WHERE group_number=?",
                number);
        assertThat(lifecycle.processPaymentDeadlineIfDue(paymentGroupId(number))).isTrue();
    }

    JsonNode list(String member, int page, int size) throws Exception {
        return mapper.readTree(
                mvc.perform(
                                get("/v1/order-sheets")
                                        .param("page", String.valueOf(page))
                                        .param("size", String.valueOf(size))
                                        .header("Authorization", bearer(member)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString());
    }

    List<String> listNumbers(String member, int page, int size) throws Exception {
        return numbers(list(member, page, size));
    }

    static List<String> numbers(JsonNode page) {
        var numbers = new ArrayList<String>();
        for (JsonNode item : page.path("items"))
            numbers.add(item.path("order").path("orderNumber").asText());
        return numbers;
    }
}
