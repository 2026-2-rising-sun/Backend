package com.shoppinglive.catalog.banner;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shoppinglive.catalog.security.CatalogSecuritySupport;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
        properties =
                "spring.datasource.url=jdbc:h2:mem:banner_http;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE")
@AutoConfigureMockMvc
@DisplayName("홈 배너 HTTP")
class BannerHttpTest extends CatalogSecuritySupport {
    @Autowired MockMvc mvc;

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        CurrentBannerQuery fixedClockBannerQuery(NamedParameterJdbcTemplate jdbc) {
            return new CurrentBannerQuery(
                    jdbc, Clock.fixed(Instant.parse("2026-12-10T03:00:00Z"), ZoneOffset.UTC));
        }
    }

    @Test
    @DisplayName("로그인하지 않아도 지금 걸린 배너를 배너 ID와 자리와 함께 준다")
    void returnsCurrentBannersWithoutLogin() throws Exception {
        mvc.perform(get("/v1/banners"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(5))
                .andExpect(jsonPath("$.data[1].bannerId").value("sugyeol"))
                .andExpect(jsonPath("$.data[1].slot").value("HOME_BRAND_TOP"))
                .andExpect(jsonPath("$.data[1].displayOrder").value(1))
                .andExpect(jsonPath("$.data[1].eyebrow").value("단계별 피부 보습,"))
                .andExpect(jsonPath("$.data[1].headline[0]").value("수분결"))
                .andExpect(jsonPath("$.data[1].tags.length()").value(3))
                .andExpect(jsonPath("$.data[1].linkUrl").value("/?q=%EC%88%98%EB%B6%84%EA%B2%B0"))
                .andExpect(jsonPath("$.data[1].tone").value("sand"))
                .andExpect(jsonPath("$.data[2].bannerId").value("promo-today"))
                .andExpect(jsonPath("$.data[2].slot").value("HOME_HERO"))
                .andExpect(jsonPath("$.data[2].ctaLabel").value("오늘의 라이브 보기"))
                .andExpect(jsonPath("$.data[2].tags.length()").value(0))
                .andExpect(jsonPath("$.data[2].imageUrl").value(nullValue()));
    }

    @Test
    @DisplayName("로그인한 사람도 같은 배너를 받는다")
    void returnsBannersForMember() throws Exception {
        mvc.perform(get("/v1/banners").header("Authorization", userBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(5));
    }
}
