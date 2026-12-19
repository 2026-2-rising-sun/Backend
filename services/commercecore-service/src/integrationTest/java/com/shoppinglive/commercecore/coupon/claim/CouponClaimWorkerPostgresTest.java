package com.shoppinglive.commercecore.coupon.claim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shoppinglive.commercecore.CommerceCoreServiceApplication;
import com.shoppinglive.commercecore.coupon.event.CouponInfoOutbox;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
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
            "commercecore.coupon-claim.retry-interval=10ms"
        })
@EmbeddedKafka(
        partitions = 3,
        topics = {CouponClaimKafkaSupport.TOPIC, CouponClaimKafkaSupport.DLT},
        bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@AutoConfigureMockMvc
@DirtiesContext
class CouponClaimWorkerPostgresTest extends CouponClaimKafkaSupport {
    private static final String SCHEMA =
            "coupon_claim_worker_" + UUID.randomUUID().toString().replace("-", "");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        database(properties, SCHEMA);
    }

    @AfterAll
    static void removeSchema() throws Exception {
        dropSchema(SCHEMA);
    }

    @MockitoSpyBean CouponInfoOutbox couponInfoOutbox;

    @Test
    @DisplayName("[COUPON-CLAIM-28] 발급 트랜잭션이 커밋되기 전에 처리기가 실패하면 요청이 다시 전달되어 쿠폰 한 장이 발급된다")
    void redeliversWhenWorkerFailsBeforeCommit() throws Exception {
        String couponId = registerOpenCoupon(10);
        UUID memberId = UUID.randomUUID();
        // 발급 행과 발급 수를 쓴 뒤, 같은 트랜잭션의 이벤트 저장에서 한 번 실패시켜 전체를 되돌린다.
        doThrow(new IllegalStateException("커밋 전 실패"))
                .doCallRealMethod()
                .when(couponInfoOutbox)
                .recordIssued(any(), any());

        claim(memberId, couponId).andExpect(status().isAccepted());

        await().atMost(PROCESSING_TIMEOUT).until(() -> processed(couponId, "issued") == 1);
        verify(couponInfoOutbox, times(2)).recordIssued(any(), any());
        assertThat(processed(couponId, "failed")).isZero();
        assertThat(memberCoupons(couponId, memberId)).isOne();
        assertThat(issuedCount(couponId)).isOne();
        assertThat(issuedEvents(couponId)).isOne();
    }
}
