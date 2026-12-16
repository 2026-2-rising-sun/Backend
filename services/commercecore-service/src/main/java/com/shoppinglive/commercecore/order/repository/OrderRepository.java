package com.shoppinglive.commercecore.order.repository;

import com.shoppinglive.commercecore.order.dto.ApprovalInProgress;
import com.shoppinglive.commercecore.order.entity.Order;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface OrderRepository extends JpaRepository<Order, Long> {
    Optional<Order> findByMemberIdAndRequestKey(UUID memberId, String requestKey);

    Optional<Order> findByMemberIdAndOrderNumber(UUID memberId, String orderNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Order> findLockedById(long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Order> findLockedByMemberIdAndOrderNumber(UUID memberId, String orderNumber);

    @Query(
            """
            select o.id from Order o
            where o.id > :lastOrderId
              and ((o.status = PENDING and o.expiresAt <= :now)
                or (o.status = PROCESSING and o.processingExpiresAt <= :now))
            order by o.id
            """)
    List<Long> findDueIds(Instant now, long lastOrderId, Limit limit);

    @Query(
            """
            select new com.shoppinglive.commercecore.order.dto.ApprovalInProgress(
                o.id, o.orderNumber, o.processingExpiresAt)
            from Order o
            where o.id > :lastOrderId
              and o.status = PROCESSING and o.processingExpiresAt > :now
            order by o.id
            """)
    List<ApprovalInProgress> findApprovalsInProgress(Instant now, long lastOrderId, Limit limit);

    /** 주문 행이 없을 때도 같은 회원·요청 키의 처리를 트랜잭션이 끝날 때까지 직렬화한다. */
    @Query(
            value =
                    """
            select cast(pg_advisory_xact_lock(hashtext(:memberId), hashtext(:requestKey)) as text)
            """,
            nativeQuery = true)
    String lockRequestKey(String memberId, String requestKey);

    /** 잠금을 기다린 뒤에도 현재 시각으로 기한을 판단하도록 트랜잭션 시작 시각을 쓰지 않는다. */
    @Query(value = "select clock_timestamp()", nativeQuery = true)
    Instant databaseTime();
}
