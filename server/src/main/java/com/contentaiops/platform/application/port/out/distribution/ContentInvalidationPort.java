package com.contentaiops.platform.application.port.out.distribution;

import com.contentaiops.platform.application.context.RequestMetadata;
import java.time.OffsetDateTime;
import java.util.UUID;

/** 版本或许可撤回时，由资产模块触发发布清单、领取和外部副本失效。 */
public interface ContentInvalidationPort {
    void invalidateContent(
            UUID workspaceId, UUID versionId, String reason, UUID actorId, RequestMetadata request, OffsetDateTime now);
}
