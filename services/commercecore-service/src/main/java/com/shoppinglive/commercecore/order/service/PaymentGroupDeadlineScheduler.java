package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.repository.PaymentGroupRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentGroupDeadlineScheduler {
    private final PaymentGroupRepository groups;
    private final PaymentGroupService paymentGroups;
    private final OrderTimeSource time;

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M")
    public void run() {
        for (Long groupId : groups.findIdsPastPaymentDeadline(time.now(), PageRequest.of(0, 100))) {
            try {
                paymentGroups.processPaymentDeadlineIfDue(groupId);
            } catch (RuntimeException e) {
                log.warn("결제 그룹 기한 처리 실패: 결제 그룹 ID={}", groupId, e);
            }
        }
    }
}
