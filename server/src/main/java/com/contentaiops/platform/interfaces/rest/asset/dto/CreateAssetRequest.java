package com.contentaiops.platform.interfaces.rest.asset.dto;

import com.contentaiops.platform.application.error.ErrorMessages;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 创建资产请求 DTO。 */
public record CreateAssetRequest(
        @NotBlank(message = ErrorMessages.ASSET_TITLE_REQUIRED)
                @Size(max = 512, message = ErrorMessages.ASSET_TITLE_SIZE)
                String title) {}
