package com.contentaiops.platform.interfaces.rest.distribution;

import com.contentaiops.platform.application.distribution.ClaimApplicationService;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.port.out.distribution.DistributionRepository.UnitFilter;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.PageResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.distribution.dto.DistributionRequests;
import com.contentaiops.platform.interfaces.rest.distribution.dto.DistributionResponses;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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

/** 开放清单目录、受控领取、查看、下载和确认使用 REST 适配器。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}")
@Validated
public class ClaimController {
    private final ClaimApplicationService distribution;
    private final CurrentUser user;

    /**
     * 构造受控领取 REST 适配器，注入发布应用服务和当前用户上下文。
     *
     * @param distribution 受控领取应用服务
     * @param user 当前登录用户提供者
     */
    public ClaimController(ClaimApplicationService distribution, CurrentUser user) {
        this.distribution = distribution;
        this.user = user;
    }

    /**
     * 分页查询当前成员受众组可见的开放发布清单目录。
     *
     * @param workspaceId 工作空间 ID
     * @param page 页码，从 0 开始
     * @param size 每页数量，取值 1 至 100
     * @return 开放清单目录分页响应
     */
    @GetMapping("/claim-catalog")
    public ApiResponse<PageResponse<DistributionResponses.CatalogView>> catalog(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                distribution.availableReleases(
                        workspaceId, new PageRequest(page, size), user.requireId(), RequestMetadataFactory.current()),
                DistributionResponses.CatalogView::from));
    }

    /**
     * 在开放领取窗口内领取指定发布清单内容项，通过请求头幂等键防止重复领取。
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID
     * @param itemId 发布清单内容项 ID
     * @param requestKey 幂等键请求头
     * @return 领取详情响应
     */
    @PostMapping("/releases/{releaseId}/items/{itemId}/claims")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<DistributionResponses.ClaimView> claim(
            @PathVariable UUID workspaceId,
            @PathVariable UUID releaseId,
            @PathVariable UUID itemId,
            @RequestHeader("Idempotency-Key") UUID requestKey) {
        return ApiResponse.success(DistributionResponses.ClaimView.from(distribution.claim(
                workspaceId, releaseId, itemId, requestKey, user.requireId(), RequestMetadataFactory.current())));
    }

    /** 按开放时的单位归属核对整包领取与使用，明细另需成员管理权。 */
    @GetMapping("/claims/unit-targets")
    public ApiResponse<ClaimApplicationService.UnitProgress> unitTargets(
            @PathVariable UUID workspaceId,
            @RequestParam UUID releaseId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "ALL") UnitFilter filter) {
        return ApiResponse.success(distribution.unitProgress(
                workspaceId,
                releaseId,
                new PageRequest(page, size),
                user.requireId(),
                RequestMetadataFactory.current(),
                filter));
    }

    /** 按开放时的应领成员核对整包完成进度，人员列表仅成员管理员可见。 */
    @GetMapping("/claims/targets")
    public ApiResponse<DistributionResponses.TargetProgress> targets(
            @PathVariable UUID workspaceId,
            @RequestParam UUID releaseId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(DistributionResponses.TargetProgress.from(distribution.targetProgress(
                workspaceId,
                releaseId,
                new PageRequest(page, size),
                user.requireId(),
                RequestMetadataFactory.current())));
    }

    /** 仅授权的清单负责人可按应领名单查看使用率与未确认的内容项。 */
    @GetMapping("/claims/usage")
    public ResponseEntity<ApiResponse<ClaimApplicationService.UsageReport>> usage(
            @PathVariable UUID workspaceId, @RequestParam UUID releaseId) {
        return ResponseEntity.ok()
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .body(ApiResponse.success(distribution.usage(
                        workspaceId, releaseId, user.requireId(), RequestMetadataFactory.current())));
    }

    /** 以领取记录为单位按清单内容项汇总，已确认与已失效可以重叠。 */
    @GetMapping("/claims/report")
    public ApiResponse<List<DistributionResponses.ClaimCount>> claimReport(
            @PathVariable UUID workspaceId, @RequestParam UUID releaseId) {
        return ApiResponse.success(
                distribution
                        .claimCounts(workspaceId, releaseId, user.requireId(), RequestMetadataFactory.current())
                        .stream()
                        .map(row -> new DistributionResponses.ClaimCount(
                                row.releaseItemId(), row.claimed(), row.confirmed(), row.invalidated()))
                        .toList());
    }

    /**
     * 分页查询领取记录，可按发布清单筛选；普通消费者仅能看到本人领取。
     * @param mine 仅限本人
     * @param confirmed 仅限已确认使用
     * @param invalidated 仅限已失效
     * @param keyword 领取关联标识或标题
     *
     * @param workspaceId 工作空间 ID
     * @param releaseId 发布清单 ID 筛选条件，可为空
     * @param page 页码，从 0 开始
     * @param size 每页数量，取值 1 至 100
     * @return 领取记录分页响应
     */
    @GetMapping("/claims")
    public ApiResponse<PageResponse<DistributionResponses.ClaimView>> claims(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) UUID releaseId,
            @RequestParam(defaultValue = "false") boolean mine,
            @RequestParam(defaultValue = "false") boolean confirmed,
            @RequestParam(defaultValue = "false") boolean invalidated,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                distribution.listClaims(
                        workspaceId,
                        releaseId,
                        mine,
                        confirmed,
                        invalidated,
                        keyword,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                DistributionResponses.ClaimView::from));
    }

    /**
     * 查询单个领取记录详情及最近访问事件。
     *
     * @param workspaceId 工作空间 ID
     * @param claimId 领取记录 ID
     * @return 领取详情响应
     */
    @GetMapping("/claims/{claimId}")
    public ApiResponse<DistributionResponses.ClaimView> claimDetail(
            @PathVariable UUID workspaceId, @PathVariable UUID claimId) {
        return ApiResponse.success(DistributionResponses.ClaimView.from(
                distribution.claimDetail(workspaceId, claimId, user.requireId(), RequestMetadataFactory.current())));
    }

    /**
     * 记录领取人查看领取内容详情的访问事件。
     *
     * @param workspaceId 工作空间 ID
     * @param claimId 领取记录 ID
     * @return 领取详情响应
     */
    @PostMapping("/claims/{claimId}/view")
    public ApiResponse<DistributionResponses.ClaimView> recordView(
            @PathVariable UUID workspaceId, @PathVariable UUID claimId) {
        return ApiResponse.success(DistributionResponses.ClaimView.from(
                distribution.recordView(workspaceId, claimId, user.requireId(), RequestMetadataFactory.current())));
    }

    /**
     * 由领取人确认已使用领取内容并记录确认事件。
     *
     * @param workspaceId 工作空间 ID
     * @param claimId 领取记录 ID
     * @param body 使用确认请求体，可附带使用说明
     * @return 领取详情响应
     */
    @PostMapping("/claims/{claimId}/confirm-use")
    public ApiResponse<DistributionResponses.ClaimView> confirmUse(
            @PathVariable UUID workspaceId,
            @PathVariable UUID claimId,
            @Valid @RequestBody DistributionRequests.ConfirmUse body) {
        return ApiResponse.success(DistributionResponses.ClaimView.from(distribution.confirmUse(
                workspaceId, claimId, body.note(), user.requireId(), RequestMetadataFactory.current())));
    }

    /**
     * 分页查询指定领取记录的访问事件流水。
     *
     * @param workspaceId 工作空间 ID
     * @param claimId 领取记录 ID
     * @param page 页码，从 0 开始
     * @param size 每页数量，取值 1 至 100
     * @return 领取访问事件分页响应
     */
    @GetMapping("/claims/{claimId}/events")
    public ApiResponse<PageResponse<DistributionResponses.ClaimEventView>> events(
            @PathVariable UUID workspaceId,
            @PathVariable UUID claimId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                distribution.claimEvents(
                        workspaceId,
                        claimId,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                DistributionResponses.ClaimEventView::from));
    }

    /**
     * 下载领取内容对应的文件流，以附件形式返回并设置内容类型与长度。
     *
     * @param workspaceId 工作空间 ID
     * @param claimId 领取记录 ID
     * @param fileId 领取版本包含的文件 ID
     * @return 文件内容流响应
     */
    @GetMapping("/claims/{claimId}/files/{fileId}/content")
    public ResponseEntity<InputStreamResource> download(
            @PathVariable UUID workspaceId, @PathVariable UUID claimId, @PathVariable UUID fileId) {
        var downloaded = distribution.downloadClaimFile(
                workspaceId, claimId, fileId, user.requireId(), RequestMetadataFactory.current());
        // 通过响应头声明文件类型、长度、UTF-8 下载文件名，并禁止浏览器进行 MIME 嗅探
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(downloaded.file().mimeType()));
        headers.setContentLength(downloaded.file().sizeBytes());
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(downloaded.file().originalName(), StandardCharsets.UTF_8)
                .build());
        headers.set("X-Content-Type-Options", "nosniff");
        return new ResponseEntity<>(new InputStreamResource(downloaded.content()), headers, HttpStatus.OK);
    }
}
