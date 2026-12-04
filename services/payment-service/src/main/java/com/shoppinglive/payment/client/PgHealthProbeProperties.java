package com.shoppinglive.payment.client;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** HALF_OPEN 시험 조회(PAY-CB-04). 값은 application.yml에 둔다. */
@ConfigurationProperties("payment.pg.health-probe")
public record PgHealthProbeProperties(boolean enabled, Duration interval, Duration readTimeout) {}
