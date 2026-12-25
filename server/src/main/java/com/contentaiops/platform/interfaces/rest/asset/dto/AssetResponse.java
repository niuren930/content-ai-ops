package com.contentaiops.platform.interfaces.rest.asset.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.contentaiops.platform.domain.asset.Asset;

/** 资产响应 DTO。 */
public record AssetResponse(UUID id, UUID workspaceId, String title, String status, OffsetDateTime createdAt) {
    public static AssetResponse from(Asset asset) {
        return new AssetResponse(asset.id(), asset.workspaceId(), asset.title(), asset.status().name(), asset.createdAt());
    }
}
