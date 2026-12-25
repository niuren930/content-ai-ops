package com.contentaiops.platform.asset;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AssetRepository {
    private final JdbcTemplate jdbc;

    public AssetRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Asset create(UUID workspaceId, String title, UUID actorId) {
        return jdbc.queryForObject("""
                INSERT INTO asset(workspace_id, title, created_by, updated_by)
                VALUES (?, ?, ?, ?)
                RETURNING id, workspace_id, title, status, created_at
                """, (rs, rowNum) -> map(rs), workspaceId, title, actorId.toString(), actorId.toString());
    }

    public List<Asset> findByWorkspace(UUID workspaceId) {
        return jdbc.query("""
                SELECT id, workspace_id, title, status, created_at
                FROM asset
                WHERE workspace_id = ?
                ORDER BY created_at DESC
                """, (rs, rowNum) -> map(rs), workspaceId);
    }

    public Optional<Asset> findById(UUID workspaceId, UUID id) {
        return jdbc.query("""
                SELECT id, workspace_id, title, status, created_at
                FROM asset WHERE workspace_id = ? AND id = ?
                """, (rs, rowNum) -> map(rs), workspaceId, id).stream().findFirst();
    }

    private Asset map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Asset(rs.getObject("id", UUID.class), rs.getObject("workspace_id", UUID.class),
                rs.getString("title"), rs.getString("status"), rs.getObject("created_at", OffsetDateTime.class));
    }
}

