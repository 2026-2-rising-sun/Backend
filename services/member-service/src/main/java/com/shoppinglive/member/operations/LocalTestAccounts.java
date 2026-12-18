package com.shoppinglive.member.operations;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 로컬 계정도 일반 BCrypt 로그인과 세션 발급을 거치며 인증을 우회하지 않는다. */
@Component
@Profile("local & !dev & !prod & !production")
@ConditionalOnProperty(name = "member.local-test-accounts.enabled", havingValue = "true")
public class LocalTestAccounts implements ApplicationRunner {
    /** 판매자 이름이 곧 브랜드명이다. 로그인 ID는 비밀번호와 같다. */
    static final Map<String, String> SELLERS =
            Map.ofEntries(
                    Map.entry("seller", "소담결"),
                    Map.entry("seller2", "블러썸노트"),
                    Map.entry("seller3", "그린팜키친"),
                    Map.entry("seller4", "로스트앤리프"),
                    Map.entry("seller5", "모노하우스"),
                    Map.entry("seller6", "단정한하루"),
                    Map.entry("seller7", "볼트원"),
                    Map.entry("seller8", "아틀리에 누아"),
                    Map.entry("seller9", "몽글키즈"),
                    Map.entry("seller10", "오브제 스튜디오"));

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;

    public LocalTestAccounts(JdbcTemplate jdbc, PasswordEncoder passwords) {
        this.jdbc = jdbc;
        this.passwords = passwords;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments arguments) {
        create("user", "USER", "테스트 유저");
        SELLERS.forEach((login, brand) -> create(login, "SELLER", brand));
    }

    private void create(String login, String role, String displayName) {
        UUID id =
                UUID.nameUUIDFromBytes(
                        ("shoppinglive-local-" + login).getBytes(StandardCharsets.UTF_8));
        String email = login + "@local.test";
        var existing =
                jdbc.queryForList(
                        "SELECT id, password_hash, role, withdrawn_at FROM members WHERE email = ?",
                        email);
        if (!existing.isEmpty()) {
            var member = existing.getFirst();
            if (!id.toString().equals(member.get("id").toString())
                    || !role.equals(member.get("role"))
                    || member.get("withdrawn_at") != null
                    || !passwords.matches(login, member.get("password_hash").toString())) {
                throw new IllegalStateException(
                        "로컬 테스트 계정이 기존 회원과 충돌합니다. 테스트 계정을 끄거나 전용 로컬 DB를 사용해 주세요.");
            }
            return;
        }
        jdbc.update(
                """
            INSERT INTO members(id,email,password_hash,display_name,role,created_at,updated_at,version)
            VALUES (?,?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """,
                id,
                email,
                passwords.encode(login),
                displayName,
                role);
    }
}
