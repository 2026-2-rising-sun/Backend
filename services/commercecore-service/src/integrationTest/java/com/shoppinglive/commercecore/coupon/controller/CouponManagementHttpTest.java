package com.shoppinglive.commercecore.coupon.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.shoppinglive.commercecore.coupon.dto.CouponSettings;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.service.CouponCreationService;
import com.shoppinglive.commercecore.product.dto.ProductSnapshot;
import com.shoppinglive.commercecore.product.service.InMemoryProductLookupStub;
import com.shoppinglive.commercecore.support.CommerceCoreSecurityTestSupport;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(
        properties =
                "spring.datasource.url=jdbc:h2:mem:coupon_management_http;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class CouponManagementHttpTest extends CommerceCoreSecurityTestSupport {
    @Autowired CouponCreationService couponCreation;
    @Autowired InMemoryProductLookupStub products;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM coupon_target");
        jdbc.update("DELETE FROM coupon_definition");
        products.clear();
    }

    @Test
    @DisplayName("로그인하지 않으면 판매자 쿠폰 목록을 조회할 수 없다")
    void rejectsAnonymousListRequest() throws Exception {
        mvc.perform(get("/v1/seller/coupons")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("판매자 역할이 없는 회원은 판매자 쿠폰 목록을 조회할 수 없다")
    void rejectsListRequestWithoutSellerRole() throws Exception {
        mvc.perform(get("/v1/seller/coupons").header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("판매자 역할이 있어도 다른 판매자의 쿠폰 상세는 조회할 수 없다")
    void rejectsAnotherSellersDetailRequest() throws Exception {
        var coupon = createUpcomingCoupon();
        String otherSellerToken = "Bearer " + TOKENS.token(MEMBER_A, Set.of("USER", "SELLER"));

        mvc.perform(
                        get("/v1/seller/coupons/{id}", coupon.id())
                                .header("Authorization", otherSellerToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("판매자가 버전 0으로 수정하면 버전은 1이 되고 같은 요청을 다시 보내면 충돌한다")
    void rejectsReplayOfEditWithStaleVersion() throws Exception {
        var coupon = createUpcomingCoupon();
        String editAtVersionZero = editRequestAtVersionZero(coupon);

        editCoupon(coupon.id(), editAtVersionZero)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1));
        editCoupon(coupon.id(), editAtVersionZero).andExpect(status().isConflict());
    }

    @Test
    @DisplayName("판매자 쿠폰 목록에 수정한 이름이 표시된다")
    void listsCouponUnderEditedName() throws Exception {
        var coupon = createUpcomingCoupon();
        editCoupon(coupon.id(), editRequestAtVersionZero(coupon)).andExpect(status().isOk());

        mvc.perform(get("/v1/seller/coupons").header("Authorization", sellerBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].name").value("edited"))
                .andExpect(jsonPath("$.data.totalElements").value(1));
    }

    private CouponDefinition createUpcomingCoupon() {
        Instant startsAt = Instant.now().plusSeconds(3600);
        Instant endsAt = startsAt.plusSeconds(3600);
        products.register(new ProductSnapshot(1L, "상품", null, SELLER));
        return couponCreation.create(
                SELLER,
                new CouponSettings("original", 100L, 1, startsAt, endsAt, endsAt, List.of(1L)));
    }

    private String editRequestAtVersionZero(CouponDefinition coupon) {
        return """
                {
                  "version": 0,
                  "settings": {
                    "name": "edited", "fixedDiscount": 200, "issuanceLimit": 2,
                    "startsAt": "%s", "endsAt": "%s", "expiresAt": "%s", "productIds": [1]
                  }
                }
                """
                .formatted(coupon.startsAt(), coupon.endsAt(), coupon.expiresAt());
    }

    private ResultActions editCoupon(String couponId, String requestBody) throws Exception {
        return mvc.perform(
                patch("/v1/seller/coupons/{id}", couponId)
                        .header("Authorization", sellerBearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody));
    }
}
