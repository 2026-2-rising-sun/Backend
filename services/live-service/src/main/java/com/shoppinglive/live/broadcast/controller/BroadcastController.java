package com.shoppinglive.live.broadcast.controller;

import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.security.AuthenticatedUser;
import com.shoppinglive.live.broadcast.dto.BroadcastInput;
import com.shoppinglive.live.broadcast.dto.BroadcastPatchInput;
import com.shoppinglive.live.broadcast.dto.BroadcastResponse;
import com.shoppinglive.live.broadcast.entity.Broadcast;
import com.shoppinglive.live.broadcast.entity.BroadcastStatus;
import com.shoppinglive.live.broadcast.service.BroadcastEndNotifier;
import com.shoppinglive.live.broadcast.service.BroadcastService;
import com.shoppinglive.live.broadcast.service.BroadcastStartService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/seller/broadcasts")
public class BroadcastController {
    private final BroadcastService service;
    private final BroadcastStartService startService;
    private final BroadcastEndNotifier endNotifier;

    public BroadcastController(
            final BroadcastService service,
            final BroadcastStartService startService,
            final BroadcastEndNotifier endNotifier) {
        this.service = service;
        this.startService = startService;
        this.endNotifier = endNotifier;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<BroadcastResponse> register(
            @AuthenticationPrincipal final AuthenticatedUser seller,
            @RequestHeader("Idempotency-Key")
                    @Size(min = 1, max = 128, message = "Idempotency-Key는 1~128자여야 합니다.")
                    final String key,
            @Valid @RequestBody final BroadcastInput input) {
        return ApiResponse.ok(
                BroadcastResponse.from(service.register(seller.memberId(), key, input)));
    }

    /** 상세 ID 누락 검사는 기존 SELLER 인가 검사 이후에 수행한다. */
    @RequestMapping(
            path = "/",
            method = {RequestMethod.GET, RequestMethod.PATCH})
    public ApiResponse<Void> missingBroadcastId() {
        throw new BusinessException(ErrorCode.INVALID_REQUEST, "broadcastId 는 필수입니다.");
    }

    @PatchMapping("/{id}")
    public ApiResponse<BroadcastResponse> edit(
            @PathVariable final long id,
            @RequestParam
                    @NotNull(message = "version 파라미터는 필수입니다.")
                    @PositiveOrZero(message = "version은 0 이상이어야 합니다.")
                    final long version,
            @Valid @RequestBody final BroadcastPatchInput input,
            @AuthenticationPrincipal final AuthenticatedUser seller) {
        service.requireManageable(id, seller.memberId());
        return ApiResponse.ok(BroadcastResponse.from(service.edit(id, version, input)));
    }

    @PostMapping("/{id}/start")
    public ApiResponse<BroadcastResponse> start(
            @PathVariable final long id,
            @RequestParam @PositiveOrZero(message = "0 이상이어야 합니다.") final long expectedVersion,
            @AuthenticationPrincipal final AuthenticatedUser seller) {
        service.requireManageable(id, seller.memberId());
        return ApiResponse.ok(BroadcastResponse.from(startService.start(id, expectedVersion)));
    }

    @PostMapping("/{id}/end")
    public ApiResponse<BroadcastResponse> end(
            @PathVariable final long id, @AuthenticationPrincipal final AuthenticatedUser seller) {
        service.requireManageable(id, seller.memberId());
        final Broadcast ended = service.end(id);
        endNotifier.ended(ended);
        return ApiResponse.ok(BroadcastResponse.from(ended));
    }

    @GetMapping
    public ApiResponse<Page<BroadcastResponse>> list(
            @RequestParam(required = false) final BroadcastStatus status,
            @RequestParam(defaultValue = "0") final int page,
            @RequestParam(defaultValue = "20") final int size,
            @AuthenticationPrincipal final AuthenticatedUser seller) {
        return ApiResponse.ok(service.list(seller.memberId(), status, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<BroadcastResponse> detail(
            @PathVariable final long id, @AuthenticationPrincipal final AuthenticatedUser seller) {
        service.requireManageable(id, seller.memberId());
        return ApiResponse.ok(BroadcastResponse.from(service.get(id)));
    }
}
