package com.shoppinglive.catalog.banner;

import com.shoppinglive.common.core.ApiResponse;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 홈 배너. 로그인 없이 지금 걸린 배너를 모든 자리 한꺼번에 준다. */
@RestController
public class BannerController {
    private final CurrentBannerQuery query;

    public BannerController(CurrentBannerQuery query) {
        this.query = query;
    }

    @GetMapping("/v1/banners")
    public ApiResponse<List<BannerResponse>> current() {
        return ApiResponse.ok(query.findCurrent());
    }
}
