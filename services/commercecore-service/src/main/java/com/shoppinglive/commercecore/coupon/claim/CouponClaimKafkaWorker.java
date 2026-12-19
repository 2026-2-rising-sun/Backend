package com.shoppinglive.commercecore.coupon.claim;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.coupon.dto.CouponClaimResult;
import com.shoppinglive.commercecore.coupon.exception.CouponNotClaimableException;
import com.shoppinglive.commercecore.coupon.service.CouponClaimService;
import com.shoppinglive.common.kafka.ContractViolationException;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * 접수 메시지를 읽어 {@link CouponClaimService#claim}으로 발급한다. 발급 규칙은 그 메서드에만 둔다.
 *
 * <p>{@code claim}의 트랜잭션이 커밋된 뒤에 오프셋을 커밋한다. 커밋 전에 죽으면 다시 전달되어 발급되고, 커밋 뒤 오프셋 커밋 전에 죽어 다시 전달되면
 * {@code claim}이 기존 쿠폰을 돌려주므로 두 번 발급하지 않는다.
 */
@Component
@RequiredArgsConstructor
class CouponClaimKafkaWorker {
    static final String LISTENER_ID = "couponClaimKafkaWorker";

    private final CouponClaimService couponClaimService;
    private final CouponClaimMetrics couponClaimMetrics;
    private final CouponClaimGate couponClaimGate;
    private final ObjectMapper objectMapper;

    // 앱마다 소비자 하나다. 같은 쿠폰을 여러 워커가 처리하면 쿠폰 행 잠금을 두고 기다린다(CouponClaimKafkaProducer 참고).
    @KafkaListener(
            id = LISTENER_ID,
            topics = "${commercecore.coupon-claim.topic}",
            groupId = "${commercecore.coupon-claim.group-id}",
            concurrency = "1",
            containerFactory = "couponClaimListenerContainerFactory")
    void issue(ConsumerRecord<String, String> record, Acknowledgment acknowledgment)
            throws JsonProcessingException {
        CouponClaimRequest request = CouponClaimRequest.fromJson(objectMapper, record.value());
        if (!request.memberId().toString().equals(record.key())) {
            throw new ContractViolationException("메시지 키와 회원 ID가 다릅니다.");
        }

        CouponClaimMetrics.Result result;
        try {
            CouponClaimResult claimed =
                    couponClaimService.claim(request.memberId(), request.couponId());
            result =
                    claimed.created()
                            ? CouponClaimMetrics.Result.ISSUED
                            : CouponClaimMetrics.Result.ALREADY_ISSUED;
        } catch (CouponNotClaimableException notClaimable) {
            // 다시 처리해도 결과가 같으므로 미발급으로 세고 끝낸다. 회원에게 따로 알리지 않는다.
            result =
                    notClaimable.reason() == CouponNotClaimableException.Reason.SOLD_OUT
                            ? CouponClaimMetrics.Result.SOLD_OUT
                            : CouponClaimMetrics.Result.ENDED;
        }
        // 기간 종료만 자리를 돌려준다. 소진은 DB가 한도에 닿은 것이라 돌려줘도 다음 회원이 발급받지 못한다.
        if (result == CouponClaimMetrics.Result.ENDED) {
            couponClaimGate.release(request.couponId(), request.memberId());
        } else {
            couponClaimGate.complete(request.couponId(), request.memberId());
        }
        couponClaimMetrics.processed(request.couponId(), request.acceptedAt(), result);
        acknowledgment.acknowledge();
    }
}
