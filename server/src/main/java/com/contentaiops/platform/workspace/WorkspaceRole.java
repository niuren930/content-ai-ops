package com.contentaiops.platform.workspace;

import java.util.Locale;
import java.util.Optional;

/** 工作空间成员角色，数据库和 API 均使用枚举名称作为稳定编码。 */
public enum WorkspaceRole {
    OWNER,
    ADMIN,
    OPERATOR,
    PRODUCER,
    REVIEWER,
    VIEWER;

    public static Optional<WorkspaceRole> parse(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(value.trim().toUpperCase(Locale.ROOT)).map(WorkspaceRole::valueOf);
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    public static WorkspaceRole fromDatabase(String value) {
        return parse(value).orElseThrow(() -> new IllegalStateException("Unknown workspace role: " + value));
    }
}
