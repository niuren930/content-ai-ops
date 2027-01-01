package com.contentaiops.platform.interfaces.rest.workspace;

import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.workspace.ContentTypeService;
import com.contentaiops.platform.domain.asset.ContentTypeRule;
import com.contentaiops.platform.domain.asset.ContentTypeRule.Check;
import com.contentaiops.platform.domain.asset.ContentTypeRule.Field;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/** 资料类型目录和修订入口，空间只从路径获取。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/content-types")
public class ContentTypeController {
    /** 资料类型应用用例。 */
    private final ContentTypeService service;
    /** 当前会话。 */
    private final CurrentUser user;

    /** 注入应用服务和登录身份。 */
    public ContentTypeController(ContentTypeService service, CurrentUser user) {
        this.service = service;
        this.user = user;
    }

    /**
     * 资料类型全量配置。
     * @param code 稳定编码
     * @param name 显示名称
     * @param revision 预期配置版本，新建传零
     * @param enabled 启用状态
     * @param fields 字段约束
     * @param checks 附加必检项
     */
    public record Edit(
            @NotBlank @Size(max = 64) String code,
            @NotBlank @Size(max = 64) String name,
            @NotNull @PositiveOrZero Integer revision,
            @NotNull Boolean enabled,
            @NotNull @Size(max = 20) List<@NotNull Field> fields,
            @NotNull @Size(max = 7) List<@NotNull Check> checks) {}

    /** 当前成员可读取所在空间的表单目录。 */
    @GetMapping
    public ApiResponse<List<ContentTypeRule>> list(@PathVariable UUID workspaceId) {
        return ApiResponse.success(service.list(workspaceId, user.requireId(), RequestMetadataFactory.current()));
    }

    /** 通过并发版本校验后新建或追加一份类型修订。 */
    @PostMapping
    public ApiResponse<ContentTypeRule> save(@PathVariable UUID workspaceId, @Valid @RequestBody Edit body) {
        return ApiResponse.success(service.save(
                workspaceId,
                body.code(),
                body.name(),
                body.revision(),
                body.enabled(),
                body.fields(),
                body.checks(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }
}
