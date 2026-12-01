package com.shoppinglive.payment.client.toss;

import com.shoppinglive.payment.client.PgClient;
import com.shoppinglive.payment.client.PgClients;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

/**
 * 토스 HTTP 연결 설정. 공통 ServiceRestClientFactory는 내부 서비스 토큰 헤더를 붙이므로 쓰지 않는다.
 *
 * <p>테스트가 MockRestServiceServer를 연결할 수 있게 RestClient를 만들기 전의 Builder를 돌려준다.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({TossProperties.class, Mock2Properties.class})
public class TossClientConfiguration {

    private static final Logger log = LoggerFactory.getLogger(TossClientConfiguration.class);

    @Bean
    PgClient mock2PaymentsClient(Mock2Properties p, TossProperties toss) {
        if (!StringUtils.hasText(p.baseUrl()) && !StringUtils.hasText(p.secretKey())) {
            return null;
        }
        if (!StringUtils.hasText(p.baseUrl()) || !StringUtils.hasText(p.secretKey())) {
            throw new IllegalStateException("MOCK_2 PG의 base-url과 secret-key를 모두 설정해야 합니다");
        }
        // 복구 대기시간이 토스 최대 호출 시간 기준이므로 2차 PG가 더 길면 진행 중 호출을 실패로 오판한다.
        if (p.connectTimeout().compareTo(toss.connectTimeout()) > 0
                || p.readTimeout().compareTo(toss.readTimeout()) > 0) {
            throw new IllegalStateException("MOCK_2 타임아웃은 토스보다 길 수 없습니다");
        }
        TossProperties properties =
                new TossProperties(p.baseUrl(), p.secretKey(), p.connectTimeout(), p.readTimeout());
        return new TossPaymentsClient(
                configure(RestClient.builder(), properties).build(),
                p.connectTimeout().plus(p.readTimeout()));
    }

    @Bean
    PgClients pgClients(
            ObjectProvider<TossPaymentsClient> tossClients,
            BeanFactory beanFactory,
            @Qualifier("mock2PaymentsClient") ObjectProvider<PgClient> mock2) {
        TossPaymentsClient toss = tossClients.getIfUnique();
        if (toss == null) {
            toss = beanFactory.getBean("tossPaymentsClient", TossPaymentsClient.class);
        }
        return new PgClients(toss, mock2.getIfAvailable());
    }

    @Bean
    // Boot의 RestClient.Builder는 공통 커스터마이저(내부 요청 ID 헤더)를 붙이므로 쓰지 않는다.
    TossPaymentsClient tossPaymentsClient(TossProperties properties) {
        if (!StringUtils.hasText(properties.secretKey())) {
            log.warn(
                    "payment.toss.secret-key(PAYMENT_TOSS_SECRET_KEY)가 비어 있어 토스를 호출하지 않고 모든 호출을 NotSent로 돌려준다.");
            return TossPaymentsClient.withoutSecretKey();
        }
        return new TossPaymentsClient(
                configure(RestClient.builder(), properties).build(),
                properties.connectTimeout().plus(properties.readTimeout()));
    }

    static RestClient.Builder configure(RestClient.Builder builder, TossProperties properties) {
        if (!StringUtils.hasText(properties.baseUrl())) {
            throw new IllegalStateException(
                    "payment.toss.base-url(PAYMENT_TOSS_BASE_URL) 설정이 필요합니다.");
        }
        HttpClient httpClient =
                HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());
        String credentials = properties.secretKey() + ":";
        return builder.baseUrl(properties.baseUrl())
                .defaultHeader(
                        HttpHeaders.AUTHORIZATION,
                        "Basic "
                                + Base64.getEncoder()
                                        .encodeToString(
                                                credentials.getBytes(StandardCharsets.UTF_8)))
                .requestFactory(requestFactory);
    }
}
