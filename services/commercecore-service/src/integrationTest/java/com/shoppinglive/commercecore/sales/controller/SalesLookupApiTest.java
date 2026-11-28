package com.shoppinglive.commercecore.sales.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shoppinglive.commercecore.sales.entity.SalesStatus;
import com.shoppinglive.commercecore.sales.repository.SalesJpaRepository;
import com.shoppinglive.commercecore.sales.repository.SalesStockJpaRepository;
import com.shoppinglive.commercecore.sales.service.SalesLookupService;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 판매 일괄 조회의 입력 형식, 응답 배열의 필드와 HTTP 상태 코드를 검증한다. */
@SpringBootTest
@AutoConfigureMockMvc
class SalesLookupApiTest
        extends com.shoppinglive.commercecore.support.CommerceCoreSecurityTestSupport {

    private static final long FIRST_PRODUCT = 9_201L;
    private static final long SECOND_PRODUCT = 9_202L;
    private static final long UNREGISTERED_PRODUCT = 9_299L;

    @Autowired private MockMvc mockMvc;

    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired private SalesJpaRepository salesRepository;

    @Autowired private SalesStockJpaRepository salesStockRepository;

    @BeforeEach
    void setUp() {
        clean();
        register(FIRST_PRODUCT, 15_000L, SalesStatus.ON_SALE, 7, 2);
        register(SECOND_PRODUCT, 20_000L, SalesStatus.SOLD_OUT, 0, 0);
    }

    @AfterEach
    void tearDown() {
        clean();
    }

    private void clean() {
        jdbc.update("DELETE FROM sku");
        salesStockRepository.deleteAll();
        salesRepository.deleteAll();
    }

    private void register(
            long productId, long price, SalesStatus status, int available, int reserved) {
        com.shoppinglive.commercecore.sku.SkuFixtures.insert(
                jdbc, productId, price, status, available, reserved);
    }

    private ResultActions lookup(String query) throws Exception {
        return mockMvc.perform(get("/v1/sales" + query).header("X-Service-Token", CATALOG_TOKEN));
    }

    @DisplayName("쉼표로 구분한 상품 ID를 모두 조회한다")
    @Test
    void returnsAllSalesForCommaSeparatedProductIds() throws Exception {
        lookup("?productIds=" + FIRST_PRODUCT + "," + SECOND_PRODUCT)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @DisplayName("파라미터를 반복 지정한 상품 ID도 모두 조회한다")
    @Test
    void returnsAllSalesForRepeatedProductIdParameters() throws Exception {
        lookup("?productIds=" + FIRST_PRODUCT + "&productIds=" + SECOND_PRODUCT)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @DisplayName("판매 일괄 조회는 공통 봉투 없이 배열로 응답한다")
    @Test
    void returnsArrayWithoutResponseEnvelope() throws Exception {
        lookup("?productIds=" + FIRST_PRODUCT)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.success").doesNotExist())
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @DisplayName("판매 일괄 조회는 계약의 다섯 필드를 그대로 반환한다")
    @Test
    void returnsFiveRequiredSalesFields() throws Exception {
        lookup("?productIds=" + FIRST_PRODUCT)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].productId").value(FIRST_PRODUCT))
                .andExpect(jsonPath("$[0].salesId").isNumber())
                .andExpect(jsonPath("$[0].price").value(15_000))
                .andExpect(jsonPath("$[0].status").value("ON_SALE"))
                .andExpect(jsonPath("$[0].available").value(7));
    }

    @DisplayName("판매 일괄 조회에 내부 전용 필드를 노출하지 않는다")
    @Test
    void omitsInternalOnlyFields() throws Exception {
        lookup("?productIds=" + FIRST_PRODUCT)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].version").doesNotExist())
                .andExpect(jsonPath("$[0].reserved").doesNotExist());
    }

    @DisplayName("품절 상품도 판매 상태와 함께 반환한다")
    @Test
    void returnsSoldOutProductWithItsStatus() throws Exception {
        lookup("?productIds=" + SECOND_PRODUCT)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("SOLD_OUT"))
                .andExpect(jsonPath("$[0].available").value(0));
    }

    @DisplayName("미등록 상품만 제외하고 나머지 상품은 정상 반환한다")
    @Test
    void omitsMissingProductsAndReturnsRemainingSales() throws Exception {
        lookup("?productIds=" + FIRST_PRODUCT + "," + UNREGISTERED_PRODUCT)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].productId").value(FIRST_PRODUCT));
    }

    @DisplayName("모든 상품이 미등록이면 200과 빈 배열을 반환한다")
    @Test
    void returns200AndEmptyArrayWhenAllProductsAreMissing() throws Exception {
        lookup("?productIds=" + UNREGISTERED_PRODUCT)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @DisplayName("상품 ID 파라미터가 없으면 400으로 응답한다")
    @Test
    void returns400WhenProductIdsParameterIsMissing() throws Exception {
        lookup("").andExpect(status().isBadRequest());
    }

    @DisplayName("상품 ID 파라미터 값이 비어 있으면 200과 빈 배열을 반환한다")
    @Test
    void returns200AndEmptyArrayWhenProductIdsValueIsEmpty() throws Exception {
        lookup("?productIds=")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @DisplayName("상품 ID가 숫자가 아니면 400으로 응답한다")
    @Test
    void returns400ForNonNumericProductIds() throws Exception {
        lookup("?productIds=abc").andExpect(status().isBadRequest());
    }

    @DisplayName("상품 ID 개수가 상한을 넘으면 400으로 응답한다")
    @Test
    void returns400WhenProductIdCountExceedsLimit() throws Exception {
        String tooMany =
                LongStream.rangeClosed(1L, SalesLookupService.MAX_PRODUCT_IDS + 1)
                        .mapToObj(String::valueOf)
                        .collect(Collectors.joining(","));

        lookup("?productIds=" + tooMany).andExpect(status().isBadRequest());
    }

    @DisplayName("잘못된 판매 조회 요청은 공통 오류 형식으로 응답한다")
    @Test
    void returnsCommonErrorEnvelopeForInvalidRequest() throws Exception {
        lookup("?productIds=abc")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    }
}
