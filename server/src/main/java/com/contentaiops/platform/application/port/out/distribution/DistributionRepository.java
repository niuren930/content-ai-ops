package com.contentaiops.platform.application.port.out.distribution;

import com.contentaiops.platform.domain.distribution.ChannelReceipt;
import com.contentaiops.platform.domain.distribution.Claim;
import com.contentaiops.platform.domain.distribution.ClaimAccessEvent;
import com.contentaiops.platform.domain.distribution.ExternalCopyDisposition;
import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseItem;
import com.contentaiops.platform.domain.distribution.ReleaseRevision;
import com.contentaiops.platform.domain.distribution.ReleaseStatus;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 发布清单、渠道回执、受控领取和外部副本处置的持久化端口。 */
public interface DistributionRepository {
    /**
     * 按工作空间和发布清单 ID 查询发布清单。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @return 发布清单，不存在时为空
     */
    Optional<Release> findRelease(UUID workspaceId, UUID releaseId);

    /** 锁定发布清单行，串行化领取写入与撤回/关闭等状态变更。 */
    void lockRelease(UUID workspaceId, UUID releaseId);

    /**
     * 按创建人幂等键查询已创建的发布清单，用于创建请求幂等重放。
     *
     * @param workspaceId 工作空间 ID
     * @param actorId 创建人 ID
     * @param requestKey 幂等键
     * @return 已存在的发布清单，不存在时为空
     */
    Optional<Release> findReleaseByRequest(UUID workspaceId, UUID actorId, UUID requestKey);

    /**
     * 分页查询工作空间下的发布清单，可按状态筛选。
     *
     * @param workspaceId 工作空间 ID
     * @param status 状态筛选条件，为空时不过滤
     * @param offset 跳过的记录数
     * @param limit 最多返回的记录数
     * @return 发布清单列表，通常按创建时间倒序
     */
    List<Release> listReleases(UUID workspaceId, ReleaseStatus status, long offset, int limit);

    /**
     * 分页查询在指定时间对某受众组可见的清单（已锁定或已开放且处于开放窗口内）。
     *
     * @param workspaceId 工作空间 ID
     * @param audience 成员受众组标识
     * @param now 当前时间，用于判断清单可用性
     * @param offset 跳过的记录数
     * @param limit 最多返回的记录数
     * @return 可见发布清单列表
     */
    List<Release> listAvailableReleases(UUID workspaceId, String audience, OffsetDateTime now, long offset, int limit);

    /**
     * 查询某内容准备计划关联的全部发布清单。
     *
     * @param workspaceId 工作空间 ID
     * @param planId 内容准备计划 ID
     * @return 发布清单列表
     */
    List<Release> listReleasesByPlan(UUID workspaceId, UUID planId);

    /**
     * 查询包含指定资产版本的发布清单，用于版本撤回时联动失效。
     *
     * @param workspaceId 工作空间 ID
     * @param versionId 资产版本 ID
     * @return 包含该版本的发布清单列表
     */
    List<Release> listReleasesContainingVersion(UUID workspaceId, UUID versionId);

    /**
     * 新建发布清单。
     *
     * @param release 待持久化的发布清单
     */
    void createRelease(Release release);

    /**
     * 更新发布清单状态或锁版本号。
     *
     * @param release 待更新的发布清单
     * @return 更新后的发布清单
     */
    Release updateRelease(Release release);

    /**
     * 按发布清单和修订号查询修订记录。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param revisionNo 修订号
     * @return 发布清单修订，不存在时为空
     */
    Optional<ReleaseRevision> findRevision(UUID workspaceId, UUID releaseId, int revisionNo);

    /**
     * 新建发布清单修订。
     *
     * @param revision 待持久化的修订记录
     */
    void createRevision(ReleaseRevision revision);

    /**
     * 批量新建发布清单内容项。
     *
     * @param items 待持久化的内容项列表
     */
    void createItems(List<ReleaseItem> items);

    /**
     * 在指定修订下按内容项 ID 查询内容项。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseRevisionId 发布清单修订 ID
     * @param releaseItemId 发布清单内容项 ID
     * @return 内容项，不存在时为空
     */
    Optional<ReleaseItem> findItem(UUID workspaceId, UUID releaseRevisionId, UUID releaseItemId);

    /**
     * 查询指定修订下的全部内容项。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseRevisionId 发布清单修订 ID
     * @return 内容项列表
     */
    List<ReleaseItem> listItems(UUID workspaceId, UUID releaseRevisionId);

    /**
     * 按核验人幂等键查询已录入的渠道回执。
     *
     * @param workspaceId 工作空间 ID
     * @param verifierId 核验人 ID
     * @param requestKey 幂等键
     * @return 已存在的渠道回执，不存在时为空
     */
    Optional<ChannelReceipt> findReceiptByRequest(UUID workspaceId, UUID verifierId, UUID requestKey);

