package com.contentaiops.platform.domain.asset;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 工作空间内的内容资产领域对象。 */
public record Asset(UUID id, UUID workspaceId, String title, AssetStatus status, OffsetDateTime createdAt) {
}
