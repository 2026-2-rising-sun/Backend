package com.shoppinglive.catalog.product.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shoppinglive.catalog.security.CatalogSecuritySupport;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** ES 가 연결만 받고 응답하지 않는 상태. DB 연결 수만큼 목록 요청이 겹쳐도 연결을 붙잡지 않는지 본다. */
@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:catalog_search_hang;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.hikari.maximum-pool-size=2",
            "spring.elasticsearch.socket-timeout=3s"
        })
@AutoConfigureMockMvc
class ProductListSearchHangingHttpTest extends CatalogSecuritySupport {
    private static final ServerSocket ES = open();
    @Autowired MockMvc mvc;

    private static ServerSocket open() {
        try {
            return new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    @DynamicPropertySource
    static void elasticsearch(DynamicPropertyRegistry registry) {
        registry.add(
                "spring.elasticsearch.uris",
                () -> "http://" + ES.getInetAddress().getHostAddress() + ":" + ES.getLocalPort());
    }

    @AfterAll
    static void close() throws IOException {
        ES.close();
    }

    @Test
    @DisplayName("ES가 응답하지 않는 동안에도 상품 상세는 바로 응답하고 목록은 시간 제한 뒤 503이다")
    void detailRespondsWhileSearchHangs() throws Exception {
        Callable<Integer> list =
                () -> mvc.perform(get("/v1/products")).andReturn().getResponse().getStatus();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(list);
            var second = executor.submit(list);
            // 두 요청이 모두 ES 응답을 기다리기 시작할 때까지 기다린다.
            try (Socket one = ES.accept();
                    Socket two = ES.accept()) {
                assertThat(one.getInputStream().read()).isPositive();
                assertThat(two.getInputStream().read()).isPositive();
                long startedAt = System.nanoTime();
                mvc.perform(get("/v1/products/1")).andExpect(status().isNotFound());
                assertThat(Duration.ofNanos(System.nanoTime() - startedAt))
                        .isLessThan(Duration.ofSeconds(1));
                assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(503);
                assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(503);
            }
        }
    }
}
