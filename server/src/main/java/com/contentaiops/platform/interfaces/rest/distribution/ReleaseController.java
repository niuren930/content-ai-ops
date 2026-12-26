package com.contentaiops.platform.interfaces.rest.distribution;

import com.contentaiops.platform.application.distribution.DistributionApplicationService;
import com.contentaiops.platform.application.distribution.ReleaseDetail;
import com.contentaiops.platform.application.distribution.ReleaseItemCommand;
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
    private final DistributionApplicationService distribution;
    private final CurrentUser user;

    public ReleaseController(DistributionApplicationService distribution, CurrentUser user) {
        this.distribution = distribution;
        this.user = user;
    }

    @GetMapping
    public ApiResponse<PageResponse<DistributionResponses.ReleaseView>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) ReleaseStatus status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                distribution.listReleases(
                        workspaceId,
                        status,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                DistributionResponses.ReleaseView::from));
    }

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

    @GetMapping("/{releaseId}")
    public ApiResponse<DistributionResponses.ReleaseView> detail(
            @PathVariable UUID workspaceId, @PathVariable UUID releaseId) {
        return release(distribution.detail(workspaceId, releaseId, user.requireId(), RequestMetadataFactory.current()));
    }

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

    @PostMapping("/{releaseId}/lock")
    public ApiResponse<DistributionResponses.ReleaseView> lock(
            @PathVariable UUID workspaceId,
            @PathVariable UUID releaseId,
            @Valid @RequestBody DistributionRequests.LockVersion body) {
        return release(distribution.lock(
                workspaceId, releaseId, body.lockVersion(), user.requireId(), RequestMetadataFactory.current()));
    }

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

    @PostMapping("/{releaseId}/open")
    public ApiResponse<DistributionResponses.ReleaseView> open(
            @PathVariable UUID workspaceId,
            @PathVariable UUID releaseId,
            @Valid @RequestBody DistributionRequests.LockVersion body) {
        return release(distribution.open(
                workspaceId, releaseId, body.lockVersion(), user.requireId(), RequestMetadataFactory.current()));
    }

    @PostMapping("/{releaseId}/close")
    public ApiResponse<DistributionResponses.ReleaseView> close(
            @PathVariable UUID workspaceId,
            @PathVariable UUID releaseId,
            @Valid @RequestBody DistributionRequests.LockVersion body) {
        return release(distribution.close(
                workspaceId, releaseId, body.lockVersion(), user.requireId(), RequestMetadataFactory.current()));
    }

    @PostMapping("/{releaseId}/invalidate")
    public ApiResponse<DistributionResponses.ReleaseView> invalidate(
            @PathVariable UUID workspaceId,
            @PathVariable UUID releaseId,
            @Valid @RequestBody DistributionRequests.Invalidate body) {
        return release(distribution.invalidateRelease(
                workspaceId,
                releaseId,
                body.lockVersion(),
                body.reason(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @GetMapping("/{releaseId}/dispositions")
    public ApiResponse<PageResponse<DistributionResponses.DispositionView>> dispositions(
            @PathVariable UUID workspaceId,
            @PathVariable UUID releaseId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                distribution.listDispositions(
                        workspaceId,
                        releaseId,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                DistributionResponses.DispositionView::from));
    }

    private ApiResponse<DistributionResponses.ReleaseView> release(ReleaseDetail detail) {
        return ApiResponse.success(DistributionResponses.ReleaseView.from(detail));
    }

    private java.util.List<ReleaseItemCommand> commands(java.util.List<DistributionRequests.Item> items) {
        return items.stream()
                .map(item -> new ReleaseItemCommand(item.assetId(), item.versionId()))
                .toList();
    }
}
