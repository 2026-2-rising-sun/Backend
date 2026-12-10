package com.shoppinglive.catalog.banner;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

@Configuration(proxyBeanMethods = false)
class BannerConfiguration {

    @Bean
    CurrentBannerQuery currentBannerQuery(NamedParameterJdbcTemplate jdbc) {
        return new CurrentBannerQuery(jdbc, Clock.systemUTC());
    }
}
