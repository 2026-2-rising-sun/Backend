package com.shoppinglive.catalog.experiment;

import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.security.AuthenticatedUser;
import java.util.regex.Pattern;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 상품 카드 문구 실험의 그룹을 알려 준다. 로그인했으면 회원 ID, 아니면 화면이 보낸 방문자 ID 로 배정한다. 로그인했으면 visitorId 는 무시한다. */
@RestController
public class CopyExperimentController {
    private static final Pattern KEY = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    private static final Pattern VISITOR = Pattern.compile("[A-Za-z0-9-]{1,64}");

    private final CopyExperimentAssigner assigner;

    public CopyExperimentController(CopyExperimentAssigner assigner) {
        this.assigner = assigner;
    }

    @GetMapping("/v1/experiments/{experimentKey}/assignment")
    public ApiResponse<CopyAssignmentResponse> assignment(
            @PathVariable String experimentKey,
            @RequestParam(name = "visitorId", required = false) String visitorId,
            @AuthenticationPrincipal AuthenticatedUser member) {
        if (!KEY.matcher(experimentKey).matches()) {
            throw invalid("experimentKey 는 영문 소문자, 숫자, 하이픈으로 된 64자 이하여야 합니다.");
        }
        String subject = member != null ? member.memberId() : visitorId;
        if (member == null && (visitorId == null || !VISITOR.matcher(visitorId).matches())) {
            throw invalid("로그인하지 않았으면 visitorId(영문, 숫자, 하이픈 64자 이하)가 필요합니다.");
        }
        return ApiResponse.ok(
                new CopyAssignmentResponse(experimentKey, assigner.assign(experimentKey, subject)));
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.INVALID_REQUEST, message);
    }
}
