package com.shoppinglive.commercecore.support;

import com.shoppinglive.common.security.test.JwtTestTokens;
import com.shoppinglive.common.security.test.StubAccessSessionVerifier;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 임시 RSA 키와 실제 운영 검증기·필터를 사용해 인증을 검증한다. */
@Import(CommerceCoreSecurityTestSupport.SessionTestConfiguration.class)
public abstract class CommerceCoreSecurityTestSupport {
    @Autowired protected StubAccessSessionVerifier accessSessions;

    @BeforeEach
    void resetAccessSessionFixture() {
        accessSessions.reset();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SessionTestConfiguration {
        @Bean
        StubAccessSessionVerifier accessSessionVerifier() {
            return new StubAccessSessionVerifier();
        }
    }

    protected static final String MEMBER_A = "11111111-1111-4111-8111-111111111111";
    protected static final String MEMBER_B = "22222222-2222-4222-8222-222222222222";
    protected static final String SELLER = "33333333-3333-4333-8333-333333333333";
    protected static final String CATALOG_TOKEN = "test-inbound-catalog-commercecore-credential-32";
    protected static final String LIVE_TOKEN = "test-inbound-live-commerce-credential-32";
    protected static final JwtTestTokens TOKENS = new JwtTestTokens();
    private static final Path KEY_SET = keySet();

    private static Path keySet() {
        try {
            Path file = Files.createTempFile("commercecore-jwt-test-", ".jwks");
            Files.writeString(file, TOKENS.publicJwkSet().toString());
            file.toFile().deleteOnExit();
            return file;
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    @DynamicPropertySource
    static void securityProperties(DynamicPropertyRegistry properties) {
        properties.add("shoppinglive.security.jwt.issuer", () -> JwtTestTokens.ISSUER);
        properties.add("shoppinglive.security.jwt.audience", () -> JwtTestTokens.AUDIENCE);
        properties.add(
                "shoppinglive.security.jwt.public-key-set-location",
                () -> KEY_SET.toUri().toString());
        properties.add("shoppinglive.security.service-tokens.catalog", () -> CATALOG_TOKEN);
        properties.add("shoppinglive.security.service-tokens.live", () -> LIVE_TOKEN);
    }

    protected static String bearer(String memberId) {
        return "Bearer " + TOKENS.token(memberId, Set.of("USER"));
    }

    protected static String sellerBearer() {
        return "Bearer " + TOKENS.token(SELLER, Set.of("USER", "SELLER"));
    }
}
