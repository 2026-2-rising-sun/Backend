package com.shoppinglive.commercecore.order.repository;

import com.shoppinglive.commercecore.order.entity.Order;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.*;

public interface OrderRepository extends JpaRepository<Order, Long> {
    Optional<Order> findByMemberIdAndRequestKey(String memberId, String requestKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Order> findLockedById(long id);

    @Query(value = "select clock_timestamp()", nativeQuery = true)
    Instant databaseTime();
}
