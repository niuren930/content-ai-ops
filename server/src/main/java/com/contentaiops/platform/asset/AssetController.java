package com.contentaiops.platform.asset;

import java.util.List;
import java.util.UUID;
import com.contentaiops.platform.common.api.ApiResponse;
import com.contentaiops.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/assets")
/** 提供工作空间范围内的资产查询和创建接口。 */
public class AssetController {
    private final AssetApplicationService assets;
    private final CurrentUser currentUser;

    /** 创建资产控制器并注入权限、仓储和审计服务。 */
    public AssetController(AssetApplicationService assets, CurrentUser currentUser) {
        this.assets = assets;
        this.currentUser = currentUser;
    }

    /** 返回当前工作空间的资产列表，所有查询先执行成员权限校验。 */
    @GetMapping
    public ApiResponse<List<Asset>> list(@RequestHeader("X-Workspace-Id") UUID workspaceId) {
        return ApiResponse.success(assets.list(workspaceId, currentUser.requireId()));
    }

    /** 在当前工作空间创建一条草稿资产。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Asset> create(@RequestHeader("X-Workspace-Id") UUID workspaceId,
            @Valid @RequestBody CreateAssetRequest request) {
        return ApiResponse.success(assets.create(workspaceId, request.title(), currentUser.requireId()));
    }

    /** 读取当前工作空间中的单条资产，阻止借用其他空间的资产 ID。 */
    @GetMapping("/{assetId}")
    public ApiResponse<Asset> get(@RequestHeader("X-Workspace-Id") UUID workspaceId, @PathVariable UUID assetId) {
        return ApiResponse.success(assets.get(workspaceId, assetId, currentUser.requireId()));
    }

    /** 资产创建请求，只接受展示标题。 */
    public record CreateAssetRequest(@NotBlank @Size(max = 512) String title) {
    }
}

