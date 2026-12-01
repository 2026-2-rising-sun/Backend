package com.shoppinglive.payment.routing.service;

import com.shoppinglive.payment.client.PgCircuits;
import com.shoppinglive.payment.client.PgClients;
import com.shoppinglive.payment.client.PgProvider;
import com.shoppinglive.payment.routing.dto.PgRoutingBlockResponse;
import com.shoppinglive.payment.routing.repository.PgRoutingBlockRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 새 결제(결제 생성·PG를 다시 고를 수 있는 결제창)의 PG 선택과 PG별 새 결제 차단 플래그. 차단 플래그는 캐시 없이 고를 때마다 DB에서 읽어 모든 인스턴스에 바로
 * 적용된다. 서킷 상태는 이 인스턴스의 메모리 값이다.
 */
@Slf4j
@Service
@EnableConfigurationProperties(PgRoutingProperties.class)
@RequiredArgsConstructor
public class PgRouter {
    private final PgRoutingProperties properties;
    private final PgCircuits circuits;
    private final PgClients clients;
    private final PgRoutingBlockRepository blocks;

    /** 우선순위대로 설정이 있고, 서킷이 CLOSED이고, 차단 플래그가 꺼진 첫 PG. 없으면 빈 값이다(PAY-ROUTE-01·02). */
    public Optional<PgProvider> pick() {
        Set<PgProvider> blocked = blocks.findBlockedProviders();
        return properties.order().stream()
                .filter(clients::isConfigured)
                .filter(pg -> !blocked.contains(pg))
                .filter(pg -> circuits.forProvider(pg).state() == State.CLOSED)
                .findFirst();
    }

    /** 모든 PG를 우선순위 순서로, 우선순위에 없는 PG는 뒤에 둔다. */
    @Transactional(readOnly = true)
    public List<PgRoutingBlockResponse> blocks() {
        return Stream.concat(properties.order().stream(), Arrays.stream(PgProvider.values()))
                .distinct()
                .map(this::current)
                .toList();
    }

    @Transactional
    public PgRoutingBlockResponse block(PgProvider provider) {
        if (blocks.insertBlocked(provider.name()) == 0) {
            blocks.updateBlocked(provider.name(), true);
        }
        PgRoutingBlockResponse result = current(provider);
        log.warn("PG 새 결제 차단 켬: pgProvider={}, updatedAt={}", provider, result.updatedAt());
        return result;
    }

    @Transactional
    public PgRoutingBlockResponse unblock(PgProvider provider) {
        blocks.updateBlocked(provider.name(), false);
        PgRoutingBlockResponse result = current(provider);
        log.info("PG 새 결제 차단 끔: pgProvider={}, updatedAt={}", provider, result.updatedAt());
        return result;
    }

    private PgRoutingBlockResponse current(PgProvider provider) {
        return blocks.findById(provider)
                .map(b -> new PgRoutingBlockResponse(provider, b.isBlocked(), b.getUpdatedAt()))
                .orElseGet(() -> new PgRoutingBlockResponse(provider, false, null));
    }
}
