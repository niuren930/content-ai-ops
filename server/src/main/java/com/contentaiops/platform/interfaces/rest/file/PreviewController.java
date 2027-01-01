package com.contentaiops.platform.interfaces.rest.file;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.file.FilePreviewService;
import com.contentaiops.platform.application.file.PlaybackRange;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.port.out.file.AssetFileRepository;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.PageResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.file.dto.AssetFileResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 预览只允许当前会话访问，浏览器在本地按白名单展示。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}")
@Validated
public class PreviewController {
    /** 仅处理单个字节区间，不接受多个范围拼接或任意单位。 */
    private static final Pattern BYTE_RANGE =
            Pattern.compile("bytes=([0-9]{0,19})-([0-9]{0,19})", Pattern.CASE_INSENSITIVE);
    /** 附件权限与派生内容服务。 */
    private final FilePreviewService previews;
    /** 身份来自会话。 */
    private final CurrentUser user;

    /** 注入预览用例。 */
    public PreviewController(FilePreviewService previews, CurrentUser user) {
        this.previews = previews;
        this.user = user;
    }

    /** 只接收请求体，避免关键词进入访问地址。
     * @param keyword 要检索的字面片段
     * @param currentOnly 是否只看可见的当前正式版附件，默认否
     */
    public record Search(@NotBlank @Size(max = 256) String keyword, boolean currentOnly) {}
    /** 受控命中片段，前端只做纯文本显示。
     * @param file 当前匹配的附件，不能暴露内部存储路径
     * @param assetTitle 资产标题
     * @param before 命中前上下文
     * @param matched 实际命中文字
     * @param after 命中后上下文
     * @param partial 是否仅索引了部分文字
     * @param currentVersion 当前可读且引用此附件的正式版本号，未核实时不返回
     * @param ocrPage 命中扫描页码，从 1 开始，原生正文不返回
     * @param ocrConfidence 识别引擎报告的页内平均词置信度，范围 0 至 100
     */
    public record Hit(
            AssetFileResponse file,
            String assetTitle,
            String before,
            String matched,
            String after,
            boolean partial,
            Integer currentVersion,
            Integer ocrPage,
            Integer ocrConfidence) {}
    /** 搜索结果与索引覆盖情况。
     * @param hits 附件分页
     * @param coverage 授权范围内的建索引进度
     * @param ocrEnabled 是否可以搜索本机 OCR 结果
     */
    public record Result(PageResponse<Hit> hits, AssetFileRepository.TextCoverage coverage, boolean ocrEnabled) {}
    /** 全空间正文检索，不共享缓存或写入原始搜索词。 */
    @PostMapping("/library/text-search")
    public ResponseEntity<ApiResponse<Result>> search(
            @PathVariable UUID workspaceId,
            @Valid @RequestBody Search body,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        var result = previews.search(
                workspaceId,
                body.keyword(),
                body.currentOnly(),
                new PageRequest(page, size),
                user.requireId(),
                RequestMetadataFactory.current());
        var hits = PageResponse.from(
                result.hits(),
                row -> new Hit(
                        AssetFileResponse.from(row.file()),
                        row.assetTitle(),
                        row.before(),
                        row.matched(),
                        row.after(),
                        row.partial(),
                        row.currentVersion(),
                        row.ocrPage(),
                        row.ocrConfidence()));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(new Result(hits, result.coverage(), result.ocrEnabled())));
    }

    /** 当前页内容的首选附件，只返回已通过校验的元数据。 */
    @GetMapping("/library/previews")
    public ApiResponse<List<AssetFileResponse>> list(
            @PathVariable UUID workspaceId, @RequestParam @Size(min = 1, max = 100) List<@NotNull UUID> assetIds) {
        return ApiResponse.success(
                previews.covers(workspaceId, assetIds, user.requireId(), RequestMetadataFactory.current()).stream()
                        .map(AssetFileResponse::from)
                        .toList());
    }

    /** 原生播放器使用同源会话，每次请求绑定打开时的账号和存储修订，地址不携带登录凭据。 */
    @GetMapping("/assets/{assetId}/files/{fileId}/playback")
    public ResponseEntity<byte[]> playback(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @PathVariable UUID fileId,
            @RequestParam(required = false) @NotNull(message = "请提供当前播放账号") UUID viewer,
            @RequestParam(defaultValue = "0") @Min(value = 1, message = "请提供有效的原件修订号") int revision,
            @RequestHeader(HttpHeaders.RANGE) String range) {
        var actor = user.requireId();
        if (!actor.equals(viewer)) throw new ApplicationExceptions.Forbidden("账号已切换，请重新打开播放页面");
        var match = BYTE_RANGE.matcher(range.trim());
        if (!match.matches() || (match.group(1).isEmpty() && match.group(2).isEmpty()))
            throw new ApplicationExceptions.BadRequest("请指定单个媒体字节范围");
        try {
            var data = previews.playback(
                    workspaceId,
                    assetId,
                    fileId,
                    revision,
                    position(match.group(1)),
                    position(match.group(2)),
                    actor,
                    RequestMetadataFactory.current());
            var span = data.range();
            return mediaResponse(HttpStatus.PARTIAL_CONTENT)
                    .header(HttpHeaders.CONTENT_RANGE, "bytes " + span.start() + "-" + span.end() + "/" + span.total())
                    .contentLength(span.length())
                    .contentType(MediaType.parseMediaType(data.type()))
                    .body(data.bytes());
        } catch (PlaybackRange.Unsatisfied invalid) {
            return mediaResponse(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                    .header(HttpHeaders.CONTENT_RANGE, "bytes */" + invalid.total())
                    .build();
        }
    }

    /** 缺省的端点交由应用层按原件大小解析，防止数字溢出后回绕。 */
    private static Long position(String value) {
        if (value.isEmpty()) return null;
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException overflow) {
            throw new ApplicationExceptions.BadRequest("媒体字节位置超出范围");
        }
    }

    /** 不缓存已授权的片段，禁止跨来源嵌入及类型嗅探。 */
    private static ResponseEntity.BodyBuilder mediaResponse(HttpStatus status) {
        return ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header("Cross-Origin-Resource-Policy", "same-origin")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment");
    }

    /** 正文和缩略图都不写入公共缓存，禁止通过地址直接内联执行。 */
    @GetMapping("/assets/{assetId}/files/{fileId}/preview")
    public ResponseEntity<InputStreamResource> preview(
            @PathVariable UUID workspaceId,
            @PathVariable UUID assetId,
            @PathVariable UUID fileId,
            @RequestParam(defaultValue = "false") boolean thumbnail) {
        var data = previews.open(
                workspaceId, assetId, fileId, thumbnail, user.requireId(), RequestMetadataFactory.current());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentLength(data.length())
                .contentType(MediaType.parseMediaType(data.type()))
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment")
                .body(new InputStreamResource(data.stream()));
    }
}
