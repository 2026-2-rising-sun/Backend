package com.shoppinglive.commercecore.order.repository;

import com.shoppinglive.commercecore.order.entity.Order;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.*;

public interface OrderRepository extends JpaRepository<Order, Long> {
    Optional<Order> findByMemberIdAndRequestKey(UUID memberId, String requestKey);

    Optional<Order> findByMemberIdAndOrderNumber(UUID memberId, String orderNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Order> findLockedById(long id);

    @Query(
            value =
                    """
            select id from orders
            where (status = 'PENDING' and expires_at <= clock_timestamp())
               or (status = 'PROCESSING' and processing_expires_at <= clock_timestamp())
            order by id limit 200
            """,
            nativeQuery = true)
    java.util.List<Long> findDueIds();

    @Query(value = "select clock_timestamp()", nativeQuery = true)
    Instant databaseTime();
}
