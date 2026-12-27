package com.contentaiops.platform.interfaces.rest.upload;

import com.contentaiops.platform.application.file.WorkspaceUploadPolicyService;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.file.WorkspaceUploadPolicy;
import com.contentaiops.platform.interfaces.rest.common.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;

/** 空间上传限制查看与管理员配置，不授予管理员正文权限。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/upload-policy")
public class UploadPolicyController {
    private final WorkspaceUploadPolicyService policies;
    private final CurrentUser user;
    /** 注入当前身份和空间策略服务。 */
    public UploadPolicyController(WorkspaceUploadPolicyService policies, CurrentUser user) {
        this.policies = policies;
        this.user = user;
    }
    /** 上传开始前显示允许类型、单文件上限和空间容量。 */
    @GetMapping
    public ApiResponse<WorkspaceUploadPolicy> get(@PathVariable UUID workspaceId) {
        return ApiResponse.success(policies.get(workspaceId, user.requireId(), RequestMetadataFactory.current()));
    }
    /** 管理员提交完整限制和当前版本，旧版本拒绝覆盖。 */
    @PutMapping
    public ApiResponse<WorkspaceUploadPolicy> update(
            @PathVariable UUID workspaceId, @Valid @RequestBody PolicyRequest body) {
        return ApiResponse.success(policies.update(
                workspaceId,
                user.requireId(),
                new WorkspaceUploadPolicy(
                        body.allowedExtensions(),
                        body.maxFileSizeBytes(),
                        body.workspaceQuotaBytes(),
                        body.lockVersion()),
                RequestMetadataFactory.current()));
    }
    /** 完整限制以字节为单位，空间配置只能收紧部署默认能力。 */
    public record PolicyRequest(
            @NotEmpty @Size(max = 32) Set<@NotBlank String> allowedExtensions,
            @Positive long maxFileSizeBytes,
            @Positive long workspaceQuotaBytes,
            @PositiveOrZero long lockVersion) {}
}
