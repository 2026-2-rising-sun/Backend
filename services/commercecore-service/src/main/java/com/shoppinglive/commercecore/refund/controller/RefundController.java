package com.shoppinglive.commercecore.refund.controller;

import com.shoppinglive.commercecore.refund.dto.CreateRefundRequest;
import com.shoppinglive.commercecore.refund.dto.RefundCommand;
import com.shoppinglive.commercecore.refund.dto.RefundReceipt;
import com.shoppinglive.commercecore.refund.dto.RefundView;
import com.shoppinglive.commercecore.refund.service.RefundQueryService;
import com.shoppinglive.commercecore.refund.service.RefundService;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/orders/{orderNumber}/refunds")
@RequiredArgsConstructor
public class RefundController {
    private final RefundService refundService;
    private final RefundQueryService refundQueryService;

    /** 접수만 하고 반환한다. 실제 환불 결과는 목록 조회로 확인한다. */
    @PostMapping
    public ApiResponse<RefundReceipt> request(
            @AuthenticationPrincipal AuthenticatedUser member,
            @PathVariable String orderNumber,
            @RequestHeader("X-Idempotency-Key") @NotBlank @Size(max = 128) String idempotencyKey,
            @Valid @RequestBody CreateRefundRequest request) {
        List<RefundCommand.Item> items =
                request.items().stream()
                        .map(item -> new RefundCommand.Item(item.orderItemId(), item.quantity()))
                        .toList();
        return ApiResponse.ok(
                refundService.requestRefund(
                        new RefundCommand(
                                UUID.fromString(member.memberId()),
                                orderNumber,
                                idempotencyKey,
                                items)));
    }

    @GetMapping
    public ApiResponse<List<RefundView>> list(
            @AuthenticationPrincipal AuthenticatedUser member, @PathVariable String orderNumber) {
        return ApiResponse.ok(
                refundQueryService.listRefunds(UUID.fromString(member.memberId()), orderNumber));
    }
}
