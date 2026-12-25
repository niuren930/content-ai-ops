package com.contentaiops.platform.audit;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AuditEventRepository {
    private final JdbcTemplate jdbc;

    public AuditEventRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(UUID workspaceId, UUID actorUserId, String subject, String action, String objectType,
            UUID objectId, String outcome, String requestId, String traceId) {
        jdbc.update("""
                INSERT INTO audit_event(workspace_id, actor_user_id, subject, action, object_type, object_id,
                    outcome, request_id, trace_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, workspaceId, actorUserId, subject, action, objectType, objectId, outcome, requestId, traceId);
    }

    public List<AuditEvent> findByWorkspace(UUID workspaceId, int limit) {
        return jdbc.query("""
                SELECT id, workspace_id, actor_user_id, subject, action, object_type, object_id,
                       outcome, request_id, trace_id, created_at
                FROM audit_event
                WHERE workspace_id = ?
                ORDER BY created_at DESC
                LIMIT ?
                """, (rs, rowNum) -> new AuditEvent(
                rs.getObject("id", UUID.class),
                rs.getObject("workspace_id", UUID.class),
                rs.getObject("actor_user_id", UUID.class),
                rs.getString("subject"),
                rs.getString("action"),
                rs.getString("object_type"),
                rs.getObject("object_id", UUID.class),
                rs.getString("outcome"),
                rs.getString("request_id"),
                rs.getString("trace_id"),
                rs.getObject("created_at", java.time.OffsetDateTime.class)), workspaceId, Math.max(1, Math.min(limit, 200)));
    }
}

