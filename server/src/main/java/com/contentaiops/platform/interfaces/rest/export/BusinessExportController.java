package com.contentaiops.platform.interfaces.rest.export;

import com.contentaiops.platform.application.export.BusinessExportApplicationService;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.export.dto.ExportResponse;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 当前权限范围内的基础业务导出摘要 REST 适配器。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/exports")
public class BusinessExportController {
    private final BusinessExportApplicationService exports;
    private final CurrentUser user;

    /** 创建导出接口适配器并注入导出用例与当前用户端口。 */
    public BusinessExportController(BusinessExportApplicationService exports, CurrentUser user) {
        this.exports = exports;
        this.user = user;
    }

    /** 获取按当前权限裁剪的基础业务导出摘要。 */
    @GetMapping("/business")
    public ApiResponse<ExportResponse> business(@PathVariable UUID workspaceId) {
        return ApiResponse.success(
                ExportResponse.from(exports.preview(workspaceId, user.requireId(), RequestMetadataFactory.current())));
    }
}
