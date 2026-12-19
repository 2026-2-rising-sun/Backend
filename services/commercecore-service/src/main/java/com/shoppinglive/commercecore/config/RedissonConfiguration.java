package com.shoppinglive.commercecore.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class RedissonConfiguration {
    /** 쿠폰 발급 락에 쓴다. 첫 요청 때 연결해 Redis 없이도 앱과 테스트 컨텍스트가 뜬다. */
    @Bean(destroyMethod = "shutdown")
    RedissonClient redissonClient(
            @Value("${commercecore.coupon.claim-lock.redis-address}") String redisAddress) {
        Config config = new Config();
        config.setLazyInitialization(true);
        // Redis 장애 때 발급 요청이 오래 붙잡히지 않게 짧게 끊는다.
        config.useSingleServer().setAddress(redisAddress).setConnectTimeout(1000).setTimeout(1000);
        return Redisson.create(config);
    }
}
