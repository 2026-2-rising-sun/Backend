package com.shoppinglive.commercecore.sales.repository;

import com.shoppinglive.commercecore.sales.entity.Sales;
import com.shoppinglive.commercecore.sales.entity.SalesStatus;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** SKU 전환 이전 판매 행의 조회와 조건부 상태 변경을 검증하는 테스트 저장소. */
public interface SalesJpaRepository extends JpaRepository<Sales, Long> {

    Optional<Sales> findByProductId(Long productId);

    /**
     * 판매 상태를 {@code expectedStatus} 에서 {@code nextStatus} 로 전이한다.
     *
     * <p>{@code WHERE status = :expectedStatus} 조건으로 compare-and-swap 을 표현한다. 다른 트랜잭션이 먼저 전이했으면 이
     * UPDATE 는 대상 0 행을 반환한다. {@code version} 은 함께 증가시켜 JPA 낙관적 락 관용구와 호환.
     *
     * <p>{@code clearAutomatically = true}: 조건부 UPDATE 이후 영속성 컨텍스트에 남아 있을 수 있는 stale {@link Sales}
     * 를 evict.
     *
     * @param salesId 판매정보 식별자
     * @param expectedStatus 현재 상태
     * @param nextStatus 다음 상태
     * @return 갱신된 row 수. 0 이면 전이 실패 (다른 트랜잭션이 먼저 바꿈 또는 row 없음), 1 이면 성공
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            update Sales
            set status = :nextStatus, version = version + 1, updatedAt = instant
            where id = :salesId AND status = :expectedStatus
            """)
    int transitionStatus(
            @Param("salesId") Long salesId,
            @Param("expectedStatus") SalesStatus expectedStatus,
            @Param("nextStatus") SalesStatus nextStatus);

    /** 복원/보충된 재고가 있는 품절 판매만 재개한다. 판매자 비공개 상태는 보존한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            update Sales
            set status = ON_SALE, version = version + 1, updatedAt = instant
            where id = :salesId AND status = SOLD_OUT
              and exists (SELECT 1 from SalesStock
            where salesInfoId = :salesId AND available > 0)
            """)
    int reopenIfStockAvailable(@Param("salesId") Long salesId);
}
