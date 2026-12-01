package com.shoppinglive.payment.routing.service;

import com.shoppinglive.payment.client.PgCircuits;
import com.shoppinglive.payment.client.PgClients;
import com.shoppinglive.payment.client.PgProvider;
import com.shoppinglive.payment.routing.dto.PgRoutingBlockResponse;
import com.shoppinglive.payment.routing.repository.PgRoutingBlockRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

/** 새 결제(결제 생성·PG를 다시 고를 수 있는 결제창)의 PG 선택과 PG별 새 결제 차단 플래그. */
@Service
@EnableConfigurationProperties(PgRoutingProperties.class)
@RequiredArgsConstructor
public class PgRouter {
    private final PgRoutingProperties properties;
    private final PgCircuits circuits;
    private final PgClients clients;
    private final PgRoutingBlockRepository blocks;

    public Optional<PgProvider> pick() {
        return Optional.empty();
    }

    public List<PgRoutingBlockResponse> blocks() {
        throw new UnsupportedOperationException();
    }

    public PgRoutingBlockResponse block(PgProvider provider) {
        throw new UnsupportedOperationException();
    }

    public PgRoutingBlockResponse unblock(PgProvider provider) {
        throw new UnsupportedOperationException();
    }
}
