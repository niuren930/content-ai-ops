package com.contentaiops.platform.identity;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {
    private final JdbcTemplate jdbc;

    public UserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<UserAccount> findByUsername(String username) {
        return queryOne("SELECT id, username, password_hash, display_name, status, created_at FROM user_account WHERE username = ?", username);
    }

    public Optional<UserAccount> findById(UUID id) {
        return queryOne("SELECT id, username, password_hash, display_name, status, created_at FROM user_account WHERE id = ?", id);
    }

    public UserAccount create(String username, String passwordHash, String displayName) {
        return jdbc.queryForObject("""
                INSERT INTO user_account(username, password_hash, display_name)
                VALUES (?, ?, ?)
                RETURNING id, username, password_hash, display_name, status, created_at
                """, (rs, rowNum) -> map(rs), username, passwordHash, displayName);
    }

    private Optional<UserAccount> queryOne(String sql, Object value) {
        return jdbc.query(sql, (rs, rowNum) -> map(rs), value).stream().findFirst();
    }

    private UserAccount map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new UserAccount(rs.getObject("id", UUID.class), rs.getString("username"),
                rs.getString("password_hash"), rs.getString("display_name"), rs.getString("status"),
                rs.getObject("created_at", java.time.OffsetDateTime.class));
    }
}

