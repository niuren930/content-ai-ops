package com.contentaiops.platform.interfaces.rest.file;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.file.AssetFileApplicationService;
import com.contentaiops.platform.application.file.FileUploadCommand;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.PageResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.file.dto.AssetFileResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 资产文件 HTTP 适配器，只负责 multipart 与二进制协议的转换。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}")
@Validated
public class AssetFileController {
    private final AssetFileApplicationService assetFiles;
    private final CurrentUser currentUser;

    /** 创建资产文件接口适配器并注入文件用例与当前用户端口。 */
    public AssetFileController(AssetFileApplicationService assetFiles, CurrentUser currentUser) {
        this.assetFiles = assetFiles;
        this.currentUser = currentUser;
    }

    /** 上传单个文件并幂等关联到指定资产。 */
    @PostMapping(path = "/assets/{assetId}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AssetFileResponse> upload(
            @PathVariable UUID workspaceId, @PathVariable UUID assetId, @RequestPart("file") MultipartFile upload) {
        UUID actorId = currentUser.requireId();
        var metadata = RequestMetadataFactory.current();
        FileUploadCommand command = new FileUploadCommand(
                upload.getOriginalFilename(), upload.getContentType(), upload.getSize(), openUpload(upload));
        return ApiResponse.success(
                AssetFileResponse.from(assetFiles.upload(workspaceId, assetId, command, actorId, metadata)));
    }

    /** 分页查询指定资产已关联的文件。 */
    @GetMapping("/assets/{assetId}/files")
    public ApiResponse<PageResponse<AssetFileResponse>> list(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = ErrorMessages.PAGE_CANNOT_BE_NEGATIVE) int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = ErrorMessages.SIZE_TOO_SMALL)
                    @Max(value = 100, message = ErrorMessages.SIZE_TOO_LARGE)
                    int size) {
        var result = assetFiles.list(
                workspaceId,
                assetId,
                new PageRequest(page, size),
                currentUser.requireId(),
                RequestMetadataFactory.current());
        return ApiResponse.success(PageResponse.from(result, AssetFileResponse::from));
    }

    /** 下载工作空间内的文件内容，并强制以附件方式返回以防浏览器内联执行。 */
    @GetMapping("/files/{fileId}/content")
    public ResponseEntity<InputStreamResource> download(@PathVariable UUID workspaceId, @PathVariable UUID fileId) {
        var downloaded =
                assetFiles.download(workspaceId, fileId, currentUser.requireId(), RequestMetadataFactory.current());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(downloaded.file().mimeType()));
        headers.setContentLength(downloaded.file().sizeBytes());
        headers.set(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment()
                        .filename(downloaded.file().originalName(), StandardCharsets.UTF_8)
                        .build()
                        .toString());
        headers.set("X-Content-Type-Options", "nosniff");
        return new ResponseEntity<>(new InputStreamResource(downloaded.content()), headers, HttpStatus.OK);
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
