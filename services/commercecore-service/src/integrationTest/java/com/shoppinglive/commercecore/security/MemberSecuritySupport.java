package com.shoppinglive.commercecore.security;

import com.shoppinglive.common.security.test.JwtTestTokens;
import com.shoppinglive.common.security.test.StubAccessSessionVerifier;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 회원 토큰의 서명은 실제로 검증하고 Member 서비스의 세션 확인만 대신한다. */
@Import(MemberSecuritySupport.SessionConfiguration.class)
public abstract class MemberSecuritySupport {
    private static final JwtTestTokens TOKENS = new JwtTestTokens();
    private static final String PUBLIC_KEY_FILE = writePublicKey();

    @TestConfiguration(proxyBeanMethods = false)
    static class SessionConfiguration {
        @Bean
        StubAccessSessionVerifier accessSessionVerifier() {
            return new StubAccessSessionVerifier();
        }
    }

    @DynamicPropertySource
    static void memberToken(DynamicPropertyRegistry properties) {
        properties.add("shoppinglive.security.jwt.public-key-set-location", () -> PUBLIC_KEY_FILE);
    }

    protected static String bearer(String memberId, String role) {
        return "Bearer " + TOKENS.token(memberId, Set.of(role));
    }

    private static String writePublicKey() {
        try {
            Path file = Files.createTempFile("core-test-public-", ".jwks");
            Files.writeString(file, TOKENS.publicJwkSet().toString());
            file.toFile().deleteOnExit();
            return file.toUri().toString();
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
