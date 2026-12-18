package com.shoppinglive.analytics.config;

import java.util.Properties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Configuration(proxyBeanMethods = false)
public class ClickHouseConfiguration {

    /**
     * 판매자 지표를 읽는 ClickHouse 연결. DataSource 를 빈으로 내놓으면 common-module 이 가져온 JPA 구성이 켜지므로 JdbcClient 만
     * 내놓는다. 조회할 때마다 연결하므로 ClickHouse 가 꺼져 있어도 앱은 뜨고 행동 기록 수집은 계속 받는다.
     */
    @Bean
    JdbcClient clickHouse(
            @Value("${shoppinglive.analytics.clickhouse.url}") String url,
            @Value("${shoppinglive.analytics.clickhouse.username}") String username,
            @Value("${shoppinglive.analytics.clickhouse.password}") String password) {
        Properties properties = new Properties();
        // 응답이 멈춘 ClickHouse 를 판매자 화면이 계속 기다리지 않게 한다.
        properties.setProperty("connection_timeout", "2000");
        properties.setProperty("socket_timeout", "5000");
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, username, password);
        dataSource.setConnectionProperties(properties);
        return JdbcClient.create(dataSource);
    }
}
