package com.contentaiops.platform.interfaces.rest.asset;

import com.contentaiops.platform.application.asset.AssetVersionApplicationService;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.asset.VersionDecision;
import com.contentaiops.platform.interfaces.rest.asset.dto.*;
import com.contentaiops.platform.interfaces.rest.common.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/assets/{assetId}/versions")
@Validated
public class AssetVersionController {
    private final AssetVersionApplicationService versions;
    private final CurrentUser user;

    public AssetVersionController(AssetVersionApplicationService versions, CurrentUser user) {
        this.versions = versions;
        this.user = user;
    }

    @GetMapping
    public ApiResponse<PageResponse<AssetVersionResponse>> list(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                versions.list(
                        workspaceId,
                        assetId,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                AssetVersionResponse::from));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AssetVersionResponse> create(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @RequestHeader("Idempotency-Key") UUID requestKey,
            @Valid @RequestBody VersionRequests.Create body) {
        return result(versions.create(
                workspaceId,
                assetId,
                requestKey,
                body.previousVersionId(),
                body.content(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @GetMapping("/reviewers")
    public ApiResponse<PageResponse<com.contentaiops.platform.domain.workspace.UserReviewer>> reviewers(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "100") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                versions.reviewers(
                        workspaceId,
                        assetId,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                value -> value));
    }

    @PostMapping("/{versionId}/submit")
    public ApiResponse<AssetVersionResponse> submit(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @PathVariable UUID versionId,
            @Valid @RequestBody VersionRequests.Submit body) {
        return result(versions.submit(
                workspaceId,
                assetId,
                versionId,
                body.lockVersion(),
                body.reviewerId(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @PostMapping("/{versionId}/review")
    public ApiResponse<AssetVersionResponse> review(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @PathVariable UUID versionId,
            @Valid @RequestBody VersionRequests.Review body) {
        return result(versions.review(
                workspaceId,
                assetId,
                versionId,
                body.lockVersion(),
                body.approved(),
                body.reason(),
                body.checks(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @PostMapping("/{versionId}/license")
    public ApiResponse<AssetVersionResponse> license(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @PathVariable UUID versionId,
            @Valid @RequestBody VersionRequests.VerifyLicense body) {
        return result(versions.verifyLicense(
                workspaceId,
                assetId,
                versionId,
                body.lockVersion(),
                body.decision(),
                body.reason(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @PostMapping("/{versionId}/publish")
    public ApiResponse<AssetVersionResponse> publish(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @PathVariable UUID versionId,
            @Valid @RequestBody VersionRequests.Publish body) {
        return result(versions.publish(
                workspaceId,
                assetId,
                versionId,
                body.lockVersion(),
                body.scope(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @PostMapping("/{versionId}/withdraw")
    public ApiResponse<AssetVersionResponse> withdraw(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @PathVariable UUID versionId,
            @Valid @RequestBody VersionRequests.Revision body) {
        return result(versions.withdraw(
                workspaceId,
                assetId,
                versionId,
                body.lockVersion(),
                body.reason(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @GetMapping("/{versionId}/decisions")
    public ApiResponse<PageResponse<VersionDecision>> decisions(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @PathVariable UUID versionId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                versions.decisions(
                        workspaceId,
                        assetId,
                        versionId,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                value -> value));
    }

    @GetMapping("/{versionId}/files/{fileId}/content")
    public ResponseEntity<InputStreamResource> download(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @PathVariable UUID versionId,
            @PathVariable UUID fileId) {
        var downloaded = versions.download(
                workspaceId, assetId, versionId, fileId, user.requireId(), RequestMetadataFactory.current());
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(downloaded.file().mimeType()));
        headers.setContentLength(downloaded.file().sizeBytes());
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(downloaded.file().originalName(), StandardCharsets.UTF_8)
                .build());
        headers.set("X-Content-Type-Options", "nosniff");
        return new ResponseEntity<>(new InputStreamResource(downloaded.content()), headers, HttpStatus.OK);
    }

    private ApiResponse<AssetVersionResponse> result(com.contentaiops.platform.domain.asset.AssetVersion version) {
        return ApiResponse.success(AssetVersionResponse.from(version));
    }
}
