package com.contentaiops.platform.interfaces.rest.extension;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.extension.ExtensionService;
import com.contentaiops.platform.application.extension.ExtensionService.*;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.extension.CoverageBinding.Action;
import com.contentaiops.platform.interfaces.rest.common.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** 管理员预检并确认空间的行业能力。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/extensions")
public class ExtensionController {
    /** 管理用例。 */
    private final ExtensionService service;
    /** 会话主体。 */
    private final CurrentUser user;
    /** 注入管理员预检并确认空间的行业能力所需依赖。 */
    public ExtensionController(ExtensionService service, CurrentUser user) {
        this.service = service;
        this.user = user;
    }
    /** 每次读取和变更都由当前会话指定主体。 */
    private AuditContext context(UUID ws) {
        return AuditContext.actor(ws, user.requireId(), RequestMetadataFactory.current());
    }
    /** 不允许缓存权限和配置。 */
    @GetMapping
    public ResponseEntity<ApiResponse<List<Description>>> list(@PathVariable UUID workspaceId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(service.list(context(workspaceId))));
    }
    /** 待确认的变更。
     * @param action 操作
     * @param behavior 行为版本
     * @param epoch 当前代次
     */
    public record Change(
            @NotNull Action action, @NotNull @Positive Integer behavior, @NotNull @PositiveOrZero Long epoch) {}
    /** 只允许提交本人预检。
     * @param previewId 预检标识
     */
    public record Confirm(@NotNull UUID previewId) {}
    /** 预检不启用代码，版本由服务端重新核对。 */
    @PostMapping("/{key}/preview")
    public ResponseEntity<ApiResponse<Plan>> preview(
            @PathVariable UUID workspaceId, @PathVariable String key, @Valid @RequestBody Change body) {
        var plan = service.preview(context(workspaceId), key, body.action(), body.behavior(), body.epoch());
        return ResponseEntity.ok()
                .eTag("\"" + plan.epoch() + "\"")
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(plan));
    }
    /** 路径限定三种已知动作，参数和身份只能使用原预检。 */
    @PostMapping("/{key}/{operation:enable|configure|disable}")
    public ResponseEntity<ApiResponse<Receipt>> confirm(
            @PathVariable UUID workspaceId,
            @PathVariable String key,
            @PathVariable String operation,
            @RequestHeader(value = "If-Match", required = false) String etag,
            @RequestHeader("Idempotency-Key") UUID requestKey,
            @Valid @RequestBody Confirm body) {
        var receipt = service.confirm(
                context(workspaceId),
                key,
                Action.valueOf(operation.toUpperCase(Locale.ROOT)),
                body.previewId(),
                etag,
                requestKey);
        return ResponseEntity.ok()
                .eTag("\"" + receipt.epoch() + "\"")
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(receipt));
    }
}
