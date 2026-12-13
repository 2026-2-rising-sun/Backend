package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
class OrderDeadlineScheduler {
    private final OrderRepository orders;
    private final OrderPaymentService payments;

    @Scheduled(fixedDelayString = "${commercecore.order.deadline-delay:60s}")
    void processDueOrders() {
        for (long id : orders.findDueIds()) {
            try {
                payments.processDeadline(id);
            } catch (RuntimeException failure) {
                log.warn("주문 기한 처리 실패. 주문 ID={}", id, failure);
            }
        }
    }
}
