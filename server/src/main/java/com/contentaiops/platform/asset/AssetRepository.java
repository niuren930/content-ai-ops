package com.contentaiops.platform.asset;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
/** 提供带 workspace_id 条件的资产读写，防止跨空间查询。 */
public class AssetRepository {
    private final JdbcTemplate jdbc;

    public AssetRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 创建资产并记录创建人。 */
    public Asset create(UUID workspaceId, String title, UUID actorId) {
        return jdbc.queryForObject("""
                INSERT INTO asset(workspace_id, title, created_by, updated_by)
                VALUES (?, ?, ?, ?)
                RETURNING id, workspace_id, title, status, created_at
                """, (rs, rowNum) -> map(rs), workspaceId, title, actorId.toString(), actorId.toString());
    }

    /** 查询指定工作空间的资产列表。 */
    public List<Asset> findByWorkspace(UUID workspaceId) {
        return jdbc.query("""
                SELECT id, workspace_id, title, status, created_at
                FROM asset
                WHERE workspace_id = ?
                ORDER BY created_at DESC
                """, (rs, rowNum) -> map(rs), workspaceId);
    }

    /** 在指定工作空间内查找资产，资产 ID 不跨空间解析。 */
    public Optional<Asset> findById(UUID workspaceId, UUID id) {
        return jdbc.query("""
                SELECT id, workspace_id, title, status, created_at
                FROM asset WHERE workspace_id = ? AND id = ?
                """, (rs, rowNum) -> map(rs), workspaceId, id).stream().findFirst();
    }

    /** 将数据库行映射为资产对象。 */
    private Asset map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Asset(rs.getObject("id", UUID.class), rs.getObject("workspace_id", UUID.class),
                rs.getString("title"), AssetStatus.valueOf(rs.getString("status")),
                rs.getObject("created_at", OffsetDateTime.class));
    }
}

