package com.contentaiops.platform.interfaces.rest.asset.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 创建资产请求 DTO。 */
public record CreateAssetRequest(@NotBlank @Size(max = 512) String title) {
}
