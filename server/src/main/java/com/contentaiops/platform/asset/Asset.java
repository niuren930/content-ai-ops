package com.contentaiops.platform.asset;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 工作空间内的逻辑内容资产摘要。 */
public record Asset(UUID id, UUID workspaceId, String title, AssetStatus status, OffsetDateTime createdAt) {
}

