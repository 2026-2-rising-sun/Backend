package com.shoppinglive.commercecore.coupon.claim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.CommerceCoreServiceApplication;
import com.shoppinglive.commercecore.coupon.service.CouponClaimService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.KafkaException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@Tag("postgres")
@SpringBootTest(
        classes = CommerceCoreServiceApplication.class,
        properties = {
            "shoppinglive.outbox.relay.enabled=false",
            "commercecore.sku.inventory-snapshot-delay=1h",
            "commercecore.coupon-claim.retry-interval=10ms",
            // Redis가 없는 CI와 같게 쿠폰 수량 게이트를 우회시킨다. 게이트를 거친 동작은 Redis 태그 테스트가 본다.
            "spring.data.redis.port=1"
        })
@EmbeddedKafka(
        partitions = 3,
        topics = {CouponClaimKafkaSupport.TOPIC, CouponClaimKafkaSupport.DLT},
        bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@AutoConfigureMockMvc
@DirtiesContext
class CouponClaimKafkaTest extends CouponClaimKafkaSupport {
    private static final String SCHEMA =
            "coupon_claim_kafka_" + UUID.randomUUID().toString().replace("-", "");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        database(properties, SCHEMA);
    }

    @AfterAll
    static void removeSchema() throws Exception {
        dropSchema(SCHEMA);
    }

    @Autowired KafkaListenerEndpointRegistry listenerRegistry;
    @Autowired ObjectMapper objectMapper;
    @MockitoSpyBean CouponClaimService couponClaimService;

    @MockitoSpyBean(name = "couponClaimKafkaTemplate")
    KafkaTemplate<String, String> couponClaimKafkaTemplate;

    private final UUID memberId = UUID.randomUUID();

    @Test
    @DisplayName("[COUPON-CLAIM-07] 발급 기간 안의 쿠폰을 신청하면 발급을 기다리지 않고 202로 접수만 알린다")
    void acceptsWithoutIssuing() throws Exception {
        String couponId = registerOpenCoupon(10);
        MessageListenerContainer worker = pauseWorker();
        try {
            claim(memberId, couponId)
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.couponId").value(couponId))
                    .andExpect(jsonPath("$.data.status").value("ACCEPTED"));

            assertThat(memberCoupons(couponId, memberId)).isZero();
            assertThat(issuedCount(couponId)).isZero();
        } finally {
            worker.resume();
        }
        await().atMost(PROCESSING_TIMEOUT).until(() -> processed(couponId, "issued") == 1);
    }

    @Test
    @DisplayName("[COUPON-CLAIM-08] 접수된 요청을 처리하면 쿠폰 한 장이 발급되고 발급 수가 1 늘며 발급 이벤트가 한 건 저장된다")
    void issuesAcceptedClaim() throws Exception {
        String couponId = registerOpenCoupon(10);

        claim(memberId, couponId).andExpect(status().isAccepted());

        await().atMost(PROCESSING_TIMEOUT).until(() -> processed(couponId, "issued") == 1);
        assertThat(memberCoupons(couponId, memberId)).isOne();
        assertThat(issuedCount(couponId)).isOne();
        assertThat(issuedEvents(couponId)).isOne();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-09] 접수 뒤 한도가 이미 찼으면 발급하지 않고 소진으로 센다")
    void countsSoldOutClaim() throws Exception {
        String couponId = registerOpenCoupon(1);
        couponClaimService.claim(UUID.randomUUID(), couponId);

        claim(memberId, couponId).andExpect(status().isAccepted());

        await().atMost(PROCESSING_TIMEOUT).until(() -> processed(couponId, "sold_out") == 1);
        assertThat(memberCoupons(couponId, memberId)).isZero();
        assertThat(issuedCount(couponId)).isOne();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-10] 처리 시점에 발급 기간이 끝났으면 발급하지 않고 기간 종료로 센다")
    void countsEndedClaim() throws Exception {
        String couponId = registerOpenCoupon(10);
        MessageListenerContainer worker = pauseWorker();
        try {
            claim(memberId, couponId).andExpect(status().isAccepted());
            jdbc.update(
                    "update coupon_definition set starts_at = now() - interval '2 hours',"
                            + " ends_at = now() - interval '1 hour' where coupon_id = ?",
                    couponId);
        } finally {
            worker.resume();
        }

        await().atMost(PROCESSING_TIMEOUT).until(() -> processed(couponId, "ended") == 1);
        assertThat(memberCoupons(couponId, memberId)).isZero();
        assertThat(issuedCount(couponId)).isZero();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-11] 이미 받은 회원이 다시 신청하면 큐에 넣지 않고 200으로 기존 쿠폰을 돌려준다")
    void returnsIssuedCouponOnRetry() throws Exception {
        String couponId = registerOpenCoupon(10);
        String memberCouponId = couponClaimService.claim(memberId, couponId).memberCouponId();

        claim(memberId, couponId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(memberCouponId))
                .andExpect(jsonPath("$.data.couponId").value(couponId));

        assertThat(memberCoupons(couponId, memberId)).isOne();
        assertThat(accepted(couponId)).isZero();
        assertThat(rejected(couponId, "duplicate")).isOne();
        assertThat(keysOf(readAll(TOPIC))).doesNotContain(couponId);
    }

    @Test
    @DisplayName("[COUPON-CLAIM-12] 없는 쿠폰을 신청하면 404이고 큐에 넣지 않는다")
    void rejectsMissingCouponWithoutMessage() throws Exception {
        String missing = UUID.randomUUID().toString();

        claim(memberId, missing)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        assertThat(accepted(missing)).isZero();
        assertThat(keysOf(readAll(TOPIC))).doesNotContain(missing);
    }

    @Test
    @DisplayName("[COUPON-CLAIM-14] 접수 수와 처리 결과 수(발급·소진)가 쿠폰별 지표로 남고, 큐가 비면 적체가 0이다")
    void recordsAcceptedAndProcessedMetrics() throws Exception {
        String couponId = registerOpenCoupon(1);

        claim(memberId, couponId).andExpect(status().isAccepted());
        claim(UUID.randomUUID(), couponId).andExpect(status().isAccepted());

        await().atMost(PROCESSING_TIMEOUT)
                .until(() -> processed(couponId, "issued") + processed(couponId, "sold_out") == 2);
        assertThat(accepted(couponId)).isEqualTo(2);
        assertThat(processed(couponId, "issued")).isOne();
        assertThat(processed(couponId, "sold_out")).isOne();
        assertThat(
                        meterRegistry
                                .find(CouponClaimMetrics.WAIT)
                                .tags("result", "issued", "mode", "kafka")
                                .timer()
                                .count())
                .isPositive();
        await().atMost(PROCESSING_TIMEOUT)
                .until(
                        () ->
                                meterRegistry
                                                .find(CouponClaimMetrics.BACKLOG)
                                                .tags("mode", "kafka", "type", "lag")
                                                .gauge()
                                                .value()
                                        == 0);
    }

    @Test
    @DisplayName("[COUPON-CLAIM-26] 신청을 큐에 넣지 못하면 접수로 답하지 않고 503 COUPON_CLAIM_UNAVAILABLE로 답한다")
    void rejectsWhenQueueUnavailable() throws Exception {
        String couponId = registerOpenCoupon(10);
        doReturn(CompletableFuture.failedFuture(new KafkaException("브로커 응답 없음")))
                .when(couponClaimKafkaTemplate)
                .send(eq(TOPIC), eq(memberId.toString()), anyString());

        claim(memberId, couponId)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("COUPON_CLAIM_UNAVAILABLE"));

        assertThat(accepted(couponId)).isZero();
        assertThat(rejected(couponId, "queue_unavailable")).isOne();
        assertThat(memberCoupons(couponId)).isZero();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-27] 같은 접수 메시지가 두 번 전달돼도 쿠폰은 한 장, 발급 이벤트는 한 건이다")
    void issuesOnceForDuplicateMessage() throws Exception {
        String couponId = registerOpenCoupon(10);
        String message =
                new CouponClaimRequest(couponId, memberId, Instant.now()).toJson(objectMapper);

        couponClaimKafkaTemplate.send(TOPIC, memberId.toString(), message).get();
        couponClaimKafkaTemplate.send(TOPIC, memberId.toString(), message).get();

        await().atMost(PROCESSING_TIMEOUT)
                .until(
                        () ->
                                processed(couponId, "issued")
                                                + processed(couponId, "already_issued")
                                        == 2);
        assertThat(processed(couponId, "issued")).isOne();
        assertThat(memberCoupons(couponId, memberId)).isOne();
        assertThat(issuedCount(couponId)).isOne();
        assertThat(issuedEvents(couponId)).isOne();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-29] 발급이 반복해서 실패하면 DLT로 보내 실패로 세고, 같은 쿠폰의 뒤 요청은 발급한다")
    void sendsRepeatedFailureToDeadLetterTopic() throws Exception {
        String couponId = registerOpenCoupon(10);
        UUID failingMember = UUID.randomUUID();
        doThrow(new IllegalStateException("발급 실패"))
                .when(couponClaimService)
                .claim(failingMember, couponId);

        claim(failingMember, couponId).andExpect(status().isAccepted());
        claim(memberId, couponId).andExpect(status().isAccepted());

        // 키가 회원 ID라 두 신청은 다른 파티션에서 따로 처리되므로 둘 다 끝나기를 기다린다.
        await().atMost(PROCESSING_TIMEOUT)
                .until(
                        () ->
                                processed(couponId, "issued") == 1
                                        && processed(couponId, "failed") == 1);
        assertThat(memberCoupons(couponId, memberId)).isOne();
        assertThat(memberCoupons(couponId, failingMember)).isZero();
        List<CouponClaimRequest> deadLetters =
                readAll(DLT).stream()
                        .filter(record -> failingMember.toString().equals(record.key()))
                        .map(record -> read(record.value()))
                        .toList();
        assertThat(deadLetters)
                .singleElement()
                .extracting(CouponClaimRequest::memberId)
                .isEqualTo(failingMember);
    }

    private MessageListenerContainer pauseWorker() {
        MessageListenerContainer worker =
                listenerRegistry.getListenerContainer(CouponClaimKafkaWorker.LISTENER_ID);
        worker.pause();
        await().atMost(PROCESSING_TIMEOUT).until(worker::isContainerPaused);
        return worker;
    }

    private CouponClaimRequest read(String json) {
        try {
            return CouponClaimRequest.fromJson(objectMapper, json);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static List<String> keysOf(List<ConsumerRecord<String, String>> records) {
        return records.stream().map(ConsumerRecord::key).toList();
    }
}
