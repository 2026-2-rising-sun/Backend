package com.shoppinglive.commercecore.observability;

import com.shoppinglive.commercecore.order.dto.OrderCreationResult;
import com.shoppinglive.commercecore.order.service.PaymentGroupService;
import com.shoppinglive.commercecore.payment.service.KafkaRefundService;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.observability.BusinessTelemetry;
import io.micrometer.core.instrument.Tags;
import java.util.*;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 지정한 업무 경계의 반환값만 관측한다. 요청 인자·결제수단·회원 정보는 기록하지 않는다. */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
@ConditionalOnProperty(name = "shoppinglive.observability.enabled", havingValue = "true")
public class CommerceCoreObservation {
    private final BusinessTelemetry telemetry;

    public CommerceCoreObservation(BusinessTelemetry telemetry) {
        this.telemetry = telemetry;
    }

    @Around(
            "execution(* com.shoppinglive.commercecore.order.service.OrderCreationService.create*(..)) || execution(* com.shoppinglive.commercecore.order.service.PaymentGroupService.create(..))")
    public Object order(ProceedingJoinPoint call) throws Throwable {
        try {
            Object value = call.proceed();
            boolean created;
            Map<String, Object> ids;
            String unit;
            if (value instanceof OrderCreationResult result) {
                created = result.created();
                ids = Map.of("orderNumber", result.order().getOrderNumber());
                unit = "order";
            } else if (value instanceof PaymentGroupService.Creation result) {
                created = result.created();
                ids = Map.of("groupNumber", result.group().groupNumber());
                unit = "group";
            } else return value;
            String requestResult;
            if (created) {
                requestResult = "created";
            } else {
                requestResult = "replayed";
            }
            telemetry.count(
                    "shoppinglive.order.requests",
                    Tags.of("unit", unit, "result", requestResult, "reason", "none"),
                    ids);
            return value;
        } catch (Throwable failure) {
            String reason;
            if (failure instanceof BusinessException business) {
                reason = business.errorCode().name();
            } else {
                reason = "unexpected";
            }
            String unit;
            if (call.getTarget() instanceof PaymentGroupService) {
                unit = "group";
            } else {
                unit = "order";
            }
            telemetry.failure(
                    "shoppinglive.order.requests",
                    Tags.of("unit", unit, "result", "rejected", "reason", reason),
                    Map.of());
            throw failure;
        }
    }

    @Around(
            "execution(* com.shoppinglive.commercecore.payment.service.KafkaRefundService.request(..))")
    public Object refundRequested(ProceedingJoinPoint call) throws Throwable {
        var result = (KafkaRefundService.RequestResult) call.proceed();
        String requestResult;
        if (result.created()) {
            requestResult = "accepted";
        } else {
            requestResult = "replayed";
        }
        telemetry.count(
                "shoppinglive.payment.operations",
                Tags.of("operation", "refund_intake", "result", requestResult),
                Map.of(
                        "refundRequestId",
                        result.refund().id(),
                        "groupNumber",
                        result.refund().paymentGroupNumber()));
        return result;
    }

    @Around(
            "execution(* com.shoppinglive.commercecore.order.service.PaymentGroupService.cancel(..)) || execution(* com.shoppinglive.commercecore.order.service.PaymentGroupService.processPaymentDeadlineIfDue(..))")
    public Object lifecycle(ProceedingJoinPoint call) throws Throwable {
        try {
            return call.proceed();
        } catch (Throwable failure) {
            String operation;
            if (call.getSignature().getName().equals("cancel")) {
                operation = "cancel";
            } else {
                operation = "expire";
            }
            telemetry.failure(
                    "shoppinglive.lifecycle.failures", Tags.of("operation", operation), Map.of());
            throw failure;
        }
    }
}
