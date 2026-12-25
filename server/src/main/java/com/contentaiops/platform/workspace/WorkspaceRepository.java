package com.contentaiops.platform.workspace;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class WorkspaceRepository {
    private final JdbcTemplate jdbc;

    public WorkspaceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Workspace create(String name, String timezone, UUID actorUserId) {
        Workspace workspace = jdbc.queryForObject("""
                INSERT INTO workspace(name, timezone, created_by, updated_by)
                VALUES (?, ?, ?, ?)
                RETURNING id, name, timezone, created_at
                """, (rs, rowNum) -> new Workspace(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getString("timezone"), rs.getObject("created_at", java.time.OffsetDateTime.class)),
                name, timezone, actorUserId.toString(), actorUserId.toString());
        jdbc.update("""
                INSERT INTO membership(workspace_id, user_id, subject, role_code, status)
                VALUES (?, ?, ?, 'OWNER', 'ACTIVE')
                """, workspace.id(), actorUserId, actorUserId.toString());
        return workspace;
    }

    public List<Workspace> findForUser(UUID userId) {
        return jdbc.query("""
                SELECT w.id, w.name, w.timezone, w.created_at
                FROM workspace w
                JOIN membership m ON m.workspace_id = w.id
                WHERE m.user_id = ? AND m.status = 'ACTIVE'
                ORDER BY w.created_at DESC
                """, (rs, rowNum) -> new Workspace(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getString("timezone"), rs.getObject("created_at", java.time.OffsetDateTime.class)), userId);
    }

    public Optional<Workspace> findById(UUID id) {
        return jdbc.query("SELECT id, name, timezone, created_at FROM workspace WHERE id = ?",
                (rs, rowNum) -> new Workspace(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getString("timezone"), rs.getObject("created_at", java.time.OffsetDateTime.class)), id)
                .stream().findFirst();
    }

    public Optional<WorkspaceMembership> findMembership(UUID workspaceId, UUID userId) {
        return jdbc.query("""
                SELECT m.workspace_id, m.user_id, u.username, u.display_name, m.role_code, m.status
                FROM membership m
                JOIN user_account u ON u.id = m.user_id
                WHERE m.workspace_id = ? AND m.user_id = ?
                """, (rs, rowNum) -> new WorkspaceMembership(rs.getObject("workspace_id", UUID.class),
                rs.getObject("user_id", UUID.class), rs.getString("username"), rs.getString("display_name"),
                rs.getString("role_code"), rs.getString("status")), workspaceId, userId).stream().findFirst();
    }

    public List<WorkspaceMembership> findMembers(UUID workspaceId) {
        return jdbc.query("""
                SELECT m.workspace_id, m.user_id, u.username, u.display_name, m.role_code, m.status
                FROM membership m
                JOIN user_account u ON u.id = m.user_id
                WHERE m.workspace_id = ?
                ORDER BY m.created_at ASC
                """, (rs, rowNum) -> new WorkspaceMembership(rs.getObject("workspace_id", UUID.class),
                rs.getObject("user_id", UUID.class), rs.getString("username"), rs.getString("display_name"),
                rs.getString("role_code"), rs.getString("status")), workspaceId);
    }

    public WorkspaceMembership addMember(UUID workspaceId, UUID userId, String username, String displayName, String role) {
        jdbc.update("""
                INSERT INTO membership(workspace_id, user_id, subject, role_code, status)
                VALUES (?, ?, ?, ?, 'ACTIVE')
                """, workspaceId, userId, userId.toString(), role);
        return new WorkspaceMembership(workspaceId, userId, username, displayName, role, "ACTIVE");
    }
}

