package com.contentaiops.platform.interfaces.rest.distribution;

import com.contentaiops.platform.application.distribution.ReleaseApplicationService;
import com.contentaiops.platform.application.distribution.ReleaseDetail;
import com.contentaiops.platform.application.distribution.ReleaseInvalidationService;
import com.contentaiops.platform.application.distribution.ReleaseItemCommand;
import com.contentaiops.platform.application.distribution.ReleaseQueryService;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.distribution.ReleaseStatus;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.PageResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.distribution.dto.DistributionRequests;
import com.contentaiops.platform.interfaces.rest.distribution.dto.DistributionResponses;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 发布清单、人工渠道回执、开放关闭和撤回 REST 适配器。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/releases")
@Validated
public class ReleaseController {
    private final ReleaseApplicationService distribution;
    private final ReleaseQueryService queries;
    private final ReleaseInvalidationService invalidations;
    private final CurrentUser user;

    /**
     * 构造发布清单 REST 适配器，注入发布应用服务和当前用户上下文。
     *
     * @param distribution 清单写入应用服务
     * @param queries 清单读取服务
     * @param invalidations 清单撤回服务
     * @param user 当前登录用户提供者
     */
    public ReleaseController(
            ReleaseApplicationService distribution,
            ReleaseQueryService queries,
            ReleaseInvalidationService invalidations,
            CurrentUser user) {
        this.distribution = distribution;
        this.queries = queries;
        this.invalidations = invalidations;
        this.user = user;
    }

