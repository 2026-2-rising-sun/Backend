package com.shoppinglive.commercecore.sales.repository;

import com.shoppinglive.commercecore.sales.entity.SalesStock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** SKU 전환 이전 판매 재고 행의 증감·예약·복구·소진 쿼리를 검증하는 테스트 저장소. */
public interface SalesStockJpaRepository extends JpaRepository<SalesStock, Long> {

    /** 예약 수량을 유지하고 가용 재고만 증감한다. 결과가 음수면 갱신 행 수가 0이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            update SalesStock
            set available = available + :delta, updatedAt = instant
            where salesInfoId = :salesInfoId AND available + :delta >= 0
            """)
    int adjustAvailable(@Param("salesInfoId") Long salesInfoId, @Param("delta") int delta);

    /** 가용 재고가 충분한 행에서만 주문 수량을 예약 재고로 옮긴다. 갱신 행 수가 0이면 예약에 실패한 것이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            update SalesStock
            set available = available - :qty, reserved = reserved + :qty, updatedAt = instant
            where salesInfoId = :salesInfoId AND available >= :qty
            """)
    int reserve(@Param("salesInfoId") Long salesInfoId, @Param("qty") int qty);

    /** 예약 수량이 충분하면 요청 수량을 가용 재고로 되돌린다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            update SalesStock
            set reserved = reserved - :qty, available = available + :qty, updatedAt = instant
            where salesInfoId = :salesInfoId AND reserved >= :qty
            """)
    int restoreReserved(@Param("salesInfoId") Long salesInfoId, @Param("qty") int qty);

    /** 결제 확정 수량만큼 예약 재고를 차감한다. 예약 수량이 부족하거나 행이 없으면 갱신 행 수가 0이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            update SalesStock
            set reserved = reserved - :qty, updatedAt = instant
            where salesInfoId = :salesInfoId AND reserved >= :qty
            """)
    int consumeReserved(@Param("salesInfoId") Long salesInfoId, @Param("qty") int qty);
}
