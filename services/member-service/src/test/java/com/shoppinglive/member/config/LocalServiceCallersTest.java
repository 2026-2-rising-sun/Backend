package com.shoppinglive.member.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.common.security.ServiceCallerProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class LocalServiceCallersTest {
    private final ApplicationContextRunner runner =
            new ApplicationContextRunner()
                    .withInitializer(new ConfigDataApplicationContextInitializer());

    @Test
    @DisplayName("일반 로컬에서는 기존 Live 토큰이 있어도 Live 호출자를 등록하지 않는다")
    void omitsLiveFromLocalCallers() {
        runner.withPropertyValues(
                        "spring.profiles.active=local",
                        "LIVE_MEMBER_SERVICE_TOKEN=previous-live-token")
                .run(
                        context -> {
                            var callers =
                                    Binder.get(context.getEnvironment())
                                            .bind(
                                                    "shoppinglive.security",
                                                    ServiceCallerProperties.class)
                                            .get();
                            assertThat(callers.serviceTokens())
                                    .containsOnlyKeys(
                                            "catalog", "commercecore", "notification", "analytics");
                        });
    }

    @Test
    @DisplayName("공유 dev의 Live 호출자 등록을 유지한다")
    void keepsLiveCallerInDev() {
        runner.withPropertyValues(
                        "spring.profiles.active=dev",
                        "LIVE_MEMBER_SERVICE_TOKEN=existing-live-token")
                .run(
                        context ->
                                assertThat(
                                                context.getEnvironment()
                                                        .getProperty(
                                                                "shoppinglive.security.service-tokens.live"))
                                        .isEqualTo("existing-live-token"));
    }
}
