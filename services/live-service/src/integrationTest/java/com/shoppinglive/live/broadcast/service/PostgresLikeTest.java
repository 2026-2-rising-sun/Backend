package com.shoppinglive.live.broadcast.service;

import static org.assertj.core.api.Assertions.*;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.security.test.JwtTestTokens;
import com.shoppinglive.live.broadcast.dto.BroadcastInput;
import com.shoppinglive.live.security.LiveSecuritySupport;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles({"test", "postgres"})
@Tag("postgres")
@EnabledIfEnvironmentVariable(named = "LIVE_PG_TEST", matches = "1")
class PostgresLikeTest extends LiveSecuritySupport {
    @Autowired LikeService likes;
    @Autowired BroadcastService broadcasts;
    @Autowired JdbcTemplate jdbc;

    private long live() {
        final String name = UUID.randomUUID().toString();
        final long id =
                broadcasts
                        .register(
                                JwtTestTokens.SELLER,
                                name,
                                new BroadcastInput(
                                        name,
                                        Instant.now(),
                                        "arn:aws:ivs:channel/" + name,
                                        "https://example.com/" + name))
                        .getId();
        // 운영 전이와 맞추기 위해 started_at 도 함께 세팅한다. end() 가 Kafka payload 를 만들면서
        // non-null startedAt 을 요구하기 때문.
        jdbc.update(
                "UPDATE broadcast SET status = 'LIVE', started_at = CURRENT_TIMESTAMP WHERE id = ?",
                id);
        return id;
    }

    private void concurrent(List<Callable<Void>> work) throws Exception {
        try (var pool = Executors.newFixedThreadPool(12)) {
            for (var result : pool.invokeAll(work)) result.get();
        }
    }

    @DisplayName("같은 회원의 동일·다른 키 동시 요청은 좋아요 한 번만 집계한다")
    @Test
    void concurrentSameKeyAndDistinctKeysCountOneMemberOnce() throws Exception {
        final long id = live();
        final String member = UUID.randomUUID().toString(), key = UUID.randomUUID().toString();
        final List<Callable<Void>> work = new ArrayList<>();
        for (int i = 0; i < 100; i++)
            work.add(
                    () -> {
                        likes.set(id, member, key, true);
                        return null;
                    });
        concurrent(work);
        assertThat(likes.total(id).total()).isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM broadcast_like_request WHERE broadcast_id = ?",
                                Long.class,
                                id))
                .isEqualTo(1);
        work.clear();
        for (int i = 0; i < 100; i++)
            work.add(
                    () -> {
                        likes.set(id, member, UUID.randomUUID().toString(), true);
                        return null;
                    });
        concurrent(work);
        assertThat(likes.total(id).total()).isEqualTo(1);
        assertThat(likes.total(id).version()).isEqualTo(1);
        assertThat(likes.mine(id, member).stateVersion()).isEqualTo(1);
    }

    @DisplayName("여러 회원의 좋아요·취소가 동시에 실행되어도 정확한 합계를 유지한다")
    @Test
    void concurrentDistinctMembersAndCancelsKeepExactAggregate() throws Exception {
        final long id = live();
        final List<String> members = new ArrayList<>();
        final List<Callable<Void>> work = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            final String member = UUID.randomUUID().toString();
            members.add(member);
            work.add(
                    () -> {
                        likes.set(id, member, UUID.randomUUID().toString(), true);
                        return null;
                    });
        }
        concurrent(work);
        assertThat(likes.total(id).total()).isEqualTo(100);
        work.clear();
        for (String member : members)
            work.add(
                    () -> {
                        likes.set(id, member, UUID.randomUUID().toString(), false);
                        return null;
                    });
        concurrent(work);
        assertThat(likes.total(id).total()).isZero();
        assertThat(likes.total(id).version()).isEqualTo(200);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM broadcast_member_like WHERE broadcast_id = ? AND liked",
                                Long.class,
                                id))
                .isZero();
    }

    @DisplayName("과거 요청 재전송은 취소한 좋아요를 되살리지 않고 키 범위는 독립적이다")
    @Test
    void oldReplayNeverRestoresCancelledLikeAndKeyScopeIsIndependent() {
        final long id = live(), other = live();
        final String member = UUID.randomUUID().toString(),
                another = UUID.randomUUID().toString(),
                key = UUID.randomUUID().toString();
        final var original = likes.set(id, member, key, true);
        likes.set(id, member, UUID.randomUUID().toString(), false);
        assertThat(likes.set(id, member, key, true)).isEqualTo(original);
        assertThat(likes.mine(id, member).liked()).isFalse();
        assertThatThrownBy(() -> likes.set(id, member, key, false))
                .isInstanceOf(BusinessException.class);
        likes.set(id, another, key, true);
        likes.set(other, member, key, true);
        assertThat(likes.total(id).total()).isEqualTo(1);
        assertThat(likes.total(other).total()).isEqualTo(1);
    }

    @DisplayName("요청 이력 저장에 실패하면 회원 상태와 합계도 롤백한다")
    @Test
    void failedLedgerWriteRollsBackTheStateAndAggregate() {
        final long id = live();
        final String member = UUID.randomUUID().toString();
        // 회원 상태와 합계가 모두 바뀐 뒤 마지막 저장 단계에서 실패하도록 한다.
        jdbc.execute(
                "ALTER TABLE broadcast_like_request ADD CONSTRAINT test_reject_like_ledger CHECK (broadcast_id <> "
                        + id
                        + ") NOT VALID");
        try {
            assertThatThrownBy(() -> likes.set(id, member, UUID.randomUUID().toString(), true))
                    .isInstanceOf(BusinessException.class);
            assertThat(likes.total(id).total()).isZero();
            assertThat(likes.total(id).version()).isZero();
            assertThat(likes.mine(id, member).liked()).isFalse();
            assertThat(likes.mine(id, member).stateVersion()).isZero();
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM broadcast_like_request WHERE broadcast_id = ?",
                                    Long.class,
                                    id))
                    .isZero();
        } finally {
            jdbc.execute(
                    "ALTER TABLE broadcast_like_request DROP CONSTRAINT test_reject_like_ledger");
        }
    }

    @DisplayName("종료된 방송은 기록된 좋아요 결과만 반환한다")
    @Test
    void endedBroadcastAllowsOnlyRecordedResults() throws Exception {
        final long id = live();
        final String member = UUID.randomUUID().toString(), key = UUID.randomUUID().toString();
        final var original = likes.set(id, member, key, true);
        final List<Callable<Void>> work =
                List.of(
                        () -> {
                            broadcasts.end(id);
                            return null;
                        },
                        () -> {
                            try {
                                likes.set(id, member, UUID.randomUUID().toString(), false);
                            } catch (BusinessException expected) {
                            }
                            return null;
                        });
        concurrent(work);
        final var finalState = likes.mine(id, member);
        assertThat(likes.set(id, member, key, true)).isEqualTo(original);
        assertThatThrownBy(
                        () ->
                                likes.set(
                                        id,
                                        member,
                                        UUID.randomUUID().toString(),
                                        !finalState.liked()))
                .isInstanceOf(BusinessException.class);
        assertThat(likes.mine(id, member)).isEqualTo(finalState);
        assertThat(likes.total(id).total()).isEqualTo(finalState.liked() ? 1 : 0);
    }
}
