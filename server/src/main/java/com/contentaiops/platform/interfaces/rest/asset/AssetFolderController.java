package com.contentaiops.platform.interfaces.rest.asset;

import com.contentaiops.platform.application.asset.AssetFolderService;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.asset.AssetFolder;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 个人文件夹 HTTP 入口，账号始终由会话提供。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/asset-folders")
@Validated
public class AssetFolderController {
    /** 个人整理用例。 */
    private final AssetFolderService service;
    /** 当前账号。 */
    private final CurrentUser user;

    /** 注入会话和整理服务。 */
    public AssetFolderController(AssetFolderService service, CurrentUser user) {
        this.service = service;
        this.user = user;
    }

    /**
     * 目录名称编辑。
     * @param name 文件夹名称
     * @param lockVersion 改名时提供的当前版本
     */
    public record Edit(@NotBlank @Size(max = 64) String name, @PositiveOrZero Long lockVersion) {}

    /**
     * 明确指定整理目标，避免因漏填文件夹而意外移出。
     * @param folderId 本人目标文件夹标识
     * @param unfiled 是否移回未归类
     * @param assetIds 所选资产，最多一百份
     */
    public record Move(
            UUID folderId, @NotNull Boolean unfiled, @NotNull @Size(min = 1, max = 100) List<@NotNull UUID> assetIds) {}

    /** 列出个人文件夹。 */
    @GetMapping
    public ApiResponse<List<AssetFolder>> list(@PathVariable UUID workspaceId) {
        return ApiResponse.success(service.list(workspaceId, user.requireId(), RequestMetadataFactory.current()));
    }

    /** 新建个人目录。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AssetFolder> create(@PathVariable UUID workspaceId, @RequestBody @Valid Edit edit) {
        return ApiResponse.success(service.save(
                workspaceId,
                user.requireId(),
                null,
                edit.name(),
                edit.lockVersion(),
                RequestMetadataFactory.current()));
    }

    /** 更改个人文件夹名称。 */
    @PutMapping("/{folderId}")
    public ApiResponse<AssetFolder> rename(
            @PathVariable UUID workspaceId, @PathVariable UUID folderId, @RequestBody @Valid Edit edit) {
        return ApiResponse.success(service.save(
                workspaceId,
                user.requireId(),
                folderId,
                edit.name(),
                edit.lockVersion(),
                RequestMetadataFactory.current()));
    }

    /** 删除个人文件夹，保留资产。 */
    @DeleteMapping("/{folderId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @PathVariable UUID workspaceId,
            @PathVariable UUID folderId,
            @RequestParam @PositiveOrZero long lockVersion) {
        service.delete(workspaceId, user.requireId(), folderId, lockVersion, RequestMetadataFactory.current());
    }

    /** 一次调整同一批次的归类。 */
    @PutMapping("/items")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void move(@PathVariable UUID workspaceId, @RequestBody @Valid Move move) {
        service.organize(
                workspaceId,
                user.requireId(),
                move.folderId(),
                move.unfiled(),
                move.assetIds(),
                RequestMetadataFactory.current());
    }
}
