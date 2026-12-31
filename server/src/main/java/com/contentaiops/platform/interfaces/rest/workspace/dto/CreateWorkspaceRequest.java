package com.contentaiops.platform.interfaces.rest.workspace.dto;

import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.domain.workspace.WorkspaceFeature;
import com.contentaiops.platform.domain.workspace.WorkspaceMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Set;

/** 创建工作空间请求 DTO。 */
public record CreateWorkspaceRequest(
        @NotBlank(message = ErrorMessages.WORKSPACE_NAME_REQUIRED)
                @Size(max = 160, message = ErrorMessages.WORKSPACE_NAME_SIZE)
                String name,
        @NotBlank(message = ErrorMessages.TIMEZONE_REQUIRED) @Size(max = 64, message = ErrorMessages.TIMEZONE_SIZE)
                String timezone,
        /** 旧客户端省略时保留完整功能，行业模板默认以团队协作为起点。 */
        WorkspaceMode mode,
        /** 仅创建者显式选择时追加制作人身份。 */
        boolean joinAsProducer,
        /** 可选行业场景，不能指定外部地址。 */
        @Size(max = 48) String templateCode,
        /** 省略使用场景或模式默认值，空集合只启用基础功能。 */
        Set<WorkspaceFeature> enabledFeatures,
        /** 要复制的角色原型，省略复制全部。 */
        @Size(max = 5) Set<String> templateRoles,
        /** 只有主动兼任制作人才可生成示例草稿。 */
        boolean includeSamples) {
    /** 兼容未指定模式的请求。 */
    public CreateWorkspaceRequest {
        if (mode == null) mode = templateCode == null ? WorkspaceMode.ENTERPRISE : WorkspaceMode.TEAM;
    }
}
