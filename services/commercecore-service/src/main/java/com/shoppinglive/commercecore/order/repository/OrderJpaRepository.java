package com.shoppinglive.commercecore.order.repository;

import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 주문 JPA 리포지토리.
 *
 * <p>주문 상태를 조건부로 갱신한다. 영속성 컨텍스트를 비우는 메서드는 같은 거래의 재고 변경도 먼저 flush한다.
 */
public interface OrderJpaRepository extends JpaRepository<Order, Long> {

    Optional<Order> findByOrderNumber(String orderNumber);

    List<Order> findByPaymentGroupIdOrderByIdAsc(Long groupId);

    /**
     * 멱등키로 기존 주문을 조회한다 (주문 2).
     *
     * <p>클라이언트가 {@code X-Idempotency-Key} 헤더로 같은 값을 재전송했을 때, 새 주문을 만드는 대신 이미 만들어진 주문을 돌려주기 위해 사용한다.
     * 완료 기준 "동일 주문 반복 요청은 주문 한 건·재고 차감 한 번만 발생한다" 의 조회 경로다.
     *
     * <p>키가 {@code null} 인 요청도 허용하므로 (컬럼 nullable) 호출 전에 null 여부를 먼저 가려야 한다. Postgres UNIQUE 는 NULL
     * 중복을 허용해 제약으로는 걸러지지 않는다.
     */
    Optional<Order> findByMemberIdAndIdempotencyKey(String memberId, String idempotencyKey);

    Optional<Order> findByOrderNumberAndMemberId(String orderNumber, String memberId);

    Page<Order> findByMemberId(String memberId, Pageable pageable);

    List<Order> findByPaymentGroupIsNullAndStatusAndExpiresAtBefore(
            OrderStatus status, Instant boundary, Limit limit);

    /** 주문을 결제 전 취소한다 (주문 4). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            update Order
            set status = CANCELLED, cancelledAt = instant, version = version + 1, updatedAt = instant
            where id = :orderId AND status = PENDING_PAYMENT
            """)
    int cancelOrder(@Param("orderId") Long orderId);

    /**
     * 만료된 주문을 EXPIRED 로 전이한다 (주문 5). 조건부 UPDATE 로 중복 처리 방지.
     *
     * <p>{@code cancelled_at} 을 함께 세팅해 확정 시점을 감사에 남긴다 (P1 명세의 cancelled_at 은 CANCELLED 전용이지만
     * EXPIRED 도 같은 컬럼 재활용).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            update Order
            set status = EXPIRED, cancelledAt = instant, version = version + 1, updatedAt = instant
            where id = :orderId AND status = PENDING_PAYMENT AND expiresAt < instant
            """)
    int expireOrder(@Param("orderId") Long orderId);

    /** 주문 상태를 {@code expectedStatus} 에서 {@code nextStatus} 로 전이한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            update Order
            set status = :nextStatus, version = version + 1, updatedAt = instant
            where id = :orderId AND status = :expectedStatus
            """)
    int transitionStatus(
            @Param("orderId") Long orderId,
            @Param("expectedStatus") OrderStatus expectedStatus,
            @Param("nextStatus") OrderStatus nextStatus);

    @Modifying(flushAutomatically = true)
    @Query(
            "update Order o set o.status=EXPIRED,o.cancelledAt=instant,o.updatedAt=instant,o.version=o.version+1 where o.id=:id and o.status=:current")
    int expireGroupItem(Long id, OrderStatus current);
}