    /**
     * 新建渠道回执。
     *
     * @param receipt 待持久化的渠道回执
     */
    void createReceipt(ChannelReceipt receipt);

    /**
     * 查询指定发布清单修订下的渠道回执，按录入时间倒序返回以支持取最新回执。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param releaseRevisionId 发布清单修订 ID
     * @return 渠道回执列表
     */
    List<ChannelReceipt> listReceipts(UUID workspaceId, UUID releaseId, UUID releaseRevisionId);

    /**
     * 按工作空间和领取记录 ID 查询领取记录。
     *
     * @param workspaceId 工作空间 ID
     * @param claimId 领取记录 ID
     * @return 领取记录，不存在时为空
     */
    Optional<Claim> findClaim(UUID workspaceId, UUID claimId);

    /**
     * 按消费者幂等键查询已创建的领取记录。
     *
     * @param workspaceId 工作空间 ID
     * @param consumerId 领取人 ID
     * @param requestKey 幂等键
     * @return 已存在的领取记录，不存在时为空
     */
    Optional<Claim> findClaimByRequest(UUID workspaceId, UUID consumerId, UUID requestKey);

    /**
     * 分页查询领取记录，可按消费者和发布清单筛选。
     *
     * @param workspaceId 工作空间 ID
     * @param consumerId 消费者 ID，为空时查询全部消费者
     * @param releaseId 发布清单 ID，为空时不过滤
     * @param filter 领取历史筛选
     * @param offset 跳过的记录数
     * @param limit 最多返回的记录数
     * @return 领取记录列表
     */
    List<Claim> listClaims(
            UUID workspaceId, UUID consumerId, UUID releaseId, ClaimFilter filter, long offset, int limit);

    /**
     * 领取历史条件，不改变当前访问资格的实时判定。
     * @param confirmed 仅保留曾经确认使用的记录
     * @param invalidated 仅保留已失效记录
     * @param keyword 清单、内容或关联标识中的字面片段
     */
    record ClaimFilter(boolean confirmed, boolean invalidated, String keyword) {}

    /**
     * 同一领取重复确认使用也只计一次。
     * @param releaseItemId 清单内容项
     * @param claimed 领取记录总数，含失效记录
     * @param confirmed 有确认使用事件的领取记录数
     * @param invalidated 已失效领取记录数
     */
    record ClaimCount(UUID releaseItemId, long claimed, long confirmed, long invalidated) {}

    /** 保存名单时间，即使无人可领取也保留空快照。 */
    void startTargets(UUID workspaceId, UUID revisionId, OffsetDateTime capturedAt);
    /** 在清单开放事务内分批写入有效受众。 */
    void addTargets(UUID workspaceId, UUID revisionId, List<UUID> users);
    /** 全部应领成员落库后，在同一事务内冻结当前归属。 */
    void captureUnits(UUID workspaceId, UUID revisionId);
    /** 单位口径同时列出代表完成和全员完成，旧清单无归属信息时返回空。 */
    UnitCounts unitCounts(UUID workspaceId, UUID revisionId);
    /** 单位详情仅供有成员管理权的清单负责人按页核对。 */
    List<UnitLine> unitLines(UUID workspaceId, UUID revisionId, long offset, int limit, UnitFilter filter);
    /** 只收窄单位明细，汇总仍按开放时全部单位计算。 */
    enum UnitFilter {
        /** 全部有应领成员的单位。 */
        ALL,
        /** 尚无人领齐整包。 */
        NO_RECIPIENT,
        /** 仍有应领成员未领齐整包。 */
        INCOMPLETE,
        /** 尚无人确认使用整包。 */
        NO_CONFIRMATION,
        /** 仍有应领成员未确认使用整包。 */
        NOT_ALL_CONFIRMED
    }
    /**
     * 开放时组织归属下的进度。
     * @param capturedAt 名单冻结时刻
     * @param expected 至少有一个应领成员的单位数
     * @param complete 至少一人领齐整包的单位数
     * @param confirmed 至少一人确认整包的单位数
     * @param allComplete 全员领齐的单位数
     * @param allConfirmed 全员确认的单位数
     * @param unassigned 无单位的应领成员人数
     */
    record UnitCounts(
            OffsetDateTime capturedAt,
            long expected,
            long complete,
            long confirmed,
            long allComplete,
            long allConfirmed,
            long unassigned) {}
    /**
     * 单位下应领人员的完成情况。
     * @param unitId 开放时单位标识
     * @param name 开放时单位名称
     * @param expected 单位内应领人数
     * @param complete 已领齐人数
     * @param confirmed 已确认整包人数
     */
    record UnitLine(UUID unitId, String name, long expected, long complete, long confirmed) {}

