package com.shoppinglive.payment.routing.repository;

import com.shoppinglive.payment.client.PgProvider;
import com.shoppinglive.payment.routing.entity.PgRoutingBlock;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PgRoutingBlockRepository extends JpaRepository<PgRoutingBlock, PgProvider> {
    @Query("SELECT b.pgProvider FROM PgRoutingBlock b WHERE b.blocked = true")
    Set<PgProvider> findBlockedProviders();

    /** 처음 켤 때 행을 넣는다. 0이면 이미 행이 있다(UNIQUE 예외를 잡지 않으려고 ON CONFLICT). */
    @Modifying(clearAutomatically = true)
    @Query(
            value =
                    """
                    INSERT INTO pg_routing_block (pg_provider, blocked, updated_at)
                    VALUES (:pgProvider, true, now())
                    ON CONFLICT DO NOTHING
                    """,
            nativeQuery = true)
    int insertBlocked(@Param("pgProvider") String pgProvider);

    /** 값이 바뀔 때만 시각을 올린다. 0이면 이미 그 값이었거나 행이 없다(멱등). */
    @Modifying(clearAutomatically = true)
    @Query(
            value =
                    """
                    UPDATE pg_routing_block SET blocked = :blocked, updated_at = now()
                     WHERE pg_provider = :pgProvider AND blocked <> :blocked
                    """,
            nativeQuery = true)
    int updateBlocked(@Param("pgProvider") String pgProvider, @Param("blocked") boolean blocked);
}
