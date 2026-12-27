package com.contentaiops.platform.application.port.out.file;

import com.contentaiops.platform.domain.file.WorkspaceUploadPolicy;
import java.util.*;

/** 空间上传限制持久化端口。 */
public interface WorkspaceUploadPolicyRepository {
    /** 读取显式限制，未配置时返回空。 */
    Optional<WorkspaceUploadPolicy> find(UUID workspaceId);
    /** 在空间锁内保存策略及操作者，递增版本由用例控制。 */
    void save(UUID workspaceId, UUID actorId, WorkspaceUploadPolicy policy);
}
