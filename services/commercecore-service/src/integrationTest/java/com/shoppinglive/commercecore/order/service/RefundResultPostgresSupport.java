package com.shoppinglive.commercecore.order.service;

import static com.shoppinglive.commercecore.payment.relay.PaymentRelayContract.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shoppinglive.commercecore.order.dto.CreateOrderSheetRequest;
import com.shoppinglive.commercecore.payment.dto.*;
import com.shoppinglive.commercecore.payment.entity.CoreRefundIntent;
import com.shoppinglive.commercecore.payment.relay.*;
import com.shoppinglive.commercecore.payment.service.*;
import com.shoppinglive.common.outbox.EventOutbox;
import jakarta.persistence.EntityManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(
        properties = {
            "commerce.commission-rate=0.1250",
            "commercecore.product.lookup.mode=local",
            "commercecore.refunds.api-enabled=true"
        })
@AutoConfigureMockMvc
abstract class RefundResultPostgresSupport extends OrderSheetPostgresSupport {
    @Autowired EntityManager entities;
    @Autowired PaymentRelayService relay;
    @Autowired KafkaRefundService refunds;
    @Autowired RefundQueryService queries;
    @MockitoBean PaymentRelayClient remote;
    @Autowired ObjectMapper mapper;
    @Autowired TransactionTemplate tx;
    @MockitoSpyBean EventOutbox outbox;
    static final long PAYMENT_ID = 7001L;

    String prepareOrderForPayment() {
        return prepareOrderForPayment(null, PAYMENT_ID);
    }

    String prepareOrderForPayment(String couponId) {
        return prepareOrderForPayment(couponId, PAYMENT_ID);
    }

    String prepareOrderForPayment(String couponId, long paymentId) {
        long expectedAmount = 12000L;
        Long couponSkuId = null;
        if (couponId != null) {
            expectedAmount = 10000L;
            couponSkuId = 501L;
        }
        String groupNumber =
                relay.create(
                                MEMBER_A,
                                UUID.randomUUID().toString(),
                                new RelayOrderRequest(
                                        List.of(new CreateOrderSheetRequest.Item(501L, 3)),
                                        null,
                                        "구매자",
                                        "01012345678",
                                        expectedAmount,
                                        couponId,
                                        couponSkuId))
                        .number();
        var state = relay.state(MEMBER_A, groupNumber);
        relay.recordPreparedPayment(
                deliveries.findDelivery(paymentGroupId(groupNumber), "PREPARE"),
                new Created(
                        paymentId,
                        "CREATED",
                        groupNumber + "-1",
                        "TOSS",
                        state.amount(),
                        state.expiresAt()));
        return groupNumber;
    }

    PaymentDeliveryStore.Delivery acceptApproval(String groupNumber) {
        return relay.acceptApproval(
                MEMBER_A,
                groupNumber,
                "approve",
                new Approval(
                        MEMBER_A,
                        "key",
                        groupNumber + "-1",
                        relay.state(MEMBER_A, groupNumber).amount()));
    }

    String createPaidOrder() {
        return createPaidOrder(null);
    }

    String createPaidOrder(String couponId) {
        String groupNumber = prepareOrderForPayment(couponId);
        acceptApproval(groupNumber);
        relay.applyPaymentApproval(
                new Approved(
                        PAYMENT_ID,
                        groupNumber,
                        relay.state(MEMBER_A, groupNumber).amount(),
                        Instant.now()));
        return groupNumber;
    }

    long singleOrderId(String groupNumber) {
        return entities.createQuery(
                        "select o.id from Order o where o.paymentGroup.id = :groupId", Long.class)
                .setParameter("groupId", paymentGroupId(groupNumber))
                .getSingleResult();
    }

    RefundSelection selectAllRemaining() {
        return RefundSelection.parse(null);
    }

    RefundSelection selectQuantity(String groupNumber, int quantity) {
        return new RefundSelection(
                "ITEMS",
                List.of(new RefundSelection.Item(singleOrderId(groupNumber), quantity)),
                List.of(),
                null);
    }

    String latestRefundRequestId(String groupNumber) {
        return entities.createQuery(
                        """
                select i.id from CoreRefundIntent i where i.groupId = :groupId
                order by i.userRefundRequestId desc nulls last
                """,
                        String.class)
                .setParameter("groupId", paymentGroupId(groupNumber))
                .setMaxResults(1)
                .getSingleResult();
    }

    /** 결과 필드만 담은 현재 계약 형식. */
    ObjectNode refundResultEvent(
            String refundRequestId, String status, long version, String executionId)
            throws Exception {
        var event = legacyRefundResultEvent(refundRequestId, status, version, executionId);
        ((ObjectNode) event.path("payload"))
                .remove(List.of("purpose", "reason", "currency", "amount", "items", "requestedAt"));
        return event;
    }

    /** 요청 원문을 함께 싣던 옛 형식(#500 이전 Payment). */
    ObjectNode legacyRefundResultEvent(
            String refundRequestId, String status, long version, String executionId)
            throws Exception {
        var payload =
                (ObjectNode)
                        mapper.readTree(
                                entities.find(CoreRefundIntent.class, refundRequestId)
                                        .getRequestPayload());
        long refundedAmount;
        if (status.equals("SUCCEEDED")) {
            refundedAmount = payload.path("amount").longValue();
        } else {
            refundedAmount = 0;
        }
        payload.put("executionId", executionId)
                .put("resultVersion", version)
                .put("status", status)
                .put("refundedAmount", refundedAmount);
        if (status.equals("UNKNOWN")) {
            payload.putNull("resolvedAt");
            payload.put("nextActionAt", Instant.now().plusSeconds(60).toString());
        } else {
            payload.put("resolvedAt", Instant.now().toString());
            payload.putNull("nextActionAt");
        }
        if (Set.of("FAILED", "NO_CHARGE").contains(status)) payload.put("failureCode", status);
        else payload.putNull("failureCode");
        ObjectNode event = mapper.createObjectNode();
        event.put("eventId", UUID.randomUUID().toString())
                .put("eventType", "RefundResultRecorded")
                .put("schemaVersion", 1)
                .put("source", "payment-service")
                .put("aggregateId", payload.path("orderRef").asText())
                .put("occurredAt", Instant.now().toString());
        event.set("payload", payload);
        return event;
    }

    void writeRefundRequestSample(String groupNumber, String name) throws Exception {
        String envelope =
                entities.createQuery(
                                """
                        select m.payload from OutboxMessage m
                        where m.topic = 'commerce.refund.requests.v1' and m.messageKey = :groupNumber
                        order by m.createdAt desc, m.id desc
                        """,
                                String.class)
                        .setParameter("groupNumber", groupNumber)
                        .setMaxResults(1)
                        .getSingleResult();
        var path = Path.of("build/contract-samples/" + name + ".json");
        Files.createDirectories(path.getParent());
        mapper.writeValue(
                path.toFile(),
                Map.of(
                        "contract",
                        "commerce-refund-requests.yaml",
                        "message",
                        "RefundRequested",
                        "payload",
                        mapper.readTree(envelope)));
    }

    boolean applyRefundResult(ObjectNode event) {
        return refunds.applyRefundResult(event.path("aggregateId").asText(), event);
    }

    String paymentGroupStatus(String groupNumber) {
        return groups.findByGroupNumberAndMemberId(groupNumber, MEMBER_A)
                .orElseThrow()
                .getStatus()
                .name();
    }
}
