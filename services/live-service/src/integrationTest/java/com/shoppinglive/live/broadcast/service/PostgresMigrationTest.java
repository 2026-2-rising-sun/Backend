package com.shoppinglive.live.broadcast.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shoppinglive.live.broadcast.dto.ChatMessageResponse;
import com.shoppinglive.live.broadcast.entity.BroadcastChat;
import com.shoppinglive.live.broadcast.repository.BroadcastChatRepository;
import com.shoppinglive.live.security.LiveSecuritySupport;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 실제 PostgreSQL 에 Flyway migration 을 적용하고 DB 불변조건을 SQL 로 직접 검증한다. H2 통과는 이 검증의 증거가 되지 못한다. 실행 방법은
 * application-postgres.yml 주석 참고.
 */
@SpringBootTest
@ActiveProfiles({"test", "postgres"})
@Tag("postgres")
@Tag("migration")
@EnabledIfEnvironmentVariable(named = "LIVE_PG_TEST", matches = "1")
@DisplayName("실제 PostgreSQL에서 Flyway 마이그레이션과 DB 불변조건 검증")
class PostgresMigrationTest extends LiveSecuritySupport {

    @Autowired DataSource dataSource;

    @Autowired ChatQueryService chatQueries;

    @Autowired BroadcastChatRepository chats;

    JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("TRUNCATE TABLE broadcast CASCADE");
    }

    @DisplayName("Flyway 마이그레이션이 적용되어 broadcast 테이블이 생성된다")
    @Test
    void migrationIsApplied() {
        final Integer applied =
                jdbc.queryForObject(
                        "SELECT count(*) FROM flyway_schema_history WHERE success", Integer.class);
        assertThat(applied).isGreaterThanOrEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM information_schema.tables WHERE table_name = 'broadcast'",
                                Integer.class))
                .isEqualTo(1);
    }

    @DisplayName("같은 request_key를 중복 INSERT하면 유니크 제약에 걸린다")
    @Test
    void duplicateIdempotencyKeyViolatesUniqueConstraint() {
        insertBroadcast("dup-key", "arn:aws:ivs:channel/a", "PREPARING");
        assertThatThrownBy(() -> insertBroadcast("dup-key", "arn:aws:ivs:channel/b", "PREPARING"))
                .hasMessageContaining("broadcast_request_key_key");
    }

    @DisplayName("같은 방송에 같은 상품을 중복 연결하면 유일성 제약을 위반한다")
    @Test
    void duplicateProductOnSameBroadcastViolatesUniqueConstraint() {
        insertBroadcast("bp-key", "arn:aws:ivs:channel/bp", "PREPARING");
        final Long broadcastId =
                jdbc.queryForObject(
                        "SELECT id FROM broadcast WHERE request_key = 'bp-key'", Long.class);
        insertLink(broadcastId, 7L, 0);
        assertThatThrownBy(() -> insertLink(broadcastId, 7L, 1))
                .hasMessageContaining("uk_broadcast_product");
    }

    @DisplayName("같은 채널에서 두 방송을 동시에 LIVE 상태로 만들 수 없다")
    @Test
    void twoBroadcastsCannotBeLiveOnTheSameChannel() {
        final String channel = "arn:aws:ivs:ap-northeast-2:1:channel/shared";
        insertBroadcast("live-a", channel, "LIVE");
        // 같은 채널의 PREPARING/ENDED 는 얼마든지 공존한다.
        insertBroadcast("prep-b", channel, "PREPARING");
        insertBroadcast("ended-c", channel, "ENDED");

        assertThatThrownBy(() -> insertBroadcast("live-b", channel, "LIVE"))
                .hasMessageContaining("uk_broadcast_live_channel");
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "UPDATE broadcast SET status = 'LIVE' WHERE request_key = 'prep-b'"))
                .hasMessageContaining("uk_broadcast_live_channel");
    }

    @DisplayName("V4가 채팅 테이블과 최근 조회 인덱스를 만든다")
    @Test
    void chatMigrationCreatesTableAndRecentIndex() {
        assertThat(
                        jdbc.queryForObject(
                                "SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_broadcast_chat_recent'",
                                String.class))
                .contains("broadcast_id, created_at DESC, id DESC");
    }

    @DisplayName("없는 방송의 채팅은 FK 제약에 걸린다")
    @Test
    void chatRequiresExistingBroadcast() {
        assertThatThrownBy(() -> insertChat(Long.MAX_VALUE, "orphan", Instant.now()))
                .hasMessageContaining("fk_broadcast_chat_broadcast");
    }

    @DisplayName("실제 PostgreSQL에서 최신 50건을 오래된 순서로, 같은 시각은 id 순서로 조회한다")
    @Test
    void recentChatsAreLatestFiftyInStableOrder() {
        insertBroadcast("chat-key", "arn:aws:ivs:channel/chat", "LIVE");
        final Long broadcastId =
                jdbc.queryForObject(
                        "SELECT id FROM broadcast WHERE request_key = 'chat-key'", Long.class);
        final Instant base = Instant.parse("2026-10-03T11:00:00Z");
        insertChat(broadcastId, "dropped", base);
        for (int i = 1; i <= 48; i++) {
            insertChat(broadcastId, "m" + i, base.plusSeconds(i));
        }
        insertChat(broadcastId, "tie-a", base.plusSeconds(100));
        insertChat(broadcastId, "tie-b", base.plusSeconds(100));

        final List<String> contents =
                chatQueries.recent(broadcastId).stream().map(ChatMessageResponse::content).toList();

        assertThat(contents)
                .hasSize(50)
                .startsWith("m1")
                .endsWith("tie-a", "tie-b")
                .doesNotContain("dropped");
    }

    @DisplayName("저장한 채팅의 이모지 200자와 마이크로초 작성 시각이 재조회에서도 같다")
    @Test
    void savedChatRoundTripsEmojiAndMicrosecondTimestamp() {
        insertBroadcast("chat-save", "arn:aws:ivs:channel/chat-save", "LIVE");
        final Long broadcastId =
                jdbc.queryForObject(
                        "SELECT id FROM broadcast WHERE request_key = 'chat-save'", Long.class);
        final Instant createdAt =
                Instant.parse("2026-10-03T11:00:00.123456789Z").truncatedTo(ChronoUnit.MICROS);
        final String content = "😀".repeat(200);

        chats.saveAndFlush(
                new BroadcastChat(broadcastId, UUID.randomUUID(), "회원", content, createdAt));

        final ChatMessageResponse saved = chatQueries.recent(broadcastId).getFirst();
        assertThat(saved.content()).isEqualTo(content);
        assertThat(saved.createdAt()).isEqualTo(createdAt);
    }

    @DisplayName("좋아요 보관본은 방송당 한 행이고 없는 방송과 음수 합계를 거부한다")
    @Test
    void likeSnapshotIsOnePerBroadcastAndNonNegative() {
        insertBroadcast("like-snapshot", "arn:aws:ivs:channel/like-snapshot", "LIVE");
        final Long broadcastId =
                jdbc.queryForObject(
                        "SELECT id FROM broadcast WHERE request_key = 'like-snapshot'", Long.class);
        final String insert =
                "INSERT INTO broadcast_like_snapshot (broadcast_id, total, updated_at) VALUES (?, ?, now())";

        jdbc.update(insert, broadcastId, 0L);

        assertThatThrownBy(() -> jdbc.update(insert, broadcastId, 1L))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insert, Long.MAX_VALUE, 1L))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "UPDATE broadcast_like_snapshot SET total = -1 WHERE broadcast_id = ?",
                                        broadcastId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @DisplayName("V10 분석 테이블은 시청 분 중복을 막고 상호작용 유형과 대상·식별자 조합을 강제한다")
    @Test
    void engagementTablesEnforceTypeTargetAndIdentity() {
        insertBroadcast("engagement", "arn:aws:ivs:channel/engagement", "LIVE");
        final Long broadcastId =
                jdbc.queryForObject(
                        "SELECT id FROM broadcast WHERE request_key = 'engagement'", Long.class);
        final UUID viewer = UUID.randomUUID();
        final String minute =
                "INSERT INTO viewer_watch_minute (broadcast_id, viewer_id, minute_offset, recorded_at)"
                        + " VALUES (?, ?, ?, now())";
        jdbc.update(minute, broadcastId, viewer, 0);
        assertThatThrownBy(() -> jdbc.update(minute, broadcastId, viewer, 0))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(minute, broadcastId, viewer, -1))
                .isInstanceOf(DataIntegrityViolationException.class);

        final String interaction =
                "INSERT INTO broadcast_interaction (broadcast_id, viewer_id, member_id, type, product_id,"
                        + " promotion_id, occurred_at) VALUES (?, ?, ?, ?, ?, ?, now())";
        jdbc.update(interaction, broadcastId, viewer, null, "PRODUCT_IMPRESSION", 1L, null);
        // 상품 유형은 상품만, 프로모션 유형은 프로모션만 가리키고 브라우저·회원 중 하나는 있어야 한다.
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        interaction,
                                        broadcastId,
                                        viewer,
                                        null,
                                        "PRODUCT_DETAIL_CLICK",
                                        null,
                                        null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        interaction,
                                        broadcastId,
                                        viewer,
                                        null,
                                        "PROMOTION_CLICK",
                                        1L,
                                        null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        interaction,
                                        broadcastId,
                                        null,
                                        null,
                                        "PRODUCT_IMPRESSION",
                                        1L,
                                        null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        interaction,
                                        broadcastId,
                                        viewer,
                                        null,
                                        "PAGE_VIEW",
                                        1L,
                                        null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "INSERT INTO broadcast_attributed_order (order_number, broadcast_id,"
                                                + " member_id, product_id, amount, clicked_at, paid_at)"
                                                + " VALUES ('O-1', ?, 'm', 1, -1, now(), now())",
                                        broadcastId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @DisplayName("V11 은 방송 행동 유형을 대상 없이만 받고 수량과 방송 시간 내 거래의 중복·음수를 막는다")
    @Test
    void sellerAnalyticsSchemaEnforcesNewTypesAndOrders() {
        insertBroadcast("seller-analytics", "arn:aws:ivs:channel/seller-analytics", "LIVE");
        final Long broadcastId =
                jdbc.queryForObject(
                        "SELECT id FROM broadcast WHERE request_key = 'seller-analytics'",
                        Long.class);
        final String interaction =
                "INSERT INTO broadcast_interaction (broadcast_id, viewer_id, type, product_id, occurred_at)"
                        + " VALUES (?, ?, ?, ?, now())";
        for (String type :
                new String[] {"BROADCAST_ENTER", "SHARE", "ALERT_SUBSCRIBE", "ALERT_UNSUBSCRIBE"}) {
            jdbc.update(interaction, broadcastId, UUID.randomUUID(), type, null);
            assertThatThrownBy(
                            () ->
                                    jdbc.update(
                                            interaction, broadcastId, UUID.randomUUID(), type, 1L))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }

        jdbc.update(
                "INSERT INTO broadcast_attributed_order (order_number, broadcast_id, member_id,"
                        + " product_id, amount, clicked_at, paid_at)"
                        + " VALUES ('V11-A', ?, 'm', 1, 1, now(), now())",
                broadcastId);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT quantity FROM broadcast_attributed_order WHERE order_number = 'V11-A'",
                                Integer.class))
                .isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("UPDATE broadcast_attributed_order SET quantity = 0"))
                .isInstanceOf(DataIntegrityViolationException.class);

        final String window =
                "INSERT INTO broadcast_window_order (broadcast_id, order_number, payment_group_number,"
                        + " member_id, product_id, amount, quantity, paid_at)"
                        + " VALUES (?, ?, 'g', 'm', 1, ?, ?, now())";
        jdbc.update(window, broadcastId, "V11-W", 0, 1);
        assertThatThrownBy(() -> jdbc.update(window, broadcastId, "V11-W", 0, 1))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(window, broadcastId, "V11-N", -1, 1))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(window, broadcastId, "V11-Q", 1, 0))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @DisplayName("V12 는 소유자 없는 기존 방송을 그대로 두고 소유자별 시작 순서 인덱스를 만든다")
    @Test
    void ownerColumnIsNullableAndIndexed() {
        insertBroadcast("ownerless", "arn:aws:ivs:channel/ownerless", "PREPARING");
        assertThat(
                        jdbc.queryForMap(
                                "SELECT seller_id FROM broadcast WHERE request_key = 'ownerless'"))
                .containsEntry("seller_id", null);
        assertThat(
                        jdbc.queryForMap(
                                "SELECT data_type, character_maximum_length, is_nullable, column_default"
                                        + " FROM information_schema.columns"
                                        + " WHERE table_name = 'broadcast' AND column_name = 'seller_id'"))
                .containsEntry("data_type", "character varying")
                .containsEntry("character_maximum_length", 36)
                .containsEntry("is_nullable", "YES")
                .containsEntry("column_default", null);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_broadcast_seller_started'",
                                String.class))
                .contains("(seller_id, started_at DESC, id DESC)");
    }

    void insertChat(final Long broadcastId, final String content, final Instant createdAt) {
        jdbc.update(
                """
            INSERT INTO broadcast_chat (broadcast_id, member_id, display_name, content, created_at)
            VALUES (?, ?, '회원', ?, ?)
            """,
                broadcastId,
                UUID.randomUUID(),
                content,
                Timestamp.from(createdAt));
    }

    void insertLink(final Long broadcastId, final long productId, final int position) {
        jdbc.update(
                """
            INSERT INTO broadcast_product (created_at, updated_at, broadcast_id, product_id,
                sales_id, position)
            VALUES (now(), now(), ?, ?, ?, ?)
            """,
                broadcastId,
                productId,
                productId + 100,
                position);
    }

    void insertBroadcast(final String requestKey, final String channelArn, final String status) {
        jdbc.update(
                """
            INSERT INTO broadcast (created_at, updated_at, request_key, fingerprint, title,
                scheduled_at, channel_arn, playback_url, status, version)
            VALUES (now(), now(), ?, 'fp', 'title', now(), ?, 'https://example/p.m3u8', ?, 0)
            """,
                requestKey,
                channelArn,
                status);
    }
}
