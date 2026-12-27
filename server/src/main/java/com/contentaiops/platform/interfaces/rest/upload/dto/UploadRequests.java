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

    /** 网络传输前登记文件身份，不接受服务器路径或外部地址。 */
    public record Prepare(
            @NotNull UUID batchId,
            @jakarta.validation.constraints.NotBlank @Size(max = 512) String originalName,
            @Size(max = 255) String declaredMimeType,
            @jakarta.validation.constraints.PositiveOrZero long declaredSizeBytes,
            UUID retryOfJobId) {}

    /** 确认上传任务：选择动作，新建资产时提供标题，关联或追加版本时提供资产与版本内容。 */
    public record Confirm(
            @NotNull ConfirmAction action,
            UUID assetId,
            @Size(max = 512, message = ErrorMessages.ASSET_TITLE_SIZE) String title,
            UUID previousVersionId,
            @Valid VersionContent content) {}
}
