package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.client.payment.PaymentClient;
import com.shoppinglive.commercecore.order.dto.ApprovalInProgress;
import com.shoppinglive.commercecore.order.repository.OrderRepository;
import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

@Component
@RequiredArgsConstructor
@Slf4j
class OrderApprovalResultScheduler {
    private static final int BATCH_SIZE = 100;
    private static final Duration RUN_LIMIT = Duration.ofSeconds(10);

    private final OrderRepository orderRepository;
    private final PaymentClient paymentClient;
    private final OrderCheckoutService orderCheckoutService;
    // 대기 주문이 한 번의 조회량보다 많아도 돌아가며 확인하도록 마지막 위치를 기억한다.
    private long lastCheckedOrderId;

    @Scheduled(fixedDelayString = "${commercecore.order.approval-result-delay:15s}")
    void checkApprovalResults() {
        List<ApprovalInProgress> approvals =
                orderRepository.findApprovalsInProgress(
                        orderRepository.databaseTime(), lastCheckedOrderId, Limit.of(BATCH_SIZE));
        long startedAt = System.nanoTime();
        for (ApprovalInProgress approval : approvals) {
            if (System.nanoTime() - startedAt >= RUN_LIMIT.toNanos()) {
                // 위치를 유지해 다음 실행이 앞 주문을 반복하지 않고 남은 주문부터 확인하게 한다.
                return;
            }
            lastCheckedOrderId = approval.orderId();
            try {
                orderCheckoutService.applyApprovalResult(
                        approval.orderId(),
                        approval.resultDeadline(),
                        paymentClient.findApprovalResult(approval.orderNumber()));
            } catch (RestClientException failure) {
                // Payment가 응답하지 않으면 나머지 주문도 같은 실패를 기다리게 되므로 다음 실행에서 이어간다.
                log.warn("결제 결과 조회 실패. 주문번호={}", approval.orderNumber(), failure);
                return;
            } catch (RuntimeException failure) {
                log.warn("결제 결과 반영 실패. 주문번호={}", approval.orderNumber(), failure);
            }
        }
        if (approvals.size() < BATCH_SIZE) {
            lastCheckedOrderId = 0;
        }
    }
}
