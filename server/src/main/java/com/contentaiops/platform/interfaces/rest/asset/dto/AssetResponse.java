package com.contentaiops.platform.interfaces.rest.asset.dto;

import com.contentaiops.platform.domain.asset.Asset;
import java.time.OffsetDateTime;
import java.util.UUID;

/** 资产响应 DTO。 */
public record AssetResponse(
        UUID id, UUID workspaceId, String title, String status, OffsetDateTime createdAt, UUID currentVersionId) {
    /** 将领域资产转换为 REST 响应 DTO。 */
    public static AssetResponse from(Asset asset) {
        return new AssetResponse(
                asset.id(),
                asset.workspaceId(),
                asset.title(),
                asset.status().name(),
                asset.createdAt(),
                asset.currentVersionId());
    }
}
