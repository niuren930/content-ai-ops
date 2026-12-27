package com.contentaiops.platform.interfaces.rest.file;

import com.contentaiops.platform.application.file.*;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.file.*;
import com.contentaiops.platform.interfaces.rest.common.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.UUID;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 文件生命周期与保留策略接口；默认删除只做业务归档，物理清理必须显式二次确认。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}")
@Validated
public class FileLifecycleController {
    private final FileLifecycleService files;
    private final FileRetentionService retention;
    private final CurrentUser user;
    /** 注入生命周期、保留策略和当前身份用例。 */
    public FileLifecycleController(FileLifecycleService files, FileRetentionService retention, CurrentUser user) {
        this.files = files;
        this.retention = retention;
        this.user = user;
    }
    /** 分页查看读取范围内的文件元数据和当前阻断原因，不返回存储路径。 */
    @GetMapping("/files")
    public ApiResponse<PageResponse<FileLifecycleView>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) FileLifecycleStatus lifecycleStatus,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                files.list(
                        workspaceId,
                        lifecycleStatus,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                value -> value));
    }
    /** 每次重新检查读取范围，作为生命周期操作与物理清理的首次核对。 */
    @GetMapping("/files/{fileId}/lifecycle")
    public ApiResponse<FileLifecycleView> get(@PathVariable UUID workspaceId, @PathVariable UUID fileId) {
        return ApiResponse.success(files.get(workspaceId, fileId, user.requireId(), RequestMetadataFactory.current()));
    }
    /** 带并发版本和原因归档，原字节与全部引用保留。 */
    @PostMapping("/files/{fileId}/archive")
    public ApiResponse<FileLifecycleView> archive(
            @PathVariable UUID workspaceId, @PathVariable UUID fileId, @Valid @RequestBody ChangeRequest body) {
        return ApiResponse.success(files.archive(
                workspaceId,
                fileId,
                body.lockVersion(),
                body.reason(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }
    /** 默认删除协议只执行同一个归档用例，不提供绕过引用保护的删除路径。 */
    @DeleteMapping("/files/{fileId}")
    public ApiResponse<FileLifecycleView> delete(
            @PathVariable UUID workspaceId, @PathVariable UUID fileId, @Valid @RequestBody ChangeRequest body) {
        return archive(workspaceId, fileId, body);
    }
    /** 验证字节完整性后恢复业务可用状态，扫描或许可风险继续阻断。 */
    @PostMapping("/files/{fileId}/restore")
    public ApiResponse<FileLifecycleView> restore(
            @PathVariable UUID workspaceId, @PathVariable UUID fileId, @Valid @RequestBody ChangeRequest body) {
        return ApiResponse.success(files.restore(
                workspaceId,
                fileId,
                body.lockVersion(),
                body.reason(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }
    /** 显式管理员二次确认清理，重新计算策略和全部引用；失败不提交墓碑。 */
    @PostMapping("/files/{fileId}/purge")
    public ApiResponse<FileLifecycleView> purge(
            @PathVariable UUID workspaceId, @PathVariable UUID fileId, @Valid @RequestBody PurgeRequest body) {
        return ApiResponse.success(files.purge(
                workspaceId,
                fileId,
                body.lockVersion(),
                body.confirmation(),
                body.sha256(),
                body.reason(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }
    /** 管理员或内容读取人查看空间当前保留策略。 */
    @GetMapping("/file-retention-policy")
    public ApiResponse<FileRetentionPolicy> policy(@PathVariable UUID workspaceId) {
        return ApiResponse.success(retention.get(workspaceId, user.requireId(), RequestMetadataFactory.current()));
    }
    /** 管理员显式配置期限和物理删除开关，不执行自动清理。 */
    @PutMapping("/file-retention-policy")
    public ApiResponse<FileRetentionPolicy> savePolicy(
            @PathVariable UUID workspaceId, @Valid @RequestBody RetentionRequest body) {
        return ApiResponse.success(retention.update(
                workspaceId,
                user.requireId(),
                new FileRetentionPolicy(
                        body.minimumRetentionDays(), body.physicalDeletionEnabled(), body.lockVersion()),
                RequestMetadataFactory.current()));
    }
    /** 归档、默认删除和恢复统一要求当前版本及操作原因。 */
    public record ChangeRequest(@NotNull @PositiveOrZero Long lockVersion, @NotBlank @Size(max = 1000) String reason) {}
    /** 二次确认必须绑定完整文件标识、可信摘要与当前文件版本。 */
    public record PurgeRequest(
            @NotNull @PositiveOrZero Long lockVersion,
            @NotBlank String confirmation,
            @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String sha256,
            @NotBlank @Size(max = 1000) String reason) {}
    /** 保留期限按二十四小时计，空间默认三十天且关闭物理清理。 */
    public record RetentionRequest(
            @NotNull @Min(1) @Max(36500) Integer minimumRetentionDays,
            @NotNull Boolean physicalDeletionEnabled,
            @NotNull @PositiveOrZero Long lockVersion) {}
}
