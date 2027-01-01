package com.contentaiops.platform.interfaces.rest.upload;

import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.upload.*;
import com.contentaiops.platform.domain.upload.UploadManifest;
import com.contentaiops.platform.interfaces.rest.common.*;
import com.contentaiops.platform.interfaces.rest.upload.dto.UploadJobResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** 分片只通过已登录上传人的任务入口收发，浏览器不提供存储路径。 */
@RestController
@Validated
@RequestMapping("/api/v1/workspaces/{workspaceId}/upload-jobs/{jobId}/parts")
public class UploadPartsController {
    /** 本人身份。 */
    private final CurrentUser user;
    /** 分片登记与接收。 */
    private final UploadPartService parts;
    /** 任务合并用例。 */
    private final UploadAssemblyService assembly;
    /** 返回统一的预检详情。 */
    private final UploadApplicationService uploads;
    /** 绑定当前用户和应用用例。 */
    public UploadPartsController(
            CurrentUser user,
            UploadPartService parts,
            UploadAssemblyService assembly,
            UploadApplicationService uploads) {
        this.user = user;
        this.parts = parts;
        this.assembly = assembly;
        this.uploads = uploads;
    }
    /** 首次登记与断点续传共用相同请求。
     * @param hashes 按编号排列的所有分片摘要
     */
    public record Begin(
            @NotNull @Size(min = 1, max = UploadManifest.MAX_PARTS)
                    List<@NotNull @Size(min = 64, max = 64) String> hashes) {}
    /** 本人登记后按原任务重新查询传输进度。 */
    @GetMapping
    public ResponseEntity<ApiResponse<UploadPartService.Progress>> status(
            @PathVariable UUID workspaceId, @PathVariable UUID jobId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(
                        parts.progress(workspaceId, jobId, user.requireId(), RequestMetadataFactory.current())));
    }
    /** 重复清单只允许原文件，不允许替换已上传的任何分片。 */
    @PostMapping
    public ApiResponse<UploadPartService.Progress> begin(
            @PathVariable UUID workspaceId, @PathVariable UUID jobId, @RequestBody @Valid Begin body) {
        return ApiResponse.success(
                parts.begin(workspaceId, jobId, body.hashes(), user.requireId(), RequestMetadataFactory.current()));
    }
    /** 网络与请求体读取在数据库锁之外完成，每次最多读取一个分片。 */
    @PostMapping(path = "/{number}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Void> upload(
            @PathVariable UUID workspaceId,
            @PathVariable UUID jobId,
            @PathVariable @Min(0) @Max(UploadManifest.MAX_PARTS - 1) int number,
            @RequestPart("file") MultipartFile file) {
        UUID actor = user.requireId();
        if (file.isEmpty() || file.getSize() > UploadManifest.PART_BYTES)
            throw new ApplicationExceptions.BadRequest("单片须为 1 字节至 4 MiB");
        try (var stream = file.getInputStream()) {
            parts.put(
                    workspaceId,
                    jobId,
                    number,
                    stream.readNBytes(UploadManifest.PART_BYTES + 1),
                    actor,
                    RequestMetadataFactory.current());
        } catch (IOException exception) {
            throw new ApplicationExceptions.StorageFailure("分片读取失败", exception);
        }
        return ApiResponse.success(null);
    }
    /** 交给现有预检后返回原任务最新状态。 */
    @PostMapping("/complete")
    public ApiResponse<UploadJobResponse> complete(@PathVariable UUID workspaceId, @PathVariable UUID jobId) {
        UUID actor = user.requireId();
        RequestMetadata request = RequestMetadataFactory.current();
        assembly.complete(workspaceId, jobId, actor, request);
        return ApiResponse.success(UploadJobResponse.from(uploads.get(workspaceId, jobId, actor, request)));
    }
}
