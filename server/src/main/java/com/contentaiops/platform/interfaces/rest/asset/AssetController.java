package com.contentaiops.platform.interfaces.rest.asset;

import com.contentaiops.platform.application.asset.AssetApplicationService;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.port.out.asset.AssetListFilter;
import com.contentaiops.platform.interfaces.rest.asset.dto.AssetResponse;
import com.contentaiops.platform.interfaces.rest.asset.dto.CreateAssetRequest;
import com.contentaiops.platform.interfaces.rest.asset.dto.RenameAssetRequest;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.PageResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 资产 HTTP 适配器，只负责协议转换。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/assets")
@Validated
public class AssetController {
    private final AssetApplicationService assets;
    private final CurrentUser currentUser;

    /** 创建资产接口适配器并注入资产用例与当前用户端口。 */
    public AssetController(AssetApplicationService assets, CurrentUser currentUser) {
        this.assets = assets;
        this.currentUser = currentUser;
    }

    /** 分页查询当前工作空间内的资产。 */
    @GetMapping
    public ApiResponse<PageResponse<AssetResponse>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "") @Size(max = 512, message = ErrorMessages.ASSET_TITLE_SIZE) String title,
            @RequestParam(required = false) AssetListFilter.Publication publication,
            @RequestParam(required = false) UUID folderId,
            @RequestParam(required = false) UUID teamFolderId,
            @RequestParam(defaultValue = "") @Size(max = 512) String keyword,
            @RequestParam(defaultValue = "") @Size(max = 32) String label,
            @RequestParam(defaultValue = "") @jakarta.validation.constraints.Pattern(regexp = "[A-Za-z0-9]{0,16}")
                    String extension,
            @RequestParam(required = false) AssetListFilter.View view,
            @RequestParam(defaultValue = "false") boolean unfiled,
            @RequestParam(defaultValue = "false") boolean mine,
            @RequestParam(defaultValue = "NEWEST") AssetListFilter.Sort sort,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = ErrorMessages.PAGE_CANNOT_BE_NEGATIVE) int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = ErrorMessages.SIZE_TOO_SMALL)
                    @Max(value = 100, message = ErrorMessages.SIZE_TOO_LARGE)
                    int size) {
        var actorId = currentUser.requireId();
        var library =
                teamFolderId != null || !keyword.isBlank() || !label.isBlank() || !extension.isEmpty() || view != null
                        ? new AssetListFilter.Library(
                                teamFolderId, keyword.strip(), label.strip(), extension, view, false, false)
                        : null;
        var personal = folderId != null || unfiled || mine || library != null
                ? new AssetListFilter.Personal(actorId, folderId, unfiled, mine)
                : null;
        var result = assets.list(
                workspaceId,
                new PageRequest(page, size),
                actorId,
                RequestMetadataFactory.current(),
                new AssetListFilter(title, publication, sort, personal, library));
        return ApiResponse.success(PageResponse.from(result, AssetResponse::from));
    }

    /** 在当前工作空间内创建草稿资产。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AssetResponse> create(
            @PathVariable UUID workspaceId,
            @Valid @RequestBody CreateAssetRequest request,
            @org.springframework.web.bind.annotation.RequestHeader(value = "Idempotency-Key", required = false)
                    UUID requestKey) {
        var actor = currentUser.requireId();
        var metadata = RequestMetadataFactory.current();
        return ApiResponse.success(AssetResponse.from(
                requestKey == null
                        ? assets.create(workspaceId, request.title(), actor, metadata)
                        : assets.create(workspaceId, request.title(), requestKey, actor, metadata)));
    }

    /** 使用资产当前并发版本修改草稿标题。 */
    @PutMapping("/{assetId}/title")
    public ApiResponse<AssetResponse> rename(
            @PathVariable UUID workspaceId, @PathVariable UUID assetId, @Valid @RequestBody RenameAssetRequest body) {
        return ApiResponse.success(AssetResponse.from(assets.rename(
                workspaceId,
                assetId,
                body.title(),
                body.lockVersion(),
                currentUser.requireId(),
                RequestMetadataFactory.current())));
    }

    /** 查询当前工作空间内的单个资产。 */
    @GetMapping("/{assetId}")
    public ApiResponse<AssetResponse> get(@PathVariable UUID workspaceId, @PathVariable UUID assetId) {
        return ApiResponse.success(AssetResponse.from(
                assets.get(workspaceId, assetId, currentUser.requireId(), RequestMetadataFactory.current())));
    }

    /** 兼容旧入口：直接发布已停用，须使用具有许可和独立审核证据的版本流程。 */
    @PostMapping("/{assetId}/publish")
    public ApiResponse<AssetResponse> publish(@PathVariable UUID workspaceId, @PathVariable UUID assetId) {
        return ApiResponse.success(AssetResponse.from(
                assets.publish(workspaceId, assetId, currentUser.requireId(), RequestMetadataFactory.current())));
    }

    /** 下架当前工作空间内的已发布资产。 */
    @PostMapping("/{assetId}/withdraw")
    public ApiResponse<AssetResponse> withdraw(@PathVariable UUID workspaceId, @PathVariable UUID assetId) {
        return ApiResponse.success(AssetResponse.from(
                assets.withdraw(workspaceId, assetId, currentUser.requireId(), RequestMetadataFactory.current())));
    }
}