    /** 清单修订的使用证据，不返回具体人员。
     * @param itemId 锁定的内容项标识，空表示整份清单去重汇总
     * @param title 内容项标题，汇总时为空
     * @param claimed 至少领取一次的应领人数
     * @param downloaded 至少有一次下载事件的应领人数
     * @param confirmed 至少有一次确认使用的应领人数
     */
    record Usage(UUID itemId, String title, long claimed, long downloaded, long confirmed) {}
    /** 含没有任何领取记录的清单项，按冻结成员去重。 */
    List<Usage> usage(UUID workspaceId, UUID revisionId);
    /** 以冻结成员为分母，按领取人及清单项去重统计。 */
    TargetCounts targetCounts(UUID workspaceId, UUID revisionId);
    /** 只返回未领齐成员的必要身份与缺件数，忽略开放后新增的受众。 */
    List<MissingRecipient> missingRecipients(UUID workspaceId, UUID revisionId, long offset, int limit);

    /**
     * 开放时名单的历史进度，包含已失效的事实。
     * @param capturedAt 名单冻结时刻，旧清单无快照时整个统计为空
     * @param expected 应领人数
     * @param complete 领齐所有项的人数
     * @param confirmed 所有项均已确认使用的人数
     */
    record TargetCounts(OffsetDateTime capturedAt, long expected, long complete, long confirmed) {}
    /**
     * 仅授权核对名单时返回。
     * @param userId 开放时的目标成员标识
     * @param displayName 当前展示名
     * @param missing 未领取内容项数量
     */
    record MissingRecipient(UUID userId, String displayName, long missing) {}

    /** 按当前成员可见范围统计单个清单。 */
    List<ClaimCount> claimCounts(UUID workspaceId, UUID consumerId, UUID releaseId);

    /**
     * 目录只需要本人最近的领取标识，无需载入文件与事件。
     * @param releaseItemId 已领取的清单内容项
     * @param claimId 本人领取记录
     */
    record OwnClaim(UUID releaseItemId, UUID claimId) {}

    /** 批量查询当前目录页内本人的领取标识。 */
    List<OwnClaim> ownClaims(UUID workspaceId, UUID actorId, List<UUID> releaseIds);

    /**
     * 新建领取记录。
     *
     * @param claim 待持久化的领取记录
     */
    void createClaim(Claim claim);

    /**
     * 更新领取记录状态或锁版本号。
     *
     * @param claim 待更新的领取记录
     * @return 更新后的领取记录
     */
    Claim updateClaim(Claim claim);

    /**
     * 批量使指定发布清单下所有有效领取失效，并写入失效时间与原因。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param reason 失效原因
     * @param now 失效时间
     */
    void invalidateClaims(UUID workspaceId, UUID releaseId, String reason, OffsetDateTime now);

    /**
     * 追加领取访问事件流水。
     *
     * @param event 待持久化的访问事件
     */
    void appendClaimEvent(ClaimAccessEvent event);

    /**
     * 分页查询领取记录的访问事件，按发生时间倒序返回。
     *
     * @param workspaceId 工作空间 ID
     * @param claimId 领取记录 ID
     * @param offset 跳过的记录数
     * @param limit 最多返回的记录数
     * @return 领取访问事件列表
     */
    List<ClaimAccessEvent> listClaimEvents(UUID workspaceId, UUID claimId, long offset, int limit);

    /**
     * 按工作空间和处置记录 ID 查询外部副本处置记录。
     *
     * @param workspaceId 工作空间 ID
     * @param dispositionId 外部副本处置记录 ID
     * @return 外部副本处置记录，不存在时为空
     */
    Optional<ExternalCopyDisposition> findDisposition(UUID workspaceId, UUID dispositionId);

    /**
     * 新建外部副本处置记录。
     *
     * @param disposition 待持久化的外部副本处置记录
     */
    void createDisposition(ExternalCopyDisposition disposition);

    /**
     * 分页查询指定发布清单下的外部副本处置记录。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param offset 跳过的记录数
     * @param limit 最多返回的记录数
     * @return 外部副本处置记录列表
     */
    List<ExternalCopyDisposition> listDispositions(UUID workspaceId, UUID releaseId, long offset, int limit);

    /**
     * 更新外部副本处置记录的核验状态与锁版本号。
     *
     * @param disposition 待更新的外部副本处置记录
     * @return 更新后的外部副本处置记录
     */
    ExternalCopyDisposition updateDisposition(ExternalCopyDisposition disposition);
}
