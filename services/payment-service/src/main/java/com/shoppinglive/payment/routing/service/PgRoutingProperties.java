package com.shoppinglive.payment.routing.service;

import com.shoppinglive.payment.client.PgProvider;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 새 결제의 PG 우선순위(PAY-ROUTE-01, PAY-CB-05). 값은 application.yml에만 둔다. */
@ConfigurationProperties("payment.pg.routing")
public record PgRoutingProperties(List<PgProvider> order) {
    public PgRoutingProperties {
        if (order == null || order.isEmpty()) {
            throw new IllegalStateException("payment.pg.routing.order 설정이 필요합니다");
        }
        order = List.copyOf(order);
    }
}
