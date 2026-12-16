package com.shoppinglive.commercecore.refund.repository;

import com.shoppinglive.commercecore.refund.entity.RefundRequest;
import com.shoppinglive.commercecore.refund.entity.RefundStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface RefundRequestRepository extends JpaRepository<RefundRequest, Long> {
    // 다른 품목을 대상으로 동시에 같은 키를 보내도 한 요청만 접수한다.
    @Modifying
    @Query(
            value =
                    """
                    INSERT INTO refund_request(member_id, idempotency_key, request_fingerprint, status, created_at, updated_at)
                    VALUES (:member, :key, :fingerprint, 'PENDING', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                    ON CONFLICT (member_id, idempotency_key) DO NOTHING
                    """,
            nativeQuery = true)
    int insertIfAbsent(
            @Param("member") String member,
            @Param("key") String key,
            @Param("fingerprint") String fingerprint);

    RefundRequest findByMemberIdAndIdempotencyKey(UUID memberId, String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<RefundRequest> findLockedById(long id);

    Optional<RefundRequest> findFirstByStatusAndCreatedAtBeforeOrderById(
            RefundStatus status, Instant createdBefore);

    long countByStatusAndCreatedAtBefore(RefundStatus status, Instant createdBefore);

    /** 잠금을 기다린 뒤에도 현재 시각으로 환불 기간을 판단하도록 트랜잭션 시작 시각을 쓰지 않는다. */
    @Query(value = "select clock_timestamp()", nativeQuery = true)
    Instant databaseTime();
}
