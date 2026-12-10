package com.shoppinglive.catalog.banner;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 배너 기본 데이터와 기간 비교를 운영과 같은 PostgreSQL 로 확인한다. 주간 일정을 만드는 재귀 쿼리와 시간대 있는 시각 계산이 DB 마다 다를 수 있다. 테스트마다
 * 새 스키마를 만들고 끝나면 지운다.
 */
@Tag("postgres")
@EnabledIfEnvironmentVariable(named = "CATALOG_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class CurrentBannerQueryPostgresTest extends CurrentBannerQueryTest {
    private final List<String> schemas = new ArrayList<>();

    private static DriverManagerDataSource admin(String suffix) {
        String url = System.getenv("CATALOG_TEST_POSTGRES_URL");
        return new DriverManagerDataSource(
                url + suffix,
                System.getenv().getOrDefault("CATALOG_TEST_POSTGRES_USER", "postgres"),
                System.getenv().getOrDefault("CATALOG_TEST_POSTGRES_PASSWORD", "postgres"));
    }

    @Override
    DataSource catalogDatabase() {
        String url = System.getenv("CATALOG_TEST_POSTGRES_URL");
        String schema = "catalog_banner_" + UUID.randomUUID().toString().replace("-", "");
        new JdbcTemplate(admin("")).execute("CREATE SCHEMA " + schema);
        schemas.add(schema);
        var source = admin((url.contains("?") ? "&" : "?") + "currentSchema=" + schema);
        Flyway.configure()
                .dataSource(source)
                .schemas(schema)
                .defaultSchema(schema)
                .load()
                .migrate();
        return source;
    }

    @AfterEach
    void dropSchemas() {
        var admin = new JdbcTemplate(admin(""));
        for (String schema : schemas) admin.execute("DROP SCHEMA " + schema + " CASCADE");
        schemas.clear();
    }
}
