package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.repository.OrderRepository;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
class OrderDeadlineScheduler {
    private static final Limit BATCH_LIMIT = Limit.of(200);

    private final OrderRepository orderRepository;
    private final OrderPaymentService orderPaymentService;

    @Scheduled(fixedDelayString = "${commercecore.order.deadline-delay:10s}")
    void processDueOrders() {
        Instant now = orderRepository.databaseTime();
        List<Long> dueOrderIds = orderRepository.findDueIds(now, 0, BATCH_LIMIT);
        while (!dueOrderIds.isEmpty()) {
            dueOrderIds.forEach(this::processDeadline);
            // 처리에 실패한 주문이 뒤의 주문을 막지 않도록 마지막 ID 다음부터 조회한다.
            dueOrderIds = orderRepository.findDueIds(now, dueOrderIds.getLast(), BATCH_LIMIT);
        }
    }

    private void processDeadline(long orderId) {
        try {
            orderPaymentService.processDeadline(orderId);
        } catch (RuntimeException failure) {
            log.warn("주문 기한 처리 실패. 주문 ID={}", orderId, failure);
        }
    }
}
