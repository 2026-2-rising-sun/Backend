package com.shoppinglive.catalog.banner;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** 지금 시각에 게시 기간 [starts_at, ends_at) 안에 있는 배너를 자리, 순서대로 읽는다. */
public class CurrentBannerQuery {
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public CurrentBannerQuery(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public List<BannerResponse> findCurrent() {
        return jdbc.query(
                """
                SELECT s.slot, s.display_order, b.banner_id, b.eyebrow, b.headline, b.description,
                       b.tags, b.art, b.image_url, b.link_url, b.cta_label, b.tone
                FROM banner_schedule s JOIN banner b ON b.banner_id = s.banner_id
                WHERE s.starts_at <= :now AND s.ends_at > :now
                ORDER BY s.slot, s.display_order, b.banner_id
                """,
                Map.of("now", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)),
                (rs, row) -> banner(rs));
    }

    private static BannerResponse banner(ResultSet rs) throws SQLException {
        return new BannerResponse(
                rs.getString("banner_id"),
                rs.getString("slot"),
                rs.getInt("display_order"),
                rs.getString("eyebrow"),
                lines(rs.getString("headline")),
                rs.getString("description"),
                lines(rs.getString("tags")),
                lines(rs.getString("art")),
                rs.getString("image_url"),
                rs.getString("link_url"),
                rs.getString("cta_label"),
                rs.getString("tone"));
    }

    /** DB 에는 여러 값을 줄바꿈으로 나눠 담는다. CRLF 와 빈 줄은 값으로 보지 않는다. */
    private static List<String> lines(String value) {
        if (value == null) return List.of();
        return Arrays.stream(value.split("\\R")).filter(line -> !line.isBlank()).toList();
    }
}
