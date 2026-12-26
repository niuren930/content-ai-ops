package com.contentaiops.platform.application.distribution;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.distribution.DistributionRepository;
import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** 按工作空间读取发布清单、当前修订与内容项。 */
@Service
public class ReleaseLookup {
    private final DistributionRepository distribution;

    /** 注入按工作空间读取发布清单、当前修订与内容项所需的协作对象。 */
    public ReleaseLookup(DistributionRepository distribution) {
        this.distribution = distribution;
    }

    /**
     * 按工作空间和清单 ID 获取发布清单，不存在时抛出未找到异常。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @return 发布清单
     */
    Release requireRelease(UUID workspaceId, UUID releaseId) {
        return distribution
                .findRelease(workspaceId, releaseId)
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单不存在"));
    }

    /**
     * 获取发布清单并校验乐观锁版本号，版本不一致时抛出冲突异常。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param expectedVersion 调用方持有的锁版本号
     * @return 版本匹配的发布清单
     */
    Release requireExpectedRelease(UUID workspaceId, UUID releaseId, long expectedVersion) {
        Release release = requireRelease(workspaceId, releaseId);
        if (release.lockVersion() != expectedVersion) {
            throw new ApplicationExceptions.Conflict("发布清单已被修改，请刷新后重试");
        }
        return release;
    }

    /**
     * 获取发布清单当前修订号的修订记录，缺失时抛出未找到异常。
     *
     * @param release 发布清单
     * @return 当前修订
     */
    ReleaseRevision currentRevision(Release release) {
        return distribution
                .findRevision(release.workspaceId(), release.id(), release.currentRevisionNo())
                .orElseThrow(() -> new ApplicationExceptions.NotFound("发布清单修订不存在"));
    }

    /**
     * 查询发布清单当前修订下的全部内容项。
     *
     * @param release 发布清单
     * @return 当前修订的内容项列表
     */
    List<ReleaseItem> currentItems(Release release) {
        return distribution.listItems(
                release.workspaceId(), currentRevision(release).id());
    }
}
