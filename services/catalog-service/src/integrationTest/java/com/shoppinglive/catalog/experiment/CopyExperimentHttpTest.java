package com.shoppinglive.catalog.experiment;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shoppinglive.catalog.security.CatalogSecuritySupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
        properties =
                "spring.datasource.url=jdbc:h2:mem:copy_experiment;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE")
@AutoConfigureMockMvc
@DisplayName("문구 A/B 배정 HTTP")
class CopyExperimentHttpTest extends CatalogSecuritySupport {
    private static final String PATH = "/v1/experiments/{key}/assignment";

    @Autowired MockMvc mvc;

    @Test
    @DisplayName("로그인하지 않은 사람은 방문자 ID로, 로그인한 사람은 회원 ID로 배정한다")
    void assignsByVisitorOrMember() throws Exception {
        // 칸 번호: visitor-1 은 9595(B), MEMBER_A 는 13(A). 기본 비율 50:50.
        mvc.perform(get(PATH, "benefit-label-v1").param("visitorId", "visitor-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.experimentKey").value("benefit-label-v1"))
                .andExpect(jsonPath("$.data.group").value("B"));
        mvc.perform(
                        get(PATH, "benefit-label-v1")
                                .param("visitorId", "visitor-1")
                                .header("Authorization", userBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.group").value("A"));
        mvc.perform(get(PATH, "benefit-label-v1").header("Authorization", userBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.group").value("A"));
    }

    @Test
    @DisplayName("방문자 ID가 없거나 형식이 틀리면 400이다")
    void rejectsMissingOrMalformedInput() throws Exception {
        mvc.perform(get(PATH, "benefit-label-v1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        mvc.perform(get(PATH, "benefit-label-v1").param("visitorId", "a b"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(PATH, "Benefit_Label").param("visitorId", "visitor-1"))
                .andExpect(status().isBadRequest());
    }
}
