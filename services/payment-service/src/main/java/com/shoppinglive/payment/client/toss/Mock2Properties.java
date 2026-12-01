package com.shoppinglive.payment.client.toss;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("payment.pg.mock2")
public record Mock2Properties(
        String baseUrl,
        String secretKey,
        @DefaultValue("3s") Duration connectTimeout,
        @DefaultValue("60s") Duration readTimeout) {
    @Override
    public String toString() {
        return "Mock2Properties[baseUrl=%s, secretKey=***, connectTimeout=%s, readTimeout=%s]"
                .formatted(baseUrl, connectTimeout, readTimeout);
    }
}
