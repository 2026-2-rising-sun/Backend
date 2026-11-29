package com.shoppinglive.live.analytics.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.common.kafka.ContractViolationException;
import com.shoppinglive.live.analytics.service.PaymentAttributionService;
import com.shoppinglive.live.analytics.service.PaymentAttributionService.PaidOrder;
import com.shoppinglive.live.analytics.service.PaymentAttributionService.PaymentSucceeded;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code commerce.payment-group.v1} 중 PaymentSucceeded 만 방송 귀속·방송 시간 내 거래에 쓴다. 다른 결과 이벤트는 읽고 넘긴다.
 * Notification 과 다른 consumer group 이라 알림 소비 위치에 영향을 주지 않는다.
 */
@Component
public class PaymentAttributionListener {
    static final String TOPIC = "commerce.payment-group.v1";
    private final ObjectMapper mapper;
    private final PaymentAttributionService attribution;

    public PaymentAttributionListener(ObjectMapper mapper, PaymentAttributionService attribution) {
        this.mapper = mapper;
        this.attribution = attribution;
    }

    @KafkaListener(
            topics = TOPIC,
            groupId = "live-payment-attribution-v1",
            containerFactory = "paymentAttributionListenerContainerFactory",
            autoStartup = "${live.analytics.attribution-consumer-enabled:true}")
    public void consume(ConsumerRecord<String, String> record) throws JsonProcessingException {
        if (record.value() == null) throw new ContractViolationException("결제 묶음 이벤트 본문이 없습니다.");
        JsonNode root = mapper.readTree(record.value());
        if (!"PaymentSucceeded".equals(root.path("eventType").asText())) return;
        attribution.attribute(paymentSucceeded(root));
    }

    // 분석에 쓰는 필드만 확인한다. productId·quantity·couponId 는 schemaVersion 1 에 추가된 선택 필드라 없어도 된다.
    private static PaymentSucceeded paymentSucceeded(JsonNode root) {
        JsonNode payload = root.path("payload");
        JsonNode orders = payload.path("orders");
        if (!orders.isArray()) throw new ContractViolationException("주문 목록이 없습니다.");
        List<PaidOrder> paidOrders = new ArrayList<>();
        for (JsonNode order : orders) {
            JsonNode amount = order.path("amount");
            if (!amount.canConvertToLong() || !amount.isIntegralNumber() || amount.longValue() < 0)
                throw new ContractViolationException("주문 금액이 올바르지 않습니다.");
            paidOrders.add(
                    new PaidOrder(
                            text(order, "orderNumber"),
                            optionalLong(order, "productId"),
                            amount.longValue(),
                            quantity(order)));
        }
        JsonNode coupon = payload.path("couponId");
        if (!coupon.isMissingNode() && !coupon.isNull() && !coupon.isTextual())
            throw new ContractViolationException("쿠폰 ID가 올바르지 않습니다.");
        try {
            return new PaymentSucceeded(
                    text(payload, "groupNumber"),
                    text(payload, "memberId"),
                    Instant.parse(text(root, "occurredAt")),
                    coupon.isTextual() ? coupon.textValue() : null,
                    paidOrders);
        } catch (DateTimeException invalid) {
            throw new ContractViolationException("결제 시각이 올바르지 않습니다.", invalid);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isTextual() || value.textValue().isBlank())
            throw new ContractViolationException("필수 문자열이 없습니다: " + field);
        return value.textValue();
    }

    // 수량을 싣기 전의 이벤트는 1개로 본다.
    private static int quantity(JsonNode order) {
        JsonNode value = order.path("quantity");
        if (value.isMissingNode() || value.isNull()) return 1;
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 1)
            throw new ContractViolationException("주문 수량이 올바르지 않습니다.");
        return value.intValue();
    }

    private static Long optionalLong(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) return null;
        if (!value.isIntegralNumber() || !value.canConvertToLong())
            throw new ContractViolationException("정수 값이 올바르지 않습니다: " + field);
        return value.longValue();
    }
}
