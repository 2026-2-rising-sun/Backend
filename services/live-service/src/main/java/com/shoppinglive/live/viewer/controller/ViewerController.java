package com.shoppinglive.live.viewer.controller;

import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.security.AuthenticatedUser;
import com.shoppinglive.live.analytics.service.EngagementRecorder;
import com.shoppinglive.live.viewer.dto.ViewerHeartbeat;
import com.shoppinglive.live.viewer.dto.ViewerTotal;
import com.shoppinglive.live.viewer.service.ViewerPresenceService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/broadcasts/{id}/viewers")
public class ViewerController {
    private final ViewerPresenceService viewers;
    private final EngagementRecorder engagement;

    public ViewerController(ViewerPresenceService viewers, EngagementRecorder engagement) {
        this.viewers = viewers;
        this.engagement = engagement;
    }

    @GetMapping
    public ApiResponse<ViewerTotal> total(@PathVariable long id) {
        return ApiResponse.ok(viewers.total(id));
    }

    /** 집계에 성공한 heartbeat 만 시청 분으로 남긴다. 분석 기록은 응답을 바꾸지 않는다. */
    @PostMapping("/heartbeat")
    public ApiResponse<ViewerTotal> heartbeat(
            @PathVariable long id,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody ViewerHeartbeat input) {
        ViewerTotal total = viewers.heartbeat(id, input.viewerId());
        engagement.recordWatchMinute(id, input.viewerId(), user == null ? null : user.memberId());
        return ApiResponse.ok(total);
    }
}
