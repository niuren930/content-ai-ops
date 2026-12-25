package com.contentaiops.platform.domain.file;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/** 工作空间内内容资产与文件对象的关联视图。 */
public record AssetFile(
        UUID attachmentId, UUID workspaceId, UUID assetId, ContentFile file, UUID createdBy, OffsetDateTime createdAt) {
    /** 校验关联双方必须属于同一工作空间。 */
    public AssetFile {
        Objects.requireNonNull(attachmentId, "attachmentId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
        if (!workspaceId.equals(file.workspaceId())) {
            throw new IllegalArgumentException("资产文件关联跨越了工作空间边界");
        }
    }

    /** 创建一条新的资产文件关联。 */
    public static AssetFile create(
            UUID workspaceId, UUID assetId, ContentFile file, UUID createdBy, OffsetDateTime now) {
        return new AssetFile(UUID.randomUUID(), workspaceId, assetId, file, createdBy, now);
    }

    /** 返回关联的文件对象 ID。 */
    public UUID fileId() {
        return file.id();
    }
}
