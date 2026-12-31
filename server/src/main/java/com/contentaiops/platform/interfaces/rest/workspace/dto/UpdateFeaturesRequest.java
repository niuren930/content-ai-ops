package com.contentaiops.platform.interfaces.rest.workspace.dto;

import com.contentaiops.platform.domain.workspace.WorkspaceFeature;
import com.contentaiops.platform.domain.workspace.WorkspaceMode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.Set;

/** 空间功能配置请求，要求提供完整的启用集合与原版本。 */
public record UpdateFeaturesRequest(
        /** 当前选中的预设。 */
        @NotNull WorkspaceMode mode,
        /** 自定义启用的模块，空集保留基础能力。 */
        @NotNull Set<@NotNull WorkspaceFeature> enabledFeatures,
        /** 防止多名管理员互相覆盖。 */
        @NotNull @PositiveOrZero Long lockVersion) {}
