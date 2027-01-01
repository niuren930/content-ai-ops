package com.contentaiops.platform.interfaces.rest.workorder;

import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.port.out.workorder.ProductionFacts;
import com.contentaiops.platform.application.workorder.ProductionService;
import com.contentaiops.platform.domain.insights.MetricPeriod;
import com.contentaiops.platform.interfaces.rest.common.*;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** 制作与审核统计入口，日期、条件和权限由服务端核验。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/work-orders")
public class ProductionController {
    /** 请求会话主体。 */
    private final CurrentUser user;
    /** 复用同一范围计算明细与汇总。 */
    private final ProductionService service;
    /** 只接收固定查询工具。 */
    public ProductionController(CurrentUser user, ProductionService service) {
        this.user = user;
        this.service = service;
    }
    /** 默认按本周应交队列展示，每次分页重新核对权限与事实。 */
    @GetMapping("/report")
    public ResponseEntity<ApiResponse<ProductionService.Report>> report(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "THIS_WEEK") MetricPeriod period,
            @RequestParam(defaultValue = "DELIVERY") ProductionFacts.Focus focus,
            @RequestParam(required = false) String typeCode,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(service.report(
                        workspaceId,
                        period,
                        focus,
                        typeCode,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current())));
    }
}
