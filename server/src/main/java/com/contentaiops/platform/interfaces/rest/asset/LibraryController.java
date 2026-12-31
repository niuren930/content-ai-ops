package com.contentaiops.platform.interfaces.rest.asset;

import com.contentaiops.platform.application.asset.LibraryService;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.domain.asset.TeamFolder;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 工作空间内的共享分类及个人快捷入口。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/library")
@Validated
public class LibraryController {
    /** 内容分类用例。 */
    private final LibraryService service;
    /** 当前身份不接受请求内覆盖。 */
    private final CurrentUser user;

    /** 注入分类服务和当前会话。 */
    public LibraryController(LibraryService service, CurrentUser user) {
        this.service = service;
        this.user = user;
    }

    /** 共享目录编辑。
     * @param id 新建时为空
     * @param parentId 顶层为空
     * @param name 目录名称
     * @param audience 可选受众组
     * @param lockVersion 编辑版本
     */
    public record Edit(
            UUID id,
            UUID parentId,
            @NotBlank @Size(max = 64) String name,
            @Size(max = 160) String audience,
            @PositiveOrZero Long lockVersion) {}

    /** 批量归类。
     * @param folderId 目标目录
     * @param remove 是否明确移出
     * @param assetIds 所选内容
     */
    public record Move(
            UUID folderId, @NotNull Boolean remove, @NotNull @Size(min = 1, max = 100) List<@NotNull UUID> assetIds) {}

    /** 批量标签。
     * @param label 指定标签
     * @param remove 是否移除
     * @param assetIds 所选内容
     */
    public record Label(
            @NotBlank @Size(max = 32) String label,
            @NotNull Boolean remove,
            @NotNull @Size(min = 1, max = 100) List<@NotNull UUID> assetIds) {}

    /** 获取可见目录。 */
    @GetMapping("/folders")
    public ApiResponse<List<TeamFolder>> folders(@PathVariable UUID workspaceId) {
        return ApiResponse.success(service.tree(workspaceId, user.requireId(), RequestMetadataFactory.current()));
    }
    /** 新建或修改团队目录。 */
    @PostMapping("/folders")
    public ApiResponse<TeamFolder> save(@PathVariable UUID workspaceId, @RequestBody @Valid Edit edit) {
        return ApiResponse.success(service.save(
                workspaceId,
                user.requireId(),
                edit.id(),
                edit.parentId(),
                edit.name(),
                edit.audience(),
                edit.lockVersion(),
                RequestMetadataFactory.current()));
    }
    /** 删除团队目录。 */
    @DeleteMapping("/folders/{folderId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @PathVariable UUID workspaceId,
            @PathVariable UUID folderId,
            @RequestParam @PositiveOrZero long lockVersion) {
        service.delete(workspaceId, user.requireId(), folderId, lockVersion, RequestMetadataFactory.current());
    }
    /** 归入团队目录或移出。 */
    @PutMapping("/placement")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void move(@PathVariable UUID workspaceId, @RequestBody @Valid Move move) {
        service.place(
                workspaceId,
                user.requireId(),
                move.folderId(),
                move.remove(),
                move.assetIds(),
                RequestMetadataFactory.current());
    }
    /** 添加或移除标签。 */
    @PutMapping("/labels")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void label(@PathVariable UUID workspaceId, @RequestBody @Valid Label label) {
        service.label(
                workspaceId,
                user.requireId(),
                label.assetIds(),
                label.label(),
                label.remove(),
                RequestMetadataFactory.current());
    }
    /** 读取一页收藏和标签。 */
    @GetMapping("/marks")
    public ApiResponse<List<AssetRepository.Mark>> marks(
            @PathVariable UUID workspaceId, @RequestParam @Size(min = 1, max = 100) List<@NotNull UUID> assetIds) {
        return ApiResponse.success(
                service.marks(workspaceId, user.requireId(), assetIds, RequestMetadataFactory.current()));
    }
    /** 更新收藏。 */
    @PutMapping("/favorites/{assetId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void favorite(@PathVariable UUID workspaceId, @PathVariable UUID assetId, @RequestParam boolean favorite) {
        service.bookmark(workspaceId, user.requireId(), assetId, favorite, RequestMetadataFactory.current());
    }
    /** 成功打开详情后记录最近访问。 */
    @PostMapping("/visits/{assetId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void visit(@PathVariable UUID workspaceId, @PathVariable UUID assetId) {
        service.bookmark(workspaceId, user.requireId(), assetId, null, RequestMetadataFactory.current());
    }
}
