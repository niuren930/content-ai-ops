package com.contentaiops.platform.application.port.out.distribution;

import com.contentaiops.platform.application.context.RequestMetadata;
import java.time.OffsetDateTime;
import java.util.UUID;

/** 版本或许可撤回时，由资产模块触发发布清单、领取和外部副本失效。 */
public interface ContentInvalidationPort {
    /**
     * 内容版本或许可失效时，撤回包含该版本的所有有效发布清单，联动失效领取并生成外部副本处置。
     *
     * @param workspaceId 工作空间 ID
     * @param versionId 被撤回或许可失效的资产版本 ID
     * @param reason 撤回原因，可为空，由实现提供默认说明
     * @param actorId 触发失效的操作人 ID
     * @param request 请求元数据，用于审计
     * @param now 失效联动使用的统一业务时间
     */
    void invalidateContent(
            UUID workspaceId, UUID versionId, String reason, UUID actorId, RequestMetadata request, OffsetDateTime now);
}
