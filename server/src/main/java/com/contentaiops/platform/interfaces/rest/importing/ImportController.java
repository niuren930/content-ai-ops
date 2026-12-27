package com.contentaiops.platform.interfaces.rest.importing;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.file.FileUploadCommand;
import com.contentaiops.platform.application.importing.ImportApplicationService;
import com.contentaiops.platform.application.importing.ImportRowDecision;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.importing.ImportJobStatus;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.PageResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.importing.dto.ImportJobDetailResponse;
import com.contentaiops.platform.interfaces.rest.importing.dto.ImportJobResponse;
import com.contentaiops.platform.interfaces.rest.importing.dto.ImportRequests;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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

/** CSV 批量导入 HTTP 适配器，负责 multipart 表单、字段映射 JSON 与确认选择的协议转换。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}")
@Validated
public class ImportController {
    private final ImportApplicationService imports;
    private final CurrentUser currentUser;
    private final ObjectMapper objectMapper;

    /** 创建导入接口适配器并注入导入用例、当前用户端口与 JSON 解析器。 */
    public ImportController(ImportApplicationService imports, CurrentUser currentUser, ObjectMapper objectMapper) {
        this.imports = imports;
        this.currentUser = currentUser;
        this.objectMapper = objectMapper;
    }

    /** 上传 UTF-8 CSV 并生成逐行预览；file_key 只能匹配指定上传批次内的文件。 */
    @PostMapping(path = "/import-jobs", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ImportJobDetailResponse> create(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) UUID batchId,
            @RequestParam(required = false) String mapping,
            @RequestPart("file") MultipartFile upload,
            @org.springframework.web.bind.annotation.RequestHeader(value = "Idempotency-Key", required = false)
                    UUID requestKey) {
        Map<String, String> parsedMapping = parseMapping(mapping);
        FileUploadCommand command = new FileUploadCommand(
                upload.getOriginalFilename(), upload.getContentType(), upload.getSize(), openUpload(upload));
        var actor = currentUser.requireId();
        var metadata = RequestMetadataFactory.current();
        var detail = requestKey == null
                ? imports.create(workspaceId, batchId, command, parsedMapping, actor, metadata)
                : imports.create(workspaceId, batchId, command, parsedMapping, requestKey, actor, metadata);
        return ApiResponse.success(ImportJobDetailResponse.from(detail));
    }

    /** 分页查询导入任务，支持批次与状态筛选。 */
    @GetMapping("/import-jobs")
    public ApiResponse<PageResponse<ImportJobResponse>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) UUID batchId,
            @RequestParam(required = false) ImportJobStatus status,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = ErrorMessages.PAGE_CANNOT_BE_NEGATIVE) int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = ErrorMessages.SIZE_TOO_SMALL)
                    @Max(value = 100, message = ErrorMessages.SIZE_TOO_LARGE)
                    int size) {
        var result = imports.list(
                workspaceId,
                batchId,
                status,
                new PageRequest(page, size),
                currentUser.requireId(),
                RequestMetadataFactory.current());
        return ApiResponse.success(PageResponse.from(result, ImportJobResponse::from));
    }

    /** 下载当前预览或确认结果的错误清单，无问题时仅返回表头。 */
    @GetMapping("/import-jobs/{importJobId}/errors.csv")
    public ResponseEntity<byte[]> errors(@PathVariable UUID workspaceId, @PathVariable UUID importJobId) {
        var bytes = imports.errors(workspaceId, importJobId, currentUser.requireId(), RequestMetadataFactory.current());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .header("Content-Disposition", "attachment; filename=import-errors-" + importJobId + ".csv")
                .body(bytes);
    }

    /** 查询单个导入任务详情及逐行预览/结果。 */
    @GetMapping("/import-jobs/{importJobId}")
    public ApiResponse<ImportJobDetailResponse> get(@PathVariable UUID workspaceId, @PathVariable UUID importJobId) {
        return ApiResponse.success(ImportJobDetailResponse.from(
                imports.get(workspaceId, importJobId, currentUser.requireId(), RequestMetadataFactory.current())));
    }

    /** 确认导入任务：按逐行选择或预览建议写入草稿资产/版本或关联文件，重复确认保持幂等。 */
    @PostMapping("/import-jobs/{importJobId}/confirm")
    public ApiResponse<ImportJobDetailResponse> confirm(
            @PathVariable UUID workspaceId,
            @PathVariable UUID importJobId,
            @RequestBody(required = false) @Valid ImportRequests.Confirm body) {
        List<ImportRowDecision> decisions = body == null || body.decisions() == null
                ? null
                : body.decisions().stream()
                        .map(decision -> decision == null
                                ? null
                                : new ImportRowDecision(
                                        decision.rowNo(),
                                        decision.action(),
                                        decision.assetId(),
                                        decision.previousVersionId()))
                        .toList();
        var detail = imports.confirm(
                workspaceId, importJobId, decisions, currentUser.requireId(), RequestMetadataFactory.current());
        return ApiResponse.success(ImportJobDetailResponse.from(detail));
    }

    /** 将可选字段映射 JSON 解析为目标字段到 CSV 列名的映射；空白时返回 null 使用自动识别。 */
    private Map<String, String> parseMapping(String mapping) {
        if (mapping == null || mapping.isBlank()) {
            return null;
        }
        try {
            Map<String, String> parsed = objectMapper.readValue(mapping, new TypeReference<Map<String, String>>() {});
            if (parsed == null) {
                throw new ApplicationExceptions.BadRequest("字段映射必须是 JSON 对象，键为目标字段、值为 CSV 列名");
            }
            return parsed;
        } catch (JsonProcessingException exception) {
            throw new ApplicationExceptions.BadRequest("字段映射必须是 JSON 对象，键为目标字段、值为 CSV 列名");
        }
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
