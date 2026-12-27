package com.contentaiops.platform.interfaces.rest.upload;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.file.FileUploadCommand;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.port.out.upload.UploadJobFilter;
import com.contentaiops.platform.application.upload.UploadApplicationService;
import com.contentaiops.platform.domain.upload.UploadJobStatus;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.PageResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.upload.dto.UploadBatchCancelResponse;
import com.contentaiops.platform.interfaces.rest.upload.dto.UploadBatchDetailResponse;
import com.contentaiops.platform.interfaces.rest.upload.dto.UploadBatchResponse;
import com.contentaiops.platform.interfaces.rest.upload.dto.UploadJobResponse;
import com.contentaiops.platform.interfaces.rest.upload.dto.UploadRequests;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.io.IOException;
import java.io.InputStream;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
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
    private final com.contentaiops.platform.application.upload.UploadSessionService sessions;
    private final com.contentaiops.platform.application.upload.UploadTransferService transfers;
    private final com.contentaiops.platform.application.port.out.upload.UploadJobRepository jobs;

    /** 创建上传接口适配器并注入上传用例与当前用户端口。 */
    public UploadController(
            UploadApplicationService uploads,
            CurrentUser currentUser,
            com.contentaiops.platform.application.upload.UploadSessionService sessions,
            com.contentaiops.platform.application.upload.UploadTransferService transfers,
            com.contentaiops.platform.application.port.out.upload.UploadJobRepository jobs) {
        this.uploads = uploads;
        this.currentUser = currentUser;
        this.sessions = sessions;
        this.transfers = transfers;
        this.jobs = jobs;
    }

    /** 在传输前持久化队列身份与重试来源。 */
    @PostMapping("/upload-jobs/prepare")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<UploadJobResponse> prepare(
            @PathVariable UUID workspaceId,
            @org.springframework.web.bind.annotation.RequestHeader("Idempotency-Key") UUID requestKey,
            @Valid @RequestBody UploadRequests.Prepare body) {
        var actor = currentUser.requireId();
        var request = RequestMetadataFactory.current();
        var job = sessions.prepare(
                workspaceId,
                body.batchId(),
                body.originalName(),
                body.declaredMimeType(),
                body.declaredSizeBytes(),
                body.retryOfJobId(),
                requestKey,
                actor,
                request);
        return ApiResponse.success(UploadJobResponse.from(uploads.get(workspaceId, job.id(), actor, request)));
    }
    /** 浏览器传输开始前更新任务状态，进度由实际网络字节回调展示。 */
    @PostMapping("/upload-jobs/{jobId}/start")
    public ApiResponse<UploadJobResponse> start(@PathVariable UUID workspaceId, @PathVariable UUID jobId) {
        var actor = currentUser.requireId();
        var request = RequestMetadataFactory.current();
        sessions.start(workspaceId, jobId, actor, request);
        return ApiResponse.success(UploadJobResponse.from(uploads.get(workspaceId, jobId, actor, request)));
    }
    /** 接收准备任务的完整文件；存储、配额和任务最终结果原子提交。 */
    @PostMapping(path = "/upload-jobs/{jobId}/content", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<UploadJobResponse> content(
            @PathVariable UUID workspaceId, @PathVariable UUID jobId, @RequestPart("file") MultipartFile file) {
        var actor = currentUser.requireId();
        var request = RequestMetadataFactory.current();
        transfers.receive(
                workspaceId,
                jobId,
                new FileUploadCommand(
                        file.getOriginalFilename(), file.getContentType(), file.getSize(), openUpload(file)),
                actor,
                request);
        return ApiResponse.success(UploadJobResponse.from(uploads.get(workspaceId, jobId, actor, request)));
    }
    /** 客户端检测到网络中断时主动收敛未完成尝试，成功或取消结果保持原状。 */
    @PostMapping("/upload-jobs/{jobId}/interrupt")
    public ApiResponse<UploadJobResponse> interrupt(@PathVariable UUID workspaceId, @PathVariable UUID jobId) {
        var actor = currentUser.requireId();
        var request = RequestMetadataFactory.current();
        sessions.fail(workspaceId, jobId, actor, "UPLOAD_INTERRUPTED", "上传网络中断，请重新选择该文件重试", request);
        return ApiResponse.success(UploadJobResponse.from(uploads.get(workspaceId, jobId, actor, request)));
    }

    /** 阶段历史先沿用任务鉴权，避免通过事件接口读取他人上传信息。 */
    @GetMapping("/upload-jobs/{jobId}/phases")
    public ApiResponse<java.util.List<com.contentaiops.platform.domain.upload.UploadPhase>> phases(
            @PathVariable UUID workspaceId, @PathVariable UUID jobId) {
        uploads.get(workspaceId, jobId, currentUser.requireId(), RequestMetadataFactory.current());
        return ApiResponse.success(jobs.phases(workspaceId, jobId));
    }

    /** 创建新的上传批次，用于归组连续上传的多个文件。 */
    @PostMapping("/upload-batches")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<UploadBatchResponse> createBatch(
            @PathVariable UUID workspaceId,
            @org.springframework.web.bind.annotation.RequestHeader(value = "Idempotency-Key", required = false)
                    UUID requestKey) {
        var actor = currentUser.requireId();
        var metadata = RequestMetadataFactory.current();
        return ApiResponse.success(UploadBatchResponse.from(
                requestKey == null
                        ? uploads.createBatch(workspaceId, actor, metadata)
                        : uploads.createBatch(workspaceId, requestKey, actor, metadata)));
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

    /** 查询上传批次详情与状态汇总数量，用于批次详情和取消前确认。 */
    @GetMapping("/upload-batches/{batchId}")
    public ApiResponse<UploadBatchDetailResponse> batchDetail(
            @PathVariable UUID workspaceId, @PathVariable UUID batchId) {
        return ApiResponse.success(UploadBatchDetailResponse.from(
                uploads.batchDetail(workspaceId, batchId, currentUser.requireId(), RequestMetadataFactory.current())));
    }

    /** 取消批次内未入库任务；已入库任务和资产保持不变，重复调用保持幂等。 */
    @PostMapping("/upload-batches/{batchId}/cancel")
    public ApiResponse<UploadBatchCancelResponse> cancelBatch(
            @PathVariable UUID workspaceId, @PathVariable UUID batchId) {
        return ApiResponse.success(UploadBatchCancelResponse.from(
                uploads.cancelBatch(workspaceId, batchId, currentUser.requireId(), RequestMetadataFactory.current())));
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

    /** 分页查询上传任务，支持上传人、状态、批次、类型、失败原因和创建时间范围组合筛选。 */
    @GetMapping("/upload-jobs")
    public ApiResponse<PageResponse<UploadJobResponse>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) UploadJobStatus status,
            @RequestParam(required = false) UUID batchId,
            @RequestParam(required = false) UUID createdBy,
            @RequestParam(required = false) String extension,
            @RequestParam(required = false) String failureCode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                    OffsetDateTime createdFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                    OffsetDateTime createdTo,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = ErrorMessages.PAGE_CANNOT_BE_NEGATIVE) int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = ErrorMessages.SIZE_TOO_SMALL)
                    @Max(value = 100, message = ErrorMessages.SIZE_TOO_LARGE)
                    int size) {
        var filter = new UploadJobFilter(createdBy, status, batchId, extension, failureCode, createdFrom, createdTo);
        var result = uploads.list(
                workspaceId,
                filter,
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

    /** 单项重试失败或隔离的上传任务：以原文件名重新上传替换内容并重新预检，返回新任务。 */
    @PostMapping(path = "/upload-jobs/{jobId}/retry", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<UploadJobResponse> retry(
            @PathVariable UUID workspaceId, @PathVariable UUID jobId, @RequestPart("file") MultipartFile upload) {
        FileUploadCommand command = new FileUploadCommand(
                upload.getOriginalFilename(), upload.getContentType(), upload.getSize(), openUpload(upload));
        var detail =
                uploads.retry(workspaceId, jobId, command, currentUser.requireId(), RequestMetadataFactory.current());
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
