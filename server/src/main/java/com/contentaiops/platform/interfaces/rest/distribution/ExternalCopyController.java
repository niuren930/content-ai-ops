package com.contentaiops.platform.interfaces.rest.distribution;

import com.contentaiops.platform.application.distribution.DistributionApplicationService;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.distribution.dto.DistributionRequests;
import com.contentaiops.platform.interfaces.rest.distribution.dto.DistributionResponses;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 撤回后外部副本处置核验 REST 适配器。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/external-copies")
public class ExternalCopyController {
    private final DistributionApplicationService distribution;
    private final CurrentUser user;

    /**
     * 构造外部副本处置 REST 适配器，注入发布应用服务和当前用户上下文。
     *
     * @param distribution 发布分发应用服务
     * @param user 当前登录用户提供者
     */
    public ExternalCopyController(DistributionApplicationService distribution, CurrentUser user) {
        this.distribution = distribution;
        this.user = user;
    }

    /**
     * 将撤回后生成的外部副本处置记录标记为已核验完成。
     *
     * @param workspaceId 工作空间 ID
     * @param dispositionId 外部副本处置记录 ID
     * @param body 核验请求体，包含乐观锁版本号与处置说明
     * @return 已核验的外部副本处置记录响应
     */
    @PostMapping("/{dispositionId}/resolve")
    public ApiResponse<DistributionResponses.DispositionView> resolve(
            @PathVariable UUID workspaceId,
            @PathVariable UUID dispositionId,
            @Valid @RequestBody DistributionRequests.ResolveDisposition body) {
        return ApiResponse.success(DistributionResponses.DispositionView.from(distribution.resolveDisposition(
                workspaceId,
                dispositionId,
                body.lockVersion(),
                body.note(),
                user.requireId(),
                RequestMetadataFactory.current())));
    }
}
