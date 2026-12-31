package com.contentaiops.platform.interfaces.rest.file;

import com.contentaiops.platform.application.file.FilePreviewService;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.file.dto.AssetFileResponse;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 预览只允许当前会话访问，浏览器在本地按白名单展示。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}")
@Validated
public class PreviewController {
    /** 附件权限与派生内容服务。 */
    private final FilePreviewService previews;
    /** 身份来自会话。 */
    private final CurrentUser user;

    /** 注入预览用例。 */
    public PreviewController(FilePreviewService previews, CurrentUser user) {
        this.previews = previews;
        this.user = user;
    }

    /** 当前页内容的首选附件，只返回已通过校验的元数据。 */
    @GetMapping("/library/previews")
    public ApiResponse<List<AssetFileResponse>> list(
            @PathVariable UUID workspaceId, @RequestParam @Size(min = 1, max = 100) List<@NotNull UUID> assetIds) {
        return ApiResponse.success(
                previews.covers(workspaceId, assetIds, user.requireId(), RequestMetadataFactory.current()).stream()
                        .map(AssetFileResponse::from)
                        .toList());
    }

    /** 正文和缩略图都不写入公共缓存，禁止通过地址直接内联执行。 */
    @GetMapping("/assets/{assetId}/files/{fileId}/preview")
    public ResponseEntity<InputStreamResource> preview(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @PathVariable UUID fileId,
            @RequestParam(defaultValue = "false") boolean thumbnail) {
        var data = previews.open(
                workspaceId, assetId, fileId, thumbnail, user.requireId(), RequestMetadataFactory.current());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentLength(data.length())
                .contentType(MediaType.parseMediaType(data.type()))
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment")
                .body(new InputStreamResource(data.stream()));
    }
}
