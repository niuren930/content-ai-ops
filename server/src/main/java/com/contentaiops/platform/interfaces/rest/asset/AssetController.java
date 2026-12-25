package com.contentaiops.platform.interfaces.rest.asset;

import com.contentaiops.platform.application.asset.AssetApplicationService;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.common.api.ApiResponse;
import com.contentaiops.platform.interfaces.rest.asset.dto.AssetResponse;
import com.contentaiops.platform.interfaces.rest.asset.dto.CreateAssetRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 资产 HTTP 适配器，只负责协议转换。 */
@RestController
@RequestMapping("/api/v1/assets")
public class AssetController {
    private final AssetApplicationService assets;
    private final CurrentUser currentUser;

    public AssetController(AssetApplicationService assets, CurrentUser currentUser) {
        this.assets = assets;
        this.currentUser = currentUser;
    }

    @GetMapping
    public ApiResponse<List<AssetResponse>> list(@RequestHeader("X-Workspace-Id") UUID workspaceId) {
        return ApiResponse.success(assets.list(workspaceId, currentUser.requireId()).stream()
                .map(AssetResponse::from)
                .toList());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AssetResponse> create(
            @RequestHeader("X-Workspace-Id") UUID workspaceId, @Valid @RequestBody CreateAssetRequest request) {
        return ApiResponse.success(
                AssetResponse.from(assets.create(workspaceId, request.title(), currentUser.requireId())));
    }

    @GetMapping("/{assetId}")
    public ApiResponse<AssetResponse> get(
            @RequestHeader("X-Workspace-Id") UUID workspaceId, @PathVariable UUID assetId) {
        return ApiResponse.success(AssetResponse.from(assets.get(workspaceId, assetId, currentUser.requireId())));
    }

    @PostMapping("/{assetId}/publish")
    public ApiResponse<AssetResponse> publish(
            @RequestHeader("X-Workspace-Id") UUID workspaceId, @PathVariable UUID assetId) {
        return ApiResponse.success(AssetResponse.from(assets.publish(workspaceId, assetId, currentUser.requireId())));
    }

    @PostMapping("/{assetId}/withdraw")
    public ApiResponse<AssetResponse> withdraw(
            @RequestHeader("X-Workspace-Id") UUID workspaceId, @PathVariable UUID assetId) {
        return ApiResponse.success(AssetResponse.from(assets.withdraw(workspaceId, assetId, currentUser.requireId())));
    }
}
