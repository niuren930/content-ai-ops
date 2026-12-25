package com.contentaiops.platform.identity;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
/** 负责用户账户的查询和创建。 */
public class UserRepository {
    private final JdbcTemplate jdbc;

    /** 创建用户仓储并注入 JDBC 访问器。 */
    public UserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 按归一化用户名查询账户。 */
    public Optional<UserAccount> findByUsername(String username) {
        return queryOne("SELECT id, username, password_hash, display_name, status, created_at FROM user_account WHERE username = ?", username);
    }

    /** 按用户 UUID 查询账户。 */
    public Optional<UserAccount> findById(UUID id) {
        return queryOne("SELECT id, username, password_hash, display_name, status, created_at FROM user_account WHERE id = ?", id);
    }

    /** 保存一个已经完成密码散列的用户账户。 */
    public UserAccount create(String username, String passwordHash, String displayName) {
        return jdbc.queryForObject("""
                INSERT INTO user_account(username, password_hash, display_name)
                VALUES (?, ?, ?)
                RETURNING id, username, password_hash, display_name, status, created_at
                """, (rs, rowNum) -> map(rs), username, passwordHash, displayName);
    }

    /** 执行单行查询并转换为空值安全的 Optional。 */
    private Optional<UserAccount> queryOne(String sql, Object value) {
        return jdbc.query(sql, (rs, rowNum) -> map(rs), value).stream().findFirst();
    }

    /** 将账户结果集转换为领域对象。 */
    private UserAccount map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new UserAccount(rs.getObject("id", UUID.class), rs.getString("username"),
                rs.getString("password_hash"), rs.getString("display_name"), rs.getString("status"),
                rs.getObject("created_at", java.time.OffsetDateTime.class));
    }
}

