package com.shoppinglive.live.analytics.controller;

import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.security.AuthenticatedUser;
import com.shoppinglive.live.analytics.dto.InteractionInput;
import com.shoppinglive.live.analytics.service.EngagementRecorder;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 시청 화면의 노출·클릭·닫기 수집. 비로그인도 받으며 유효한 토큰이 있으면 회원 ID 를 함께 남긴다. */
@RestController
@RequestMapping("/v1/broadcasts/{id}/interactions")
public class InteractionController {
    private final EngagementRecorder engagement;

    public InteractionController(EngagementRecorder engagement) {
        this.engagement = engagement;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<Void> record(
            @PathVariable long id,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody InteractionInput input) {
        engagement.recordInteraction(id, user == null ? null : user.memberId(), input);
        return ApiResponse.ok(null);
    }
}
