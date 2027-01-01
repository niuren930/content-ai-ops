package com.contentaiops.platform.interfaces.rest.asset;

import com.contentaiops.platform.application.asset.AssetVersionApplicationService;
import com.contentaiops.platform.application.extension.IndustryQuality.History;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.asset.VersionDecision;
import com.contentaiops.platform.interfaces.rest.asset.dto.*;
import com.contentaiops.platform.interfaces.rest.common.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 资产版本 HTTP 适配器，负责版本查询、送审、审核、许可核验、发布、撤回与下载的协议转换。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/assets/{assetId}/versions")
@Validated
public class AssetVersionController {
    private final AssetVersionApplicationService versions;
    private final CurrentUser user;

    /** 创建版本接口适配器并注入版本用例与当前用户端口。 */
    public AssetVersionController(AssetVersionApplicationService versions, CurrentUser user) {
        this.versions = versions;
        this.user = user;
    }

    /** 分页查询指定资产的版本列表。 */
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

    /** 直接读取指定版本，避免为定位早期稿件遍历历史列表。 */
    @GetMapping("/{versionId}")
    public ApiResponse<AssetVersionResponse> detail(
            @PathVariable UUID workspaceId, @PathVariable UUID assetId, @PathVariable UUID versionId) {
        return result(
                versions.detail(workspaceId, assetId, versionId, user.requireId(), RequestMetadataFactory.current()));
    }

    /** 在原版本读权限内查询已提交的专业检查记录。 */
    @GetMapping("/{versionId}/quality-checks")
    public ResponseEntity<ApiResponse<List<History>>> checks(
            @PathVariable UUID workspaceId, @PathVariable UUID assetId, @PathVariable UUID versionId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(versions.qualityHistory(
                        workspaceId, assetId, versionId, user.requireId(), RequestMetadataFactory.current())));
    }

    /** 创建资产版本，要求通过 Idempotency-Key 请求头提供幂等键。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AssetVersionResponse> create(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @RequestHeader("Idempotency-Key") UUID requestKey,
            @Valid @RequestBody VersionRequests.Create body) {
        // 将幂等键与请求体转换为版本创建用例参数
        return result(versions.create(
                workspaceId,
                assetId,
                requestKey,
                body.previousVersionId(),
                body.content(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    /** 分页查询可指派的审核人候选列表。 */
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

    /** 将指定版本送交审核人。 */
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

    /** 审核人提交版本审核结果（通过或要求修改）。 */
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

    /** 核验或撤销指定版本的许可状态。 */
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

    /** 发布指定版本并设为资产当前版本。 */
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

    /** 撤回指定版本并记录撤回原因。 */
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

    /** 分页查询指定版本的处理决定记录。 */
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

    /** 以附件形式下载版本关联文件，并设置安全的响应头。 */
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
        // 强制以附件下载并按 UTF-8 编码原始文件名，同时禁止浏览器 MIME 嗅探
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(downloaded.file().originalName(), StandardCharsets.UTF_8)
                .build());
        headers.set("X-Content-Type-Options", "nosniff");
        return new ResponseEntity<>(new InputStreamResource(downloaded.content()), headers, HttpStatus.OK);
    }

    /** 将领域版本对象包装为统一成功响应。 */
    private ApiResponse<AssetVersionResponse> result(com.contentaiops.platform.domain.asset.AssetVersion version) {
        return ApiResponse.success(AssetVersionResponse.from(version));
    }
}
