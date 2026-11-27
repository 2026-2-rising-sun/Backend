package com.shoppinglive.commercecore.product.support;

import com.shoppinglive.commercecore.support.CommerceCoreSecurityTestSupport;
import com.shoppinglive.common.security.test.JwtTestTokens;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

public abstract class ProductSecuritySupport extends CommerceCoreSecurityTestSupport {
    protected static final String MEMBER_SERVICE_TOKEN =
            "test-member-shopping-credential-0000000001";
    private static final Path IMAGE_DIR = temporaryImages();

    private static java.nio.file.Path temporaryImages() {
        try {
            return Files.createTempDirectory("core-product-test-images-");
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    @DynamicPropertySource
    static void productHttpProperties(DynamicPropertyRegistry properties) {
        properties.add("commercecore.image.storage.dir", () -> IMAGE_DIR.toString());
        properties.add("shoppinglive.security.service-tokens.member", () -> MEMBER_SERVICE_TOKEN);
    }

    protected static String sellerOnlyBearer() {
        return "Bearer " + TOKENS.token(JwtTestTokens.SELLER, Set.of("SELLER"));
    }

    protected static String userBearer() {
        return bearer(JwtTestTokens.MEMBER_A);
    }
}
