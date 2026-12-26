package com.contentaiops.platform.interfaces.rest.upload.dto;

import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.domain.asset.VersionContent;
import com.contentaiops.platform.domain.upload.ConfirmAction;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** 上传任务写操作请求体集合。 */
public final class UploadRequests {
    private UploadRequests() {}

    /** 确认上传任务：选择动作，新建资产时提供标题，关联或追加版本时提供资产与版本内容。 */
    public record Confirm(
            @NotNull ConfirmAction action,
            UUID assetId,
            @Size(max = 512, message = ErrorMessages.ASSET_TITLE_SIZE) String title,
            UUID previousVersionId,
            @Valid VersionContent content) {}
}
