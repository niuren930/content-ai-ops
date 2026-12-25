package com.contentaiops.platform.interfaces.rest.asset;

import com.contentaiops.platform.application.asset.AssetApplicationService;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.interfaces.rest.asset.dto.AssetResponse;
import com.contentaiops.platform.interfaces.rest.asset.dto.CreateAssetRequest;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.PageResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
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

    public AssetController(AssetApplicationService assets, CurrentUser currentUser) {
        this.assets = assets;
        this.currentUser = currentUser;
    }

    @GetMapping
    public ApiResponse<PageResponse<AssetResponse>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        var result = assets.list(
                workspaceId, new PageRequest(page, size), currentUser.requireId(), RequestMetadataFactory.current());
        return ApiResponse.success(PageResponse.from(result, AssetResponse::from));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AssetResponse> create(
            @PathVariable UUID workspaceId, @Valid @RequestBody CreateAssetRequest request) {
        return ApiResponse.success(AssetResponse.from(assets.create(
                workspaceId, request.title(), currentUser.requireId(), RequestMetadataFactory.current())));
    }

    @GetMapping("/{assetId}")
    public ApiResponse<AssetResponse> get(@PathVariable UUID workspaceId, @PathVariable UUID assetId) {
        return ApiResponse.success(AssetResponse.from(
                assets.get(workspaceId, assetId, currentUser.requireId(), RequestMetadataFactory.current())));
    }

    @PostMapping("/{assetId}/publish")
    public ApiResponse<AssetResponse> publish(@PathVariable UUID workspaceId, @PathVariable UUID assetId) {
        return ApiResponse.success(AssetResponse.from(
                assets.publish(workspaceId, assetId, currentUser.requireId(), RequestMetadataFactory.current())));
    }

    @PostMapping("/{assetId}/withdraw")
    public ApiResponse<AssetResponse> withdraw(@PathVariable UUID workspaceId, @PathVariable UUID assetId) {
        return ApiResponse.success(AssetResponse.from(
                assets.withdraw(workspaceId, assetId, currentUser.requireId(), RequestMetadataFactory.current())));
    }
}
