package com.contentaiops.platform.interfaces.rest.workspace;

import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.workspace.WorkspaceUnitService;
import com.contentaiops.platform.domain.workspace.WorkspaceUnit;
import com.contentaiops.platform.interfaces.rest.common.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 空间管理中的组织归属设置，不能借此修改受众权限。 */
@RestController
@Validated
@RequestMapping("/api/v1/workspaces/{workspaceId}/units")
public class WorkspaceUnitController {
    /** 组织管理用例。 */
    private final WorkspaceUnitService service;
    /** 当前会话。 */
    private final CurrentUser user;
    /** 注入应用用例与身份。 */
    public WorkspaceUnitController(WorkspaceUnitService service, CurrentUser user) {
        this.service = service;
        this.user = user;
    }
    /** 新建单位。
     * @param name 单位显示名称
     */
    public record Create(@NotBlank String name) {}
    /** 编辑单位。
     * @param name 单位名称
     * @param enabled 启用状态
     * @param lockVersion 预期单位配置版本
     */
    public record Edit(@NotBlank String name, @NotNull Boolean enabled, @NotNull @PositiveOrZero Long lockVersion) {}
    /** 单个成员及其并发版本。
     * @param userId 成员账号标识
     * @param lockVersion 选择时的成员版本
     */
    public record Target(@NotNull UUID userId, @NotNull @PositiveOrZero Long lockVersion) {}
    /** 同一批只能加入或移出一个单位。
     * @param lockVersion 选择时的单位版本
     * @param assign 是否加入，否表示移出
     * @param members 待修改成员列表
     */
    public record Change(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotNull Boolean assign,
            @NotNull @Size(min = 1, max = 100) List<@Valid @NotNull Target> members) {}
    /** 按页查看管理目录。 */
    @GetMapping
    public ApiResponse<PageResponse<WorkspaceUnit>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                service.list(
                        workspaceId, new PageRequest(page, size), user.requireId(), RequestMetadataFactory.current()),
                unit -> unit));
    }
    /** 创建已启用的组织单位。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WorkspaceUnit> create(@PathVariable UUID workspaceId, @RequestBody @Valid Create body) {
        return ApiResponse.success(
                service.create(workspaceId, body.name(), user.requireId(), RequestMetadataFactory.current()));
    }
    /** 改名、停用或恢复单位。 */
    @PutMapping("/{unitId}")
    public ApiResponse<WorkspaceUnit> update(
            @PathVariable UUID workspaceId, @PathVariable UUID unitId, @RequestBody @Valid Edit body) {
        return ApiResponse.success(service.update(
                workspaceId,
                unitId,
                body.name(),
                body.enabled(),
                body.lockVersion(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }
    /** 批量调整单位归属，成功后重读成员最新版本。 */
    @PostMapping("/{unitId}/members")
    public ApiResponse<Void> change(
            @PathVariable UUID workspaceId, @PathVariable UUID unitId, @RequestBody @Valid Change body) {
        service.change(
                workspaceId,
                unitId,
                body.lockVersion(),
                body.assign(),
                body.members().stream()
                        .map(t -> new WorkspaceUnitService.Selection(t.userId(), t.lockVersion()))
                        .toList(),
                user.requireId(),
                RequestMetadataFactory.current());
        return ApiResponse.success(null);
    }
}
