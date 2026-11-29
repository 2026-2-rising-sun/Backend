package com.shoppinglive.live.broadcast.repository;

import com.shoppinglive.live.broadcast.entity.Broadcast;
import com.shoppinglive.live.broadcast.entity.BroadcastStatus;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BroadcastRepository extends JpaRepository<Broadcast, Long> {
    @org.springframework.data.jpa.repository.Lock(
            jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Broadcast b WHERE b.id = :id")
    Optional<Broadcast> findForLikeUpdate(long id);

    Optional<Broadcast> findByRequestKey(String requestKey);

    long countByStatus(BroadcastStatus status);

    // 판매자 관리 목록: 본인 방송과 소유자 없는 기존 방송. 아래 findAll* 은 공개 목록이 쓰며 소유자를 보지 않는다.
    @Query(
            "SELECT b FROM Broadcast b WHERE (b.sellerId = :sellerId OR b.sellerId IS NULL)"
                    + " ORDER BY b.createdAt DESC, b.id DESC")
    Page<Broadcast> findManageable(String sellerId, Pageable pageable);

    @Query(
            "SELECT b FROM Broadcast b WHERE b.status = 'PREPARING'"
                    + " AND (b.sellerId = :sellerId OR b.sellerId IS NULL)"
                    + " ORDER BY b.scheduledAt ASC, b.id ASC")
    Page<Broadcast> findManageablePreparing(String sellerId, Pageable pageable);

    @Query(
            "SELECT b FROM Broadcast b WHERE b.status = 'LIVE'"
                    + " AND (b.sellerId = :sellerId OR b.sellerId IS NULL)"
                    + " ORDER BY b.startedAt DESC, b.id DESC")
    Page<Broadcast> findManageableLive(String sellerId, Pageable pageable);

    @Query(
            "SELECT b FROM Broadcast b WHERE b.status = 'ENDED'"
                    + " AND (b.sellerId = :sellerId OR b.sellerId IS NULL)"
                    + " ORDER BY b.endedAt DESC, b.id DESC")
    Page<Broadcast> findManageableEnded(String sellerId, Pageable pageable);

    @Query(
            "SELECT b FROM Broadcast b WHERE b.status = 'PREPARING' ORDER BY b.scheduledAt ASC, b.id ASC")
    Page<Broadcast> findAllPreparing(Pageable pageable);

    @Query("SELECT b FROM Broadcast b WHERE b.status = 'LIVE' ORDER BY b.startedAt DESC, b.id DESC")
    Page<Broadcast> findAllLive(Pageable pageable);

    @Query("SELECT b FROM Broadcast b WHERE b.status = 'ENDED' ORDER BY b.endedAt DESC, b.id DESC")
    Page<Broadcast> findAllEnded(Pageable pageable);
}
