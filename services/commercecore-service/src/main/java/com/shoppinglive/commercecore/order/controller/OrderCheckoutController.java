package com.shoppinglive.commercecore.order.controller;

import com.shoppinglive.commercecore.coupon.service.CouponPreviewService;
import com.shoppinglive.commercecore.order.dto.OrderCheckoutResponse;
import com.shoppinglive.commercecore.order.service.OrderCheckoutService;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.security.AuthenticatedUser;
import com.shoppinglive.common.web.QuantityParser;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 주문서 확인 API (주문 1).
 *
 * <p>경로를 {@code /v1/orders/checkout} 으로 두어 주문 조회({@code /v1/orders/{orderNumber}})와 같은 묶음에 둔다. 리터럴
 * 경로가 경로 변수보다 먼저 매칭되므로 충돌하지 않지만, 회귀를 막으려고 라우팅 테스트를 함께 둔다.
 */
@RestController
@RequestMapping("/v1/orders/checkout")
public class OrderCheckoutController {

    private final OrderCheckoutService orderCheckoutService;
    private final CouponPreviewService couponPreview;

    public OrderCheckoutController(
            OrderCheckoutService orderCheckoutService, CouponPreviewService couponPreview) {
        this.orderCheckoutService = orderCheckoutService;
        this.couponPreview = couponPreview;
    }

    /**
     * 주문서에 표시할 상품명·단가·수량·총액과 주문 가능 여부를 돌려준다.
     *
     * <p>이 호출은 재고를 잡지 않는다. 최종 확정은 주문 생성(주문 2)에서 다시 한다.
     */
    @GetMapping
    public OrderCheckoutResponse checkout(
            @AuthenticationPrincipal AuthenticatedUser member,
            @RequestParam(name = "productId", required = false) Long productId,
            @RequestParam(name = "quantity", required = false) String quantity,
            @RequestParam(name = "couponId", required = false) String couponId) {
        var checkout = orderCheckoutService.preview(productId, QuantityParser.parse(quantity));
        if (couponId != null && !checkout.orderable()) {
            throw new BusinessException(ErrorCode.CONFLICT, "쿠폰 대상 상품을 주문할 수 없습니다.");
        }
        var discount =
                couponPreview.preview(
                        member.memberId(),
                        couponId,
                        List.of(
                                new CouponPreviewService.PricedItem(
                                        "single", productId, checkout.totalAmount())));
        return OrderCheckoutResponse.from(checkout, discount);
    }
}
