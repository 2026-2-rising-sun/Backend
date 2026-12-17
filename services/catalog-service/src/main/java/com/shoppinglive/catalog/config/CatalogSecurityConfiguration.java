package com.shoppinglive.catalog.config;

import com.shoppinglive.common.security.JsonSecurityErrorHandler;
import com.shoppinglive.common.security.MemberJwtAuthenticationConverter;
import com.shoppinglive.common.security.ServiceCallerTokenValidator;
import com.shoppinglive.common.security.ServiceTokenAuthenticationFilter;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

@Configuration(proxyBeanMethods = false)
public class CatalogSecurityConfiguration {
    @Bean
    @Order(1)
    SecurityFilterChain internalRequests(
            HttpSecurity http, ServiceCallerTokenValidator callers, JsonSecurityErrorHandler errors)
            throws Exception {
        return stateless(http.securityMatcher("/v1/internal/**"), errors)
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers(
                                                HttpMethod.POST,
                                                "/v1/internal/product-displays",
                                                "/v1/internal/product-displays/current")
                                        .hasAuthority("SERVICE_commercecore")
                                        .requestMatchers(
                                                HttpMethod.GET, "/v1/internal/product-categories")
                                        .hasAuthority("SERVICE_analytics")
                                        .anyRequest()
                                        .denyAll())
                .addFilterBefore(
                        new ServiceTokenAuthenticationFilter(callers, errors),
                        AnonymousAuthenticationFilter.class)
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain products(
            HttpSecurity http,
            MemberJwtAuthenticationConverter converter,
            JsonSecurityErrorHandler errors,
            Environment environment)
            throws Exception {
        return stateless(http, errors)
                .cors(Customizer.withDefaults())
                .authorizeHttpRequests(
                        auth -> {
                            auth.dispatcherTypeMatchers(DispatcherType.ERROR)
                                    .permitAll()
                                    .requestMatchers(
                                            HttpMethod.GET,
                                            "/actuator/health/readiness",
                                            "/actuator/health/liveness",
                                            "/v1/products",
                                            "/v1/products/",
                                            "/v1/products/{id}",
                                            "/v1/products/{id}/purchase-check",
                                            "/v1/products/{id}/coupons",
                                            "/v1/product-images/{imageKey}",
                                            "/v1/experiments/{experimentKey}/assignment",
                                            "/v1/banners")
                                    .permitAll()
                                    .requestMatchers("/v1/seller/products/**")
                                    .hasRole("SELLER");
                            auth.anyRequest().denyAll();
                        })
                .oauth2ResourceServer(
                        oauth ->
                                oauth.jwt(jwt -> jwt.jwtAuthenticationConverter(converter))
                                        .authenticationEntryPoint(errors)
                                        .accessDeniedHandler(errors)
                                        .withObjectPostProcessor(errors.bearerFailureHandler()))
                .build();
    }

    private HttpSecurity stateless(HttpSecurity http, JsonSecurityErrorHandler errors)
            throws Exception {
        // 명시적인 Bearer·서비스 헤더만 허용하고 쿠키로 인증하지 않는다.
        return http.csrf(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(
                        exceptions ->
                                exceptions
                                        .authenticationEntryPoint(errors)
                                        .accessDeniedHandler(errors));
    }
}