    /**
     * 分页查询工作空间下的发布清单，可按发布状态筛选。
     *
     * @param workspaceId 工作空间 ID
     * @param status 发布清单状态筛选条件，为空时返回全部状态
     * @param page 页码，从 0 开始
     * @param size 每页数量，取值 1 至 100
     * @return 发布清单分页响应
     */
    @GetMapping
    public ApiResponse<PageResponse<DistributionResponses.ReleaseView>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) ReleaseStatus status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                queries.listReleases(
                        workspaceId,
                        status,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                DistributionResponses.ReleaseView::from));
    }

    /**
     * 根据内容准备计划创建发布清单初始修订，通过请求头幂等键防止重复创建。
     *
     * @param workspaceId 工作空间 ID
     * @param requestKey 幂等键请求头，标识同一创建请求
     * @param body 发布清单创建请求体
     * @return 新建或幂等命中的发布清单详情
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<DistributionResponses.ReleaseView> create(
            @PathVariable UUID workspaceId,
            @RequestHeader("Idempotency-Key") UUID requestKey,
            @Valid @RequestBody DistributionRequests.Create body) {
        return release(distribution.create(
                workspaceId,
                body.planId(),
                body.title(),
                commands(body.items()),
                body.openFrom(),
                body.openUntil(),
                body.timezone(),
                body.note(),
                requestKey,
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    /**
     * 查询单个发布清单的完整详情。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @return 发布清单详情响应
     */
    @GetMapping("/{releaseId}")
    public ApiResponse<DistributionResponses.ReleaseView> detail(
            @PathVariable UUID workspaceId, @PathVariable UUID releaseId) {
        return release(queries.detail(workspaceId, releaseId, user.requireId(), RequestMetadataFactory.current()));
    }

    /**
     * 为草稿发布清单追加新修订。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param body 修订请求体，包含乐观锁版本号及修订内容
     * @return 修订后的发布清单详情响应
     */
    @PostMapping("/{releaseId}/revisions")
    public ApiResponse<DistributionResponses.ReleaseView> revise(
            @PathVariable UUID workspaceId,
            @PathVariable UUID releaseId,
            @Valid @RequestBody DistributionRequests.Revise body) {
        return release(distribution.revise(
                workspaceId,
                releaseId,
                body.lockVersion(),
                body.title(),
                commands(body.items()),
                body.openFrom(),
                body.openUntil(),
                body.timezone(),
                body.note(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    /**
     * 锁定发布清单，锁定后清单不可再修订。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param body 请求体，携带发布清单乐观锁版本号
     * @return 锁定后的发布清单详情响应
     */
    @PostMapping("/{releaseId}/lock")
    public ApiResponse<DistributionResponses.ReleaseView> lock(
            @PathVariable UUID workspaceId,
            @PathVariable UUID releaseId,
            @Valid @RequestBody DistributionRequests.LockVersion body) {
        return release(distribution.lock(
                workspaceId, releaseId, body.lockVersion(), user.requireId(), RequestMetadataFactory.current()));
    }

    /**
     * 为已锁定发布清单的内容项录入人工渠道核验回执，通过请求头幂等键防止重复录入。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param requestKey 幂等键请求头
     * @param body 渠道回执请求体
     * @return 新建或幂等命中的渠道回执响应
     */
    @PostMapping("/{releaseId}/receipts")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<DistributionResponses.ReceiptView> recordReceipt(
            @PathVariable UUID workspaceId,
            @PathVariable UUID releaseId,
            @RequestHeader("Idempotency-Key") UUID requestKey,
            @Valid @RequestBody DistributionRequests.Receipt body) {
        return ApiResponse.success(DistributionResponses.ReceiptView.from(distribution.recordReceipt(
                workspaceId,
                releaseId,
                body.releaseItemId(),
                body.targetIdentity(),
                body.entryUrl(),
                body.evidence(),
                body.receiptStatus(),
                body.note(),
                requestKey,
                user.requireId(),
                RequestMetadataFactory.current())));
    }

    /**
     * 开放已锁定发布清单，开放前校验时间窗口、回执和版本资格。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param body 请求体，携带发布清单乐观锁版本号
     * @return 开放后的发布清单详情响应
     */
    @PostMapping("/{releaseId}/open")
    public ApiResponse<DistributionResponses.ReleaseView> open(
            @PathVariable UUID workspaceId,
            @PathVariable UUID releaseId,
            @Valid @RequestBody DistributionRequests.LockVersion body) {
        return release(distribution.open(
                workspaceId, releaseId, body.lockVersion(), user.requireId(), RequestMetadataFactory.current()));
    }

    /**
     * 关闭已开放的发布清单，关闭后不能继续新增领取。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param body 请求体，携带发布清单乐观锁版本号
     * @return 关闭后的发布清单详情响应
     */
    @PostMapping("/{releaseId}/close")
    public ApiResponse<DistributionResponses.ReleaseView> close(
            @PathVariable UUID workspaceId,
            @PathVariable UUID releaseId,
            @Valid @RequestBody DistributionRequests.LockVersion body) {
        return release(distribution.close(
                workspaceId, releaseId, body.lockVersion(), user.requireId(), RequestMetadataFactory.current()));
    }

    /**
     * 撤回发布清单，联动失效领取并生成外部副本待处置记录。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param body 撤回请求体，包含乐观锁版本号与撤回原因
     * @return 撤回后的发布清单详情响应
     */
    @PostMapping("/{releaseId}/invalidate")
    public ApiResponse<DistributionResponses.ReleaseView> invalidate(
            @PathVariable UUID workspaceId,
            @PathVariable UUID releaseId,
            @Valid @RequestBody DistributionRequests.Invalidate body) {
        return release(invalidations.invalidateRelease(
                workspaceId,
                releaseId,
                body.lockVersion(),
                body.reason(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    /**
     * 分页查询某发布清单撤回后生成的外部副本处置记录。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param page 页码，从 0 开始
     * @param size 每页数量，取值 1 至 100
     * @return 外部副本处置记录分页响应
     */
    @GetMapping("/{releaseId}/dispositions")
    public ApiResponse<PageResponse<DistributionResponses.DispositionView>> dispositions(
            @PathVariable UUID workspaceId,
            @PathVariable UUID releaseId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                queries.listDispositions(
                        workspaceId,
                        releaseId,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                DistributionResponses.DispositionView::from));
    }

    /**
     * 将发布清单详情包装为统一成功响应，并映射为 REST 响应模型。
     *
     * @param detail 发布清单详情
     * @return 统一成功响应
     */
    private ApiResponse<DistributionResponses.ReleaseView> release(ReleaseDetail detail) {
        return ApiResponse.success(DistributionResponses.ReleaseView.from(detail));
    }

    /**
     * 将请求体中的资产版本项转换为应用层的发布清单内容项命令。
     *
     * @param items 请求体内容项列表
     * @return 发布清单内容项命令列表
     */
    private java.util.List<ReleaseItemCommand> commands(java.util.List<DistributionRequests.Item> items) {
        return items.stream()
                .map(item -> new ReleaseItemCommand(item.assetId(), item.versionId()))
                .toList();
    }
}
