package com.shoppinglive.commercecore.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.common.security.JsonSecurityErrorHandler;
import com.shoppinglive.common.web.WebConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Import(WebConfiguration.class)
public class CommerceCoreSecurityConfiguration {
    @Bean
    JsonSecurityErrorHandler securityErrors(final ObjectMapper mapper) {
        return new JsonSecurityErrorHandler(mapper);
    }

    @Bean
    SecurityFilterChain otherRequests(
            final HttpSecurity http, final JsonSecurityErrorHandler errors) throws Exception {
        return http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(
                        handler ->
                                handler.authenticationEntryPoint(errors)
                                        .accessDeniedHandler(errors))
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers(
                                                HttpMethod.GET,
                                                "/actuator/health",
                                                "/actuator/health/liveness",
                                                "/actuator/health/readiness")
                                        .permitAll()
                                        .anyRequest()
                                        .denyAll())
                .build();
    }
}
