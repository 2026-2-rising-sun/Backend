package com.shoppinglive.commercecore.cart.controller;

import com.shoppinglive.commercecore.cart.dto.AddCartItemRequest;
import com.shoppinglive.commercecore.cart.dto.CartItemView;
import com.shoppinglive.commercecore.cart.dto.CartResponse;
import com.shoppinglive.commercecore.cart.dto.ChangeCartQuantityRequest;
import com.shoppinglive.commercecore.cart.service.CartDetailService;
import com.shoppinglive.commercecore.cart.service.CartService;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/cart/items")
@RequiredArgsConstructor
public class CartController {
    private final CartService cartService;
    private final CartDetailService cartDetailService;

    /** 이미 담은 SKU면 수량을 더하지 않고 거절한다. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CartItemView> add(
            @AuthenticationPrincipal AuthenticatedUser member,
            @Valid @RequestBody AddCartItemRequest request) {
        return ApiResponse.ok(
                cartService.addItem(memberId(member), request.skuId(), request.quantity()));
    }

    @GetMapping
    public ApiResponse<CartResponse> list(@AuthenticationPrincipal AuthenticatedUser member) {
        return ApiResponse.ok(cartDetailService.getCart(memberId(member)));
    }

    @PatchMapping("/{skuId}")
    public ApiResponse<CartItemView> changeQuantity(
            @AuthenticationPrincipal AuthenticatedUser member,
            @PathVariable @Positive long skuId,
            @Valid @RequestBody ChangeCartQuantityRequest request) {
        return ApiResponse.ok(
                cartService.changeQuantity(memberId(member), skuId, request.quantity()));
    }

    @DeleteMapping("/{skuId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(
            @AuthenticationPrincipal AuthenticatedUser member, @PathVariable @Positive long skuId) {
        cartService.removeItem(memberId(member), skuId);
    }

    private static UUID memberId(AuthenticatedUser member) {
        return UUID.fromString(member.memberId());
    }
}
