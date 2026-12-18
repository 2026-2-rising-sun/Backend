package com.shoppinglive.analytics.seller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shoppinglive.analytics.security.AnalyticsSecuritySupport;
import com.shoppinglive.analytics.seller.SellerMetricsReader.SalesSummary;
import com.shoppinglive.common.security.test.JwtTestTokens;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("판매자 지표 HTTP")
class SellerMetricsHttpTest extends AnalyticsSecuritySupport {
    private static final LocalDate FROM = LocalDate.parse("2026-12-01");
    private static final LocalDate TO = LocalDate.parse("2026-12-07");

    @Autowired MockMvc mvc;
    // 테스트 설정의 ClickHouse 주소는 열려 있지 않다. 응답을 정한 테스트만 조회 결과를 바꾼다.
    @MockitoSpyBean SellerMetricsReader reader;

    private static String sellerBearer() {
        return "Bearer " + TOKENS.token(JwtTestTokens.MEMBER_B, Set.of("SELLER"));
    }

    @Test
    @DisplayName("[ANA-SELLER-01] 세 지표 모두 요청 값이 아니라 토큰의 판매자 ID로 조회한다")
    void readsOnlyTokenSeller() throws Exception {
        doReturn(new SalesSummary(1, 2, 3000, 0, 3000))
                .when(reader)
                .salesSummary(anyString(), any(), any());
        doReturn(List.of()).when(reader).skuRankings(anyString(), any(), any());
        doReturn(List.of()).when(reader).couponPerformance(anyString(), any(), any());

        for (String path : List.of("sales-summary", "sku-rankings", "coupon-performance")) {
            mvc.perform(
                            get("/v1/seller/" + path)
                                    .param("from", FROM.toString())
                                    .param("to", TO.toString())
                                    .param("sellerId", JwtTestTokens.MEMBER_A)
                                    .header("Authorization", sellerBearer()))
                    .andExpect(status().isOk());
        }

        verify(reader).salesSummary(JwtTestTokens.MEMBER_B, FROM, TO);
        verify(reader).skuRankings(JwtTestTokens.MEMBER_B, FROM, TO);
        verify(reader).couponPerformance(JwtTestTokens.MEMBER_B, FROM, TO);
        verify(reader, never()).salesSummary(eq(JwtTestTokens.MEMBER_A), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"sales-summary", "sku-rankings", "coupon-performance"})
    @DisplayName("[ANA-SELLER-02] 판매자가 아닌 회원 토큰은 403이고 지표를 조회하지 않는다")
    void rejectsBuyer(String path) throws Exception {
        mvc.perform(
                        get("/v1/seller/" + path)
                                .param("from", FROM.toString())
                                .param("to", TO.toString())
                                .header("Authorization", userBearer()))
                .andExpect(status().isForbidden());

        verify(reader, never()).salesSummary(anyString(), any(), any());
        verify(reader, never()).skuRankings(anyString(), any(), any());
        verify(reader, never()).couponPerformance(anyString(), any(), any());
    }

    @Test
    @DisplayName("[ANA-SELLER-05] ClickHouse에 연결하지 못하면 503으로 답한다")
    void answers503WhenClickHouseIsDown() throws Exception {
        mvc.perform(
                        get("/v1/seller/sales-summary")
                                .param("from", FROM.toString())
                                .param("to", TO.toString())
                                .header("Authorization", sellerBearer()))
                .andExpect(status().isServiceUnavailable());
    }
}
