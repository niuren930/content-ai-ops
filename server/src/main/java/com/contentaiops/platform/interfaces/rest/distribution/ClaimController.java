package com.contentaiops.platform.interfaces.rest.distribution;

import com.contentaiops.platform.application.distribution.DistributionApplicationService;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.PageResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.distribution.dto.DistributionRequests;
import com.contentaiops.platform.interfaces.rest.distribution.dto.DistributionResponses;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.nio.charset.StandardCharsets;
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
    private final DistributionApplicationService distribution;
    private final CurrentUser user;

    public ClaimController(DistributionApplicationService distribution, CurrentUser user) {
        this.distribution = distribution;
        this.user = user;
    }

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

    @GetMapping("/claims")
    public ApiResponse<PageResponse<DistributionResponses.ClaimView>> claims(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) UUID releaseId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                distribution.listClaims(
                        workspaceId,
                        releaseId,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                DistributionResponses.ClaimView::from));
    }

    @GetMapping("/claims/{claimId}")
    public ApiResponse<DistributionResponses.ClaimView> claimDetail(
            @PathVariable UUID workspaceId, @PathVariable UUID claimId) {
        return ApiResponse.success(DistributionResponses.ClaimView.from(
                distribution.claimDetail(workspaceId, claimId, user.requireId(), RequestMetadataFactory.current())));
    }

    @PostMapping("/claims/{claimId}/view")
    public ApiResponse<DistributionResponses.ClaimView> recordView(
            @PathVariable UUID workspaceId, @PathVariable UUID claimId) {
        return ApiResponse.success(DistributionResponses.ClaimView.from(
                distribution.recordView(workspaceId, claimId, user.requireId(), RequestMetadataFactory.current())));
    }

    @PostMapping("/claims/{claimId}/confirm-use")
    public ApiResponse<DistributionResponses.ClaimView> confirmUse(
            @PathVariable UUID workspaceId,
            @PathVariable UUID claimId,
            @Valid @RequestBody DistributionRequests.ConfirmUse body) {
        return ApiResponse.success(DistributionResponses.ClaimView.from(distribution.confirmUse(
                workspaceId, claimId, body.note(), user.requireId(), RequestMetadataFactory.current())));
    }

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

    @GetMapping("/claims/{claimId}/files/{fileId}/content")
    public ResponseEntity<InputStreamResource> download(
            @PathVariable UUID workspaceId, @PathVariable UUID claimId, @PathVariable UUID fileId) {
        var downloaded = distribution.downloadClaimFile(
                workspaceId, claimId, fileId, user.requireId(), RequestMetadataFactory.current());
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
