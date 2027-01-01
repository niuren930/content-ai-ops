package com.contentaiops.platform.interfaces.rest.asset;

import com.contentaiops.platform.application.asset.MetadataAdviceService;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.interfaces.rest.common.*;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** 只能从已选定的具体版本附件发起辅助整理，禁止浏览器提交模型输入和运行配置。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/assets/{assetId}/versions/{versionId}/files/{fileId}")
public class MetadataAdviceController {
    /** 获取当前登录人。 */
    private final CurrentUser user;
    /** 复核当前权限并生成候选。 */
    private final MetadataAdviceService service;
    /** 仅依赖应用用例和身份端口。 */
    public MetadataAdviceController(CurrentUser user, MetadataAdviceService service) {
        this.user = user;
        this.service = service;
    }
    /** 允许调用者核对原文位置，不发放临时文件地址，不缓存响应。 */
    @PostMapping("/metadata-suggestions")
    public ResponseEntity<ApiResponse<MetadataAdviceService.Response>> suggest(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @PathVariable UUID versionId,
            @PathVariable UUID fileId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(service.suggest(
                        workspaceId, assetId, versionId, fileId, user.requireId(), RequestMetadataFactory.current())));
    }
}
