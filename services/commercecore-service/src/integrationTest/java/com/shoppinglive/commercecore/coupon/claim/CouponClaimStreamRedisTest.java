package com.shoppinglive.commercecore.coupon.claim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.CommerceCoreServiceApplication;
import com.shoppinglive.commercecore.client.catalog.CatalogClient;
import com.shoppinglive.commercecore.coupon.dto.RegisterCouponRequest;
import com.shoppinglive.commercecore.coupon.service.CouponClaimService;
import com.shoppinglive.commercecore.coupon.service.CouponRegistrationService;
import com.shoppinglive.commercecore.security.MemberSecuritySupport;
import com.shoppinglive.commercecore.sku.service.SkuService;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 실제 Redis 스트림과 PostgreSQL로 접수부터 발급까지 확인한다. 워커 스레드는 자동으로 띄우지 않고, 시험마다 읽기·회수를 직접 한 번씩 돌려 처리 시점을 정한다.
 * 스트림 이름은 클래스마다 새로 만든다.
 */
@Tag("redis")
@SpringBootTest(
        classes = CommerceCoreServiceApplication.class,
        properties = {
            "shoppinglive.outbox.relay.enabled=false",
            "spring.kafka.listener.auto-startup=false",
            "commercecore.sku.inventory-snapshot-delay=1h",
            "commercecore.coupon.claim-stream.worker-enabled=false",
            "commercecore.coupon.claim-stream.consumer=test-worker",
            "commercecore.coupon.claim-stream.reclaim-idle=0ms",
            "commercecore.coupon.claim-stream.reclaim-interval=1h"
        })
