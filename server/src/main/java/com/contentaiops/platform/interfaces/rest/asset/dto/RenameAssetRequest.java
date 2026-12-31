package com.contentaiops.platform.interfaces.rest.asset.dto;

import com.contentaiops.platform.application.error.ErrorMessages;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** 重命名只提交新标题和读取到的资产版本，不更改附件或历史版本。 */
public record RenameAssetRequest(
        /** 去除首尾空白后持久化的资产标题。 */
        @NotBlank(message = ErrorMessages.ASSET_TITLE_REQUIRED)
                @Size(max = 512, message = ErrorMessages.ASSET_TITLE_SIZE)
                String title,
        /** 当前资产的并发版本，拒绝覆盖其他人的编辑。 */
        @NotNull @PositiveOrZero Long lockVersion) {}
