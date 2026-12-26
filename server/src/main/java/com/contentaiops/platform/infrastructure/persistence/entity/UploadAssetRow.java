package com.contentaiops.platform.infrastructure.persistence.entity;

import java.util.UUID;

/** 重复候选文件已关联资产的查询行。 */
public class UploadAssetRow {
    public UUID assetId;
    public String title;
    public String status;
}
