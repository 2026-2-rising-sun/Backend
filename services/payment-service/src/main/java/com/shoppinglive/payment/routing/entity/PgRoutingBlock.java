package com.shoppinglive.payment.routing.entity;

import com.shoppinglive.payment.client.PgProvider;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** PG별 새 결제 차단 플래그. 쓰기는 {@code PgRoutingBlockRepository}의 네이티브 SQL로만 하고 시각은 DB {@code now()}다. */
@Entity
@Table(name = "pg_routing_block")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PgRoutingBlock {
    @Id
    @Enumerated(EnumType.STRING)
    @Column(name = "pg_provider", length = 32)
    private PgProvider pgProvider;

    @Column(name = "blocked", nullable = false)
    private boolean blocked;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
