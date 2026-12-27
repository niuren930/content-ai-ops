package com.contentaiops.platform.interfaces.rest.workspace;

import com.contentaiops.platform.application.operations.OperationsService;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.operations.WorkspaceMetrics;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 仅在业务鉴权后提供单空间观测，避免公开实例级管理端点。 */
@RestController
@Validated
public class OperationsController {
    /** 空间指标用例。 */
    private final OperationsService operations;
    /** 当前登录身份。 */
    private final CurrentUser user;
    /** 注入观测用例及身份端口。 */
    public OperationsController(OperationsService operations, CurrentUser user) {
        this.operations = operations;
        this.user = user;
    }

    /** 查询实时快照，追踪标识仅允许已有请求头支持的字符。 */
    @GetMapping("/api/v1/workspaces/{workspaceId}/operations/metrics")
    public ApiResponse<WorkspaceMetrics> metrics(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) @Pattern(regexp = "[A-Za-z0-9._:-]{1,128}", message = "请求或链路标识格式不正确")
                    String correlation,
            jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.success(
                operations.snapshot(workspaceId, user.requireId(), correlation, RequestMetadataFactory.current()));
    }
}
