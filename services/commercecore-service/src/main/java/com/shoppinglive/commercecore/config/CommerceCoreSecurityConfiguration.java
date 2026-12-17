package com.shoppinglive.commercecore.config;

import com.shoppinglive.common.security.AuthenticationConfiguration;
import com.shoppinglive.common.security.JsonSecurityErrorHandler;
import com.shoppinglive.common.security.MemberJwtAuthenticationConverter;
import com.shoppinglive.common.security.ServiceCallerProperties;
import com.shoppinglive.common.security.ServiceCallerTokenValidator;
import com.shoppinglive.common.security.ServiceTokenAuthenticationFilter;
import com.shoppinglive.common.web.WebConfiguration;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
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
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Import({WebConfiguration.class, AuthenticationConfiguration.class})
public class CommerceCoreSecurityConfiguration {
    @Bean
    @Order(1)
    SecurityFilterChain catalogRequests(
            final HttpSecurity http,
            final ServiceCallerProperties callers,
            final JsonSecurityErrorHandler errors,
            @Value("${CATALOG_COMMERCECORE_SERVICE_TOKEN:}") final String catalogToken)
            throws Exception {
        final Map<String, String> tokens = new HashMap<>(callers.serviceTokens());
        if (!catalogToken.isEmpty()) {
            tokens.putIfAbsent("catalog", catalogToken);
        }

        return http.securityMatcher("/v1/internal/skus/**", "/v1/internal/coupon-snapshots/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(
                        handler ->
                                handler.authenticationEntryPoint(errors)
                                        .accessDeniedHandler(errors))
                .authorizeHttpRequests(auth -> auth.anyRequest().hasAuthority("SERVICE_catalog"))
                .addFilterBefore(
                        new ServiceTokenAuthenticationFilter(
                                new ServiceCallerTokenValidator(tokens), errors),
                        AnonymousAuthenticationFilter.class)
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain memberRequests(
            final HttpSecurity http,
            final MemberJwtAuthenticationConverter converter,
            final JsonSecurityErrorHandler errors)
            throws Exception {
        return http.securityMatcher(
                        "/v1/orders/**",
                        "/v1/cart/**",
                        "/v1/coupons/**",
                        "/v1/me/coupons",
                        "/v1/seller/coupons/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(
                        handler ->
                                handler.authenticationEntryPoint(errors)
                                        .accessDeniedHandler(errors))
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers("/v1/seller/**")
                                        .hasRole("SELLER")
                                        .anyRequest()
                                        .hasAnyRole("USER", "SELLER"))
                .oauth2ResourceServer(
                        oauth ->
                                oauth.jwt(jwt -> jwt.jwtAuthenticationConverter(converter))
                                        .authenticationEntryPoint(errors)
                                        .accessDeniedHandler(errors)
                                        .withObjectPostProcessor(errors.bearerFailureHandler()))
                .build();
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
