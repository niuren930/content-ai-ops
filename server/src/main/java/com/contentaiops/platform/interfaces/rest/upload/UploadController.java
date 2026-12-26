package com.contentaiops.platform.interfaces.rest.upload;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.file.FileUploadCommand;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.upload.UploadApplicationService;
import com.contentaiops.platform.domain.upload.UploadJobStatus;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.PageResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.upload.dto.UploadBatchResponse;
import com.contentaiops.platform.interfaces.rest.upload.dto.UploadJobResponse;
import com.contentaiops.platform.interfaces.rest.upload.dto.UploadRequests;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 独立上传任务 HTTP 适配器，只负责 multipart 与 JSON 协议转换。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}")
@Validated
public class UploadController {
    private final UploadApplicationService uploads;
    private final CurrentUser currentUser;

    /** 创建上传接口适配器并注入上传用例与当前用户端口。 */
    public UploadController(UploadApplicationService uploads, CurrentUser currentUser) {
        this.uploads = uploads;
        this.currentUser = currentUser;
    }

    /** 创建新的上传批次，用于归组连续上传的多个文件。 */
    @PostMapping("/upload-batches")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<UploadBatchResponse> createBatch(@PathVariable UUID workspaceId) {
        return ApiResponse.success(UploadBatchResponse.from(
                uploads.createBatch(workspaceId, currentUser.requireId(), RequestMetadataFactory.current())));
    }

    /** 分页查询上传批次，用于上传队列筛选和 CSV 导入选择目标批次。 */
    @GetMapping("/upload-batches")
    public ApiResponse<PageResponse<UploadBatchResponse>> listBatches(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = ErrorMessages.PAGE_CANNOT_BE_NEGATIVE) int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = ErrorMessages.SIZE_TOO_SMALL)
                    @Max(value = 100, message = ErrorMessages.SIZE_TOO_LARGE)
                    int size) {
        var result = uploads.listBatches(
                workspaceId, new PageRequest(page, size), currentUser.requireId(), RequestMetadataFactory.current());
        return ApiResponse.success(PageResponse.from(result, UploadBatchResponse::from));
    }

    /** 上传单个文件并返回带预检结果的上传任务；预检失败也以 201 返回失败任务。 */
    @PostMapping(path = "/upload-jobs", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<UploadJobResponse> upload(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) UUID batchId,
            @RequestPart("file") MultipartFile upload) {
        FileUploadCommand command = new FileUploadCommand(
                upload.getOriginalFilename(), upload.getContentType(), upload.getSize(), openUpload(upload));
        var detail = uploads.upload(
                workspaceId, batchId, command, currentUser.requireId(), RequestMetadataFactory.current());
        return ApiResponse.success(UploadJobResponse.from(detail));
    }

    /** 分页查询上传任务，支持状态与批次筛选。 */
    @GetMapping("/upload-jobs")
    public ApiResponse<PageResponse<UploadJobResponse>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) UploadJobStatus status,
            @RequestParam(required = false) UUID batchId,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = ErrorMessages.PAGE_CANNOT_BE_NEGATIVE) int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = ErrorMessages.SIZE_TOO_SMALL)
                    @Max(value = 100, message = ErrorMessages.SIZE_TOO_LARGE)
                    int size) {
        var result = uploads.list(
                workspaceId,
                status,
                batchId,
                new PageRequest(page, size),
                currentUser.requireId(),
                RequestMetadataFactory.current());
        return ApiResponse.success(PageResponse.from(result, UploadJobResponse::from));
    }

    /** 查询单个上传任务详情。 */
    @GetMapping("/upload-jobs/{jobId}")
    public ApiResponse<UploadJobResponse> get(@PathVariable UUID workspaceId, @PathVariable UUID jobId) {
        return ApiResponse.success(UploadJobResponse.from(
                uploads.get(workspaceId, jobId, currentUser.requireId(), RequestMetadataFactory.current())));
    }

    /** 确认上传任务：新建资产、关联已有资产、追加版本或跳过。 */
    @PostMapping("/upload-jobs/{jobId}/confirm")
    public ApiResponse<UploadJobResponse> confirm(
            @PathVariable UUID workspaceId, @PathVariable UUID jobId, @Valid @RequestBody UploadRequests.Confirm body) {
        var detail = uploads.confirm(
                workspaceId,
                jobId,
                body.action(),
                body.assetId(),
                body.title(),
                body.previousVersionId(),
                body.content(),
                currentUser.requireId(),
                RequestMetadataFactory.current());
        return ApiResponse.success(UploadJobResponse.from(detail));
    }

    /** 取消未确认的上传任务；已取消任务重复调用保持幂等。 */
    @PostMapping("/upload-jobs/{jobId}/cancel")
    public ApiResponse<UploadJobResponse> cancel(@PathVariable UUID workspaceId, @PathVariable UUID jobId) {
        var detail = uploads.cancel(workspaceId, jobId, currentUser.requireId(), RequestMetadataFactory.current());
        return ApiResponse.success(UploadJobResponse.from(detail));
    }

    /** 将 multipart 打开失败统一转换为应用层存储异常。 */
    private InputStream openUpload(MultipartFile upload) {
        try {
            return upload.getInputStream();
        } catch (IOException exception) {
            throw new ApplicationExceptions.StorageFailure(ErrorMessages.FILE_READ_FAILED);
        }
    }
}