@AutoConfigureMockMvc
class CouponClaimStreamRedisTest extends MemberSecuritySupport {
    private static final String SUFFIX = UUID.randomUUID().toString().replace("-", "");
    private static final String STREAM = "commercecore:coupon-claims:test-" + SUFFIX;
    private static final String DEAD_STREAM = STREAM + ":dead";
    private static final String GROUP = "issuers";
    private static final String SCHEMA = "coupon_claim_stream_" + SUFFIX;
    private static final String URL = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
    private static final String USER = System.getenv("COMMERCECORE_TEST_POSTGRES_USER");
    private static final String PASSWORD = System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD");
    private static final String REDIS_PORT =
            System.getenv().getOrDefault("COMMERCECORE_TEST_REDIS_PORT", "56379");
    private static final AtomicLong SKU_IDS = new AtomicLong(5000);

    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> URL);
        properties.add("spring.datasource.username", () -> USER);
        properties.add("spring.datasource.password", () -> PASSWORD);
        properties.add("spring.datasource.hikari.schema", () -> SCHEMA);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
        properties.add("spring.data.redis.host", () -> "127.0.0.1");
        properties.add("spring.data.redis.port", () -> REDIS_PORT);
        properties.add("commercecore.coupon.claim-stream.stream", () -> STREAM);
        properties.add("commercecore.coupon.claim-stream.dead-stream", () -> DEAD_STREAM);
    }

    @AfterAll
    static void removeSchemaAndStreams() throws Exception {
        var redisConnection =
                new LettuceConnectionFactory("127.0.0.1", Integer.parseInt(REDIS_PORT));
        redisConnection.afterPropertiesSet();
        redisConnection.start();
        try {
            new StringRedisTemplate(redisConnection).delete(List.of(STREAM, DEAD_STREAM));
        } finally {
            redisConnection.destroy();
        }
        try (Connection connection = DriverManager.getConnection(URL, USER, PASSWORD);
                Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Autowired private MockMvc mvc;
    @Autowired private SkuService skuService;
    @Autowired private CouponRegistrationService couponRegistrationService;
    @Autowired private CouponClaimService couponClaimService;
    @Autowired private CouponClaimStreamWorker worker;
    @Autowired private StringRedisTemplate redis;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MeterRegistry meterRegistry;
    @MockitoBean private CatalogClient catalogClient;

    private final UUID sellerId = UUID.randomUUID();
    private final UUID memberId = UUID.randomUUID();

    @BeforeEach
    void resetStream() {
        worker.stop();
        redis.delete(List.of(STREAM, DEAD_STREAM));
        worker.createGroupIfMissing();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-07] 발급 기간 안의 쿠폰을 신청하면 202로 접수만 하고, 응답 시점에는 발급하지 않는다")
    void acceptsWithoutIssuing() throws Exception {
        String couponId = registerOpen(10);

        claim(memberId, couponId)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.couponId").value(couponId))
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"));

        assertThat(memberCoupons(couponId)).isZero();
        assertThat(issuedCount(couponId)).isZero();
        var queued = redis.opsForStream().range(STREAM, Range.unbounded());
        assertThat(queued).hasSize(1);
        assertThat(queued.getFirst().getValue())
                .containsEntry("couponId", couponId)
                .containsEntry("memberId", memberId.toString())
                .containsKey("acceptedAt");
    }

    @Test
    @DisplayName("[COUPON-CLAIM-08] 워커 스레드가 접수된 신청을 처리하면 1장 발급되고 CouponIssued가 1건 쌓이며 메시지가 ACK된다")
    void workerIssuesAcceptedClaim() throws Exception {
        String couponId = registerOpen(10);
        claim(memberId, couponId).andExpect(status().isAccepted());

        worker.start();
        try {
            waitUntil(() -> memberCoupons(couponId) == 1);
            waitUntil(() -> pendingCount() == 0);
        } finally {
            worker.stop();
        }

        assertThat(memberCoupons(couponId)).isEqualTo(1);
        assertThat(issuedCount(couponId)).isEqualTo(1);
        assertThat(eventCount(couponId, "CouponIssued")).isEqualTo(1);
        assertThat(redis.opsForStream().size(STREAM)).isZero();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-09] 한도가 이미 찬 쿠폰의 신청도 접수되지만, 처리하면 발급하지 않고 소진으로 센다")
    void soldOutClaimIsNotIssued() throws Exception {
        String couponId = registerOpen(1);
        couponClaimService.claim(UUID.randomUUID(), couponId);

        claim(memberId, couponId).andExpect(status().isAccepted());
        assertThat(worker.processNew(Duration.ofMillis(100))).isEqualTo(1);

        assertThat(memberCouponOf(couponId, memberId)).isZero();
        assertThat(issuedCount(couponId)).isEqualTo(1);
        assertThat(processed(couponId, "sold_out")).isEqualTo(1);
        assertThat(pendingCount()).isZero();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-10] 처리 시점에 발급 기간이 끝났으면 발급하지 않고 기간 종료로 센다")
    void endedClaimIsNotIssued() throws Exception {
        String couponId = registerOpen(10);
        claim(memberId, couponId).andExpect(status().isAccepted());
        jdbc.update(
                "update coupon_definition set ends_at = starts_at + interval '1 second'"
                        + " where coupon_id = ?",
                couponId);

        assertThat(worker.processNew(Duration.ofMillis(100))).isEqualTo(1);

        assertThat(memberCoupons(couponId)).isZero();
        assertThat(processed(couponId, "ended")).isEqualTo(1);
        assertThat(pendingCount()).isZero();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-11] 이미 쿠폰을 가진 회원이 다시 신청하면 큐에 넣지 않고 200으로 기존 쿠폰을 돌려준다")
    void reclaimReturnsExistingCoupon() throws Exception {
        String couponId = registerOpen(10);
        String memberCouponId = couponClaimService.claim(memberId, couponId).memberCouponId();

        claim(memberId, couponId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(memberCouponId))
                .andExpect(jsonPath("$.data.couponId").value(couponId));

        assertThat(memberCoupons(couponId)).isEqualTo(1);
        assertThat(redis.opsForStream().size(STREAM)).isZero();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-12] 없는 쿠폰을 신청하면 404이고 스트림에 넣지 않는다")
    void unknownCouponIsNotQueued() throws Exception {
        claim(memberId, UUID.randomUUID().toString())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        assertThat(redis.opsForStream().size(STREAM)).isZero();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-14] 접수 1건과 소진 처리 1건이 쿠폰별 accepted·processed 지표와 적체 지표에 남는다")
    void recordsMetrics() throws Exception {
        String couponId = registerOpen(1);
        couponClaimService.claim(UUID.randomUUID(), couponId);

        claim(memberId, couponId).andExpect(status().isAccepted());
        worker.sampleBacklog();
        assertThat(backlog("length")).isEqualTo(1);
        assertThat(backlog("pending")).isZero();

        worker.processNew(Duration.ofMillis(100));
        worker.sampleBacklog();

        assertThat(
                        meterRegistry
                                .get("commercecore.coupon.claim.accepted")
                                .tags("couponId", couponId, "mode", "streams")
                                .counter()
                                .count())
                .isEqualTo(1);
        assertThat(processed(couponId, "sold_out")).isEqualTo(1);
        assertThat(processed(couponId, "issued")).isZero();
        assertThat(
                        meterRegistry
                                .get("commercecore.coupon.claim.wait")
                                .tags("result", "sold_out", "mode", "streams")
                                .timer()
                                .count())
                .isPositive();
        assertThat(backlog("length")).isZero();
        assertThat(backlog("pending")).isZero();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-26] XADD가 실패하면 접수로 답하지 않고 503 COUPON_CLAIM_UNAVAILABLE이다")
    void rejectsWhenStreamWriteFails() throws Exception {
        String couponId = registerOpen(10);
        // 스트림 키를 문자열로 바꿔 XADD가 WRONGTYPE으로 실패하게 한다.
        redis.delete(STREAM);
        redis.opsForValue().set(STREAM, "not-a-stream");

        claim(memberId, couponId)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("COUPON_CLAIM_UNAVAILABLE"));

        assertThat(memberCoupons(couponId)).isZero();
        assertThat(
                        meterRegistry
                                .get("commercecore.coupon.claim.rejected")
                                .tags("couponId", couponId, "reason", "queue_unavailable")
                                .counter()
                                .count())
                .isEqualTo(1);
        assertThat(
                        meterRegistry
                                .find("commercecore.coupon.claim.accepted")
                                .tag("couponId", couponId)
                                .counter())
                .isNull();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-27] 처리 전에 같은 신청이 두 번 접수돼도 1장만 발급하고 발급 이벤트도 1건이다")
    void duplicateMessagesIssueOnce() throws Exception {
        String couponId = registerOpen(10);
        claim(memberId, couponId).andExpect(status().isAccepted());
        claim(memberId, couponId).andExpect(status().isAccepted());

        assertThat(worker.processNew(Duration.ofMillis(100))).isEqualTo(2);

        assertThat(memberCoupons(couponId)).isEqualTo(1);
        assertThat(issuedCount(couponId)).isEqualTo(1);
        assertThat(eventCount(couponId, "CouponIssued")).isEqualTo(1);
        assertThat(processed(couponId, "issued")).isEqualTo(1);
        assertThat(processed(couponId, "already_issued")).isEqualTo(1);
        assertThat(pendingCount()).isZero();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-27] 발급을 커밋하고 ACK 전에 죽은 메시지가 다시 전달돼도 중복 발급하지 않는다")
    void redeliveryAfterCommitDoesNotIssueAgain() throws Exception {
        String couponId = registerOpen(10);
        claim(memberId, couponId).andExpect(status().isAccepted());
        readWithoutAck("crashed-worker");
        // 죽은 워커가 커밋까지는 마쳤다.
        couponClaimService.claim(memberId, couponId);

        worker.reclaimStalled();

        assertThat(memberCoupons(couponId)).isEqualTo(1);
        assertThat(issuedCount(couponId)).isEqualTo(1);
        assertThat(eventCount(couponId, "CouponIssued")).isEqualTo(1);
        assertThat(processed(couponId, "already_issued")).isEqualTo(1);
        assertThat(pendingCount()).isZero();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-28] 읽고 발급 전에 죽은 워커의 메시지는 XAUTOCLAIM으로 회수해 발급한다")
    void reclaimsMessageOfDeadWorker() throws Exception {
        String couponId = registerOpen(10);
        claim(memberId, couponId).andExpect(status().isAccepted());
        readWithoutAck("crashed-worker");
        assertThat(pendingCount()).isEqualTo(1);
        assertThat(worker.processNew(Duration.ofMillis(100))).isZero();

        worker.reclaimStalled();

        assertThat(memberCoupons(couponId)).isEqualTo(1);
        assertThat(eventCount(couponId, "CouponIssued")).isEqualTo(1);
        assertThat(pendingCount()).isZero();
        assertThat(redis.opsForStream().size(STREAM)).isZero();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-28] 워커가 다시 시작하면 자기 PEL에 남은 메시지부터 처리한다")
    void processesOwnPendingOnStart() throws Exception {
        String couponId = registerOpen(10);
        claim(memberId, couponId).andExpect(status().isAccepted());
        readWithoutAck("test-worker");

        worker.processOwnPending();

        assertThat(memberCoupons(couponId)).isEqualTo(1);
        assertThat(pendingCount()).isZero();
    }

    @Test
    @DisplayName("[COUPON-CLAIM-29] 계속 실패하는 메시지는 전달 5회를 넘으면 dead 스트림으로 옮기고, 뒤 메시지는 막지 않는다")
    void movesRepeatedFailureToDeadStream() throws Exception {
        String missingCouponId = UUID.randomUUID().toString();
        var failing =
                redis.opsForStream()
                        .add(
                                StreamRecords.string(
                                                new CouponClaimRequest(
                                                                missingCouponId,
                                                                memberId,
                                                                Instant.now())
                                                        .toStreamFields())
                                        .withStreamKey(STREAM));
        String couponId = registerOpen(10);
        claim(memberId, couponId).andExpect(status().isAccepted());

        assertThat(worker.processNew(Duration.ofMillis(100))).isEqualTo(2);
        assertThat(memberCoupons(couponId)).isEqualTo(1);
        assertThat(pendingCount()).isEqualTo(1);

        // 첫 전달 1회와 회수 4회까지는 다시 시도하고, 다섯 번째 회수로 전달 6회가 되면 dead로 옮긴다.
        for (int reclaim = 1; reclaim <= 4; reclaim++) {
            worker.reclaimStalled();
            assertThat(pendingCount()).isEqualTo(1);
            assertThat(redis.opsForStream().size(DEAD_STREAM)).isZero();
        }
        worker.reclaimStalled();

        assertThat(pendingCount()).isZero();
        var dead = redis.opsForStream().range(DEAD_STREAM, Range.unbounded());
        assertThat(dead).hasSize(1);
        assertThat(dead.getFirst().getValue())
                .containsEntry("couponId", missingCouponId)
                .containsEntry("streamId", failing.getValue());
        assertThat(processed(missingCouponId, "failed")).isEqualTo(1);
    }

    private String registerOpen(int limit) {
        long skuId = SKU_IDS.incrementAndGet();
        skuService.registerSku(skuId, 8, sellerId, 1000, 5);
        Instant now = Instant.now();
        return couponRegistrationService.registerCoupon(
                sellerId,
                new RegisterCouponRequest(
                        "선착순 쿠폰",
                        500,
                        limit,
                        now.minusSeconds(60),
                        now.plusSeconds(3600),
                        now.plusSeconds(7200),
                        List.of(skuId)));
    }

    private ResultActions claim(UUID member, String couponId) throws Exception {
        return mvc.perform(
                post("/v1/coupons/{id}/claims", couponId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(member.toString(), "USER")));
    }

    private void readWithoutAck(String consumer) {
        var read =
                redis.opsForStream()
                        .read(
                                Consumer.from(GROUP, consumer),
                                StreamReadOptions.empty().count(10),
                                StreamOffset.create(STREAM, ReadOffset.lastConsumed()));
        assertThat(read).hasSize(1);
    }

    private long pendingCount() {
        return redis.opsForStream().pending(STREAM, GROUP).getTotalPendingMessages();
    }

    private int memberCoupons(String couponId) {
        return jdbc.queryForObject(
                "select count(*) from member_coupon where coupon_id = ?", Integer.class, couponId);
    }

    private int memberCouponOf(String couponId, UUID member) {
        return jdbc.queryForObject(
                "select count(*) from member_coupon where coupon_id = ? and member_id = ?",
                Integer.class,
                couponId,
                member.toString());
    }

    private int issuedCount(String couponId) {
        return jdbc.queryForObject(
                "select issued_count from coupon_definition where coupon_id = ?",
                Integer.class,
                couponId);
    }

    private long eventCount(String couponId, String eventType) throws Exception {
        long count = 0;
        for (String payload :
                jdbc.queryForList(
                        "select payload from event_outbox where topic = 'commerce.coupon-info.v1'"
                                + " and message_key = ?",
                        String.class,
                        couponId)) {
            if (eventType.equals(objectMapper.readTree(payload).path("eventType").asText())) {
                count++;
            }
        }
        return count;
    }

    private double processed(String couponId, String result) {
        var counter =
                meterRegistry
                        .find("commercecore.coupon.claim.processed")
                        .tags("couponId", couponId, "result", result, "mode", "streams")
                        .counter();
        return counter == null ? 0 : counter.count();
    }

    private double backlog(String type) {
        return meterRegistry
                .get("commercecore.coupon.claim.backlog")
                .tags("mode", "streams", "type", type)
                .gauge()
                .value();
    }

    private static void waitUntil(Supplier<Boolean> condition) throws InterruptedException {
        Instant deadline = Instant.now().plusSeconds(10);
        while (!condition.get()) {
            assertThat(Instant.now()).as("10초 안에 처리되지 않았습니다.").isBefore(deadline);
            Thread.sleep(50);
        }
    }
}
