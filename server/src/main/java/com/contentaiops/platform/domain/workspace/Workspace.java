package com.contentaiops.platform.domain.workspace;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 工作空间领域对象。
 *
 * @param id 工作空间 ID
 * @param name 工作空间名称
 * @param timezone IANA 时区名称
 * @param createdAt 创建时间
 */
public record Workspace(UUID id, String name, String timezone, OffsetDateTime createdAt) {}
