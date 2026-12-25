package com.contentaiops.platform.asset;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import com.contentaiops.platform.audit.AuditService;
import com.contentaiops.platform.security.CurrentUser;
import com.contentaiops.platform.workspace.WorkspaceAccessService;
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
    private final AssetRepository assets;
    private final WorkspaceAccessService access;
    private final CurrentUser currentUser;
    private final AuditService audit;

    /** 创建资产控制器并注入权限、仓储和审计服务。 */
    public AssetController(AssetRepository assets, WorkspaceAccessService access, CurrentUser currentUser, AuditService audit) {
        this.assets = assets;
        this.access = access;
        this.currentUser = currentUser;
        this.audit = audit;
    }

    /** 返回当前工作空间的资产列表，所有查询先执行成员权限校验。 */
    @GetMapping
    public List<Asset> list(@RequestHeader("X-Workspace-Id") UUID workspaceId) {
        UUID userId = currentUser.requireId();
        access.require(workspaceId, userId, Set.of("OWNER", "ADMIN", "OPERATOR", "PRODUCER", "REVIEWER", "VIEWER"));
        audit.record(workspaceId, userId, userId.toString(), "ASSET_LIST", "Asset", null, "SUCCESS");
        return assets.findByWorkspace(workspaceId);
    }

    /** 在当前工作空间创建一条草稿资产。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Asset create(@RequestHeader("X-Workspace-Id") UUID workspaceId, @Valid @RequestBody CreateAssetRequest request) {
        UUID userId = currentUser.requireId();
        access.require(workspaceId, userId, Set.of("OWNER", "ADMIN", "OPERATOR"));
        Asset asset = assets.create(workspaceId, request.title().trim(), userId);
        audit.record(workspaceId, userId, userId.toString(), "ASSET_CREATE", "Asset", asset.id(), "SUCCESS");
        return asset;
    }

    /** 读取当前工作空间中的单条资产，阻止借用其他空间的资产 ID。 */
    @GetMapping("/{assetId}")
    public Asset get(@RequestHeader("X-Workspace-Id") UUID workspaceId, @PathVariable UUID assetId) {
        UUID userId = currentUser.requireId();
        access.require(workspaceId, userId, Set.of("OWNER", "ADMIN", "OPERATOR", "PRODUCER", "REVIEWER", "VIEWER"));
        Asset asset = assets.findById(workspaceId, assetId).orElseThrow(() ->
                new com.contentaiops.platform.common.ApiExceptions.NotFound("Asset not found"));
        audit.record(workspaceId, userId, userId.toString(), "ASSET_READ", "Asset", asset.id(), "SUCCESS");
        return asset;
    }

    /** 资产创建请求，只接受展示标题。 */
    public record CreateAssetRequest(@NotBlank @Size(max = 512) String title) {
    }
}

