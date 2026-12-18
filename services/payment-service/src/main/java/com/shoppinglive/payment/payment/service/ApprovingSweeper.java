package com.shoppinglive.payment.payment.service;

import com.shoppinglive.common.outbox.EventOutbox;
import com.shoppinglive.payment.payment.entity.Payment;
import com.shoppinglive.payment.payment.event.PaymentApproved;
import com.shoppinglive.payment.payment.event.PaymentOutcomeUnknown;
import com.shoppinglive.payment.payment.repository.PaymentRepository;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * APPROVING에 멈춘 결제(승인 처리 중 서버 종료 등)를 UNKNOWN으로 옮겨 바로 조회하게 하고 {@code PaymentOutcomeUnknown}을
 * 남긴다(PAY-RECOVER-01).
 */
@Service
public class ApprovingSweeper {
    private static final Logger log = LoggerFactory.getLogger(ApprovingSweeper.class);

    private final PaymentRepository payments;
    private final EventOutbox outbox;
    private final RecoveryProperties properties;

    public ApprovingSweeper(
            PaymentRepository payments, EventOutbox outbox, RecoveryProperties properties) {
        this.payments = payments;
        this.outbox = outbox;
        this.properties = properties;
    }

    /**
     * @return 옮긴 결제 수
     */
    @Transactional
    public int sweep() {
        List<Long> movedIds =
                payments.sweepStuckApproving(
                        properties.approvingStuckAfter().toSeconds(),
                        properties.checkDeadline().toSeconds(),
                        properties.sweepBatchSize());
        if (movedIds.isEmpty()) {
            return 0;
        }
        Instant unknownAt = Instant.now();
        for (Payment payment : payments.findAllById(movedIds)) {
            outbox.storeEvent(
                    PaymentApproved.TOPIC, PaymentOutcomeUnknown.of(payment, unknownAt).envelope());
        }
        log.warn("APPROVING에 멈춘 결제 {}건을 UNKNOWN으로 옮겼다", movedIds.size());
        return movedIds.size();
    }
}
