package com.shoppinglive.payment.routing.controller;

import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.payment.client.PgProvider;
import com.shoppinglive.payment.routing.dto.PgRoutingBlockResponse;
import com.shoppinglive.payment.routing.service.PgRouter;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** PG별 새 결제 차단 플래그(PAY-ROUTE-05). 모르는 pgProvider는 공통 처리기가 400 INVALID_REQUEST로 답한다. */
@RestController
@RequestMapping("/v1/internal/pg-routing-blocks")
@RequiredArgsConstructor
public class PgRoutingBlockController {
    private final PgRouter router;

    @GetMapping
    public ApiResponse<List<PgRoutingBlockResponse>> list() {
        return ApiResponse.ok(router.blocks());
    }

    @PutMapping("/{pgProvider}")
    public ApiResponse<PgRoutingBlockResponse> block(@PathVariable PgProvider pgProvider) {
        return ApiResponse.ok(router.block(pgProvider));
    }

    @DeleteMapping("/{pgProvider}")
    public ApiResponse<PgRoutingBlockResponse> unblock(@PathVariable PgProvider pgProvider) {
        return ApiResponse.ok(router.unblock(pgProvider));
    }
}
