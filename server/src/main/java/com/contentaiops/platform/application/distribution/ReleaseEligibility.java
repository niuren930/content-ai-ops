package com.contentaiops.platform.application.distribution;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.extension.CoverageExtensions;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.asset.AssetVersionRepository;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.domain.asset.PublicationScope;
import com.contentaiops.platform.domain.asset.VersionStatus;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import com.contentaiops.platform.domain.planning.PreparationPlan;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** 创建清单时按计划校验，开放和领取时按冻结修订复核同一版本。 */
@Service
public class ReleaseEligibility {
    /** 已启用的行业规则与历史绑定。 */
    private final CoverageExtensions industry;

    private final AssetRepository assets;
    private final AssetVersionRepository versions;
    private final ContentFileRepository files;

    /** 通过同一工作空间内的资产、版本和文件仓储加载校验所需的最新状态。 */
    public ReleaseEligibility(
            AssetRepository assets,
            AssetVersionRepository versions,
            ContentFileRepository files,
            CoverageExtensions industry) {
        this.industry = industry;
        this.assets = assets;
        this.versions = versions;
        this.files = files;
    }

    /** 创建和修订清单时，区分资源缺失与当前状态冲突，保留原接口提示。 */
    void requireEligible(UUID workspaceId, ReleaseItemCommand command, PreparationPlan plan) {
        switch (check(workspaceId, command.assetId(), command.versionId(), plan.publicationScope())) {
            case ASSET_MISSING -> throw new ApplicationExceptions.NotFound("发布清单资产不存在");
            case WITHDRAWN -> throw new ApplicationExceptions.Conflict("已撤回资产不能加入发布清单");
            case VERSION_MISSING -> throw new ApplicationExceptions.NotFound("发布清单版本不存在");
            case UNPUBLISHED -> throw new ApplicationExceptions.Conflict("只有当前已正式发布的版本可以锁入发布清单");
            case UNLICENSED -> throw new ApplicationExceptions.Conflict("版本来宾许可未核验或未覆盖发布清单完整用途范围");
            case FILE_MISSING -> throw new ApplicationExceptions.NotFound("版本文件不存在");
            case FILE_NOT_READY -> throw new ApplicationExceptions.Conflict("版本文件必须已确认登记并通过安全检查");
            case ELIGIBLE -> {}
        }
    }

    /** 返回开放或领取的首个阻断原因，符合条件返回 null，由调用方决定是否记拒绝审计。 */
    String problem(UUID workspaceId, ReleaseItem item, ReleaseRevision revision) {
        return switch (check(workspaceId, item.assetId(), item.assetVersionId(), revision.publicationScope())) {
            case ASSET_MISSING, WITHDRAWN -> "资产已撤回或不存在";
            case VERSION_MISSING -> "版本不存在";
            case UNPUBLISHED -> "版本已撤回或不再是正式版本";
            case UNLICENSED -> "许可未核验或不再覆盖清单范围";
            case FILE_MISSING, FILE_NOT_READY -> "文件缺失或未通过安全检查";
            case ELIGIBLE -> null;
        };
    }

    /** 实际取用除全期覆盖外，许可还必须在请求时刻有效；提前准备清单不受此限制。 */
    String accessProblem(UUID workspaceId, ReleaseItem item, ReleaseRevision revision, java.time.OffsetDateTime now) {
        String problem = problem(workspaceId, item, revision);
        if (problem != null) return problem;
        if (!industry.available(workspaceId, revision.id())) return "原行业规则已停用或不可用，请联系空间管理员";
        var version = versions.find(workspaceId, item.assetId(), item.assetVersionId())
                .orElseThrow();
        return version.content().sourceLicense().validAt(now) ? null : "许可尚未生效或已经过期";
    }

    /** 按资产、版本、许可、文件顺序短路，避免改变多个条件同时失败时的提示。 */
    private Result check(UUID workspaceId, UUID assetId, UUID versionId, PublicationScope scope) {
        var asset = assets.findById(workspaceId, assetId).orElse(null);
        if (asset == null) return Result.ASSET_MISSING;
        if (asset.status() == AssetStatus.WITHDRAWN) return Result.WITHDRAWN;
        var version = versions.find(workspaceId, assetId, versionId).orElse(null);
        if (version == null) return Result.VERSION_MISSING;
        if (version.status() != VersionStatus.PUBLISHED) return Result.UNPUBLISHED;
        if (version.publication() == null
                || !version.publication().covers(scope)
                || !version.hasVerifiedLicenseFor(scope)) return Result.UNLICENSED;
        for (UUID fileId : version.content().fileIds()) {
            var file = files.findById(workspaceId, fileId).orElse(null);
            if (file == null) return Result.FILE_MISSING;
            if (!file.isReadyForPublication()) return Result.FILE_NOT_READY;
        }
        return Result.ELIGIBLE;
    }

    /** 资格结果保留缺失与不合格的区别，便于各入口映射不同错误。 */
    private enum Result {
        /** 资产不存在。 */
        ASSET_MISSING,
        /** 资产已撤回。 */
        WITHDRAWN,
        /** 清单指定版本不存在。 */
        VERSION_MISSING,
        /** 版本未正式发布。 */
        UNPUBLISHED,
        /** 许可未核验或范围不足。 */
        UNLICENSED,
        /** 引用文件不存在。 */
        FILE_MISSING,
        /** 文件未登记或未通过安全扫描。 */
        FILE_NOT_READY,
        /** 所有条件均满足。 */
        ELIGIBLE
    }
}
