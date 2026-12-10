package com.shoppinglive.catalog.banner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * V10 기본 배너와 게시 기간 경계를 H2 로 확인한다. 같은 테스트를 PostgreSQL 로도 돌리는 판은 {@link
 * CurrentBannerQueryPostgresTest} 다.
 */
class CurrentBannerQueryTest {
    /** 첫 주(2026-12-07 월요일 0시 서울 ~ 2026-12-14 0시) 안의 시각 */
    private static final Instant FIRST_WEEK = Instant.parse("2026-12-10T03:00:00Z");

    private static final Instant SECOND_WEEK_START = Instant.parse("2026-12-13T15:00:00Z");
    private static final Instant SEED_END = Instant.parse("2027-12-05T15:00:00Z");

    private DataSource source;

    /** Flyway 를 적용한 빈 Catalog DB. */
    DataSource catalogDatabase() {
        var source =
                new DriverManagerDataSource(
                        "jdbc:h2:mem:banner_"
                                + UUID.randomUUID()
                                + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
                        "sa",
                        "");
        Flyway.configure().dataSource(source).load().migrate();
        return source;
    }

    @BeforeEach
    void prepare() {
        source = catalogDatabase();
    }

    private List<BannerResponse> currentAt(Instant now) {
        return new CurrentBannerQuery(
                        new NamedParameterJdbcTemplate(source), Clock.fixed(now, ZoneOffset.UTC))
                .findCurrent();
    }

    @Test
    @DisplayName("기본 배너는 지금 홈 화면처럼 메인 배너 3장과 상단 수분결, 하단 코지홈을 자리와 순서대로 준다")
    void seedReproducesCurrentHome() {
        List<BannerResponse> banners = currentAt(FIRST_WEEK);

        assertThat(banners)
                .extracting(
                        BannerResponse::slot,
                        BannerResponse::bannerId,
                        BannerResponse::displayOrder)
                .containsExactly(
                        tuple("HOME_BRAND_BOTTOM", "cozyhome", 1),
                        tuple("HOME_BRAND_TOP", "sugyeol", 1),
                        tuple("HOME_HERO", "promo-today", 1),
                        tuple("HOME_HERO", "promo-sale", 2),
                        tuple("HOME_HERO", "promo-ranking", 3));
        assertThat(banners.get(2))
                .isEqualTo(
                        new BannerResponse(
                                "promo-today",
                                "HOME_HERO",
                                1,
                                "오특",
                                List.of("오늘만 만나는", "라이브 특가"),
                                "오늘 진행하는 라이브를 한곳에 모았어요.",
                                List.of(),
                                List.of(),
                                null,
                                "/today",
                                "오늘의 라이브 보기",
                                "berry"));
        assertThat(banners.get(1))
                .isEqualTo(
                        new BannerResponse(
                                "sugyeol",
                                "HOME_BRAND_TOP",
                                1,
                                "단계별 피부 보습,",
                                List.of("수분결"),
                                null,
                                List.of("수분케어", "보습케어", "시카케어"),
                                List.of("🧴", "🌿", "🧼"),
                                null,
                                "/?q=%EC%88%98%EB%B6%84%EA%B2%B0",
                                null,
                                "sand"));
    }

    @Test
    @DisplayName("브랜드 광고는 다음 주 월요일 0시(서울)부터 상단과 하단 자리를 맞바꾼다")
    void brandAdsSwapSlotsWeekly() {
        assertThat(currentAt(SECOND_WEEK_START.minusMillis(1)))
                .filteredOn(banner -> banner.slot().startsWith("HOME_BRAND"))
                .extracting(BannerResponse::slot, BannerResponse::bannerId)
                .containsExactly(
                        tuple("HOME_BRAND_BOTTOM", "cozyhome"), tuple("HOME_BRAND_TOP", "sugyeol"));
        assertThat(currentAt(SECOND_WEEK_START))
                .filteredOn(banner -> banner.slot().startsWith("HOME_BRAND"))
                .extracting(BannerResponse::slot, BannerResponse::bannerId)
                .containsExactly(
                        tuple("HOME_BRAND_BOTTOM", "sugyeol"), tuple("HOME_BRAND_TOP", "cozyhome"));
    }

    @Test
    @DisplayName("게시 기간은 시작 시각을 포함하고 종료 시각을 포함하지 않는다")
    void periodIsHalfOpen() {
        Instant startsAt = Instant.parse("2026-12-20T00:00:00Z");
        Instant endsAt = Instant.parse("2026-12-21T00:00:00Z");
        new JdbcTemplate(source)
                .update(
                        "INSERT INTO banner_schedule (banner_id, slot, display_order, starts_at, ends_at)"
                                + " VALUES ('promo-sale', 'HOME_HERO', 9, ?, ?)",
                        Timestamp.from(startsAt),
                        Timestamp.from(endsAt));

        assertThat(heroOrders(currentAt(startsAt.minusMillis(1)))).containsExactly(1, 2, 3);
        assertThat(heroOrders(currentAt(startsAt))).containsExactly(1, 2, 3, 9);
        assertThat(heroOrders(currentAt(endsAt.minusMillis(1)))).containsExactly(1, 2, 3, 9);
        assertThat(heroOrders(currentAt(endsAt))).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("기본 배너 기간(52주)이 끝나면 아무 배너도 주지 않는다")
    void returnsNothingAfterSeedPeriod() {
        assertThat(currentAt(SEED_END.minusMillis(1))).hasSize(5);
        assertThat(currentAt(SEED_END)).isEmpty();
    }

    private static List<Integer> heroOrders(List<BannerResponse> banners) {
        return banners.stream()
                .filter(banner -> banner.slot().equals("HOME_HERO"))
                .map(BannerResponse::displayOrder)
                .toList();
    }
}
