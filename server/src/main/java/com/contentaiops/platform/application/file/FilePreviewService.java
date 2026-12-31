package com.contentaiops.platform.application.file;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.file.AssetFileRepository;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.application.port.out.file.PreviewRenderer;
import com.contentaiops.platform.application.workspace.ContentScope;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.file.AssetFile;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** 批量候选不读取字节。打开每份预览时重新核验当前授权、关联、许可与扫描。 */
@Service
public class FilePreviewService {
    /** 约束浏览器单次缓冲和派生内容的输入上限。 */
    private static final long LIMIT = 64L * 1024 * 1024;
    /** 纯文本直接截取前缀，避免整份大文件驻留内存。 */
    private static final int TEXT_LIMIT = 128 * 1024;
    /** 禁止将其他类型按网页执行。 */
    private static final Set<String> MEDIA =
            Set.of("image/png", "image/jpeg", "application/pdf", "audio/mpeg", "video/mp4");
    /** 数据隔离与角色检查。 */
    private final WorkspaceAccessService access;
    /** 资产文件候选。 */
    private final AssetFileRepository attachments;
    /** 原件流仅在明确预览后打开。 */
    private final FileStorage storage;
    /** 限制解码规模，纯内存生成。 */
    private final PreviewRenderer renderer;
    /** 记录预览与缩略图读取，不混入下载。 */
    private final AuditService audit;

    /** 不在数据库事务中持续解码或传输文件。 */
    public FilePreviewService(
            WorkspaceAccessService access,
            AssetFileRepository attachments,
            FileStorage storage,
            PreviewRenderer renderer,
            AuditService audit) {
        this.access = access;
        this.attachments = attachments;
        this.storage = storage;
        this.renderer = renderer;
        this.audit = audit;
    }

    /** 预览响应由调用者负责关闭。
     * @param stream 预览内容
     * @param type 安全媒体类型
     * @param length 字节数
     */
    public record Preview(InputStream stream, String type, long length) {}

    /** 两项读取权限独立校验，不能由宽范围文件角色补足资产范围。 */
    private List<AssetFile> eligible(UUID ws, List<UUID> ids, UUID fileId, UUID actor, RequestMetadata request) {
        var context = access.require(ws, actor, WorkspacePermission.ASSET_READ, request);
        access.require(ws, actor, WorkspacePermission.FILE_READ, request);
        return attachments.previews(
                ws,
                ids,
                fileId,
                actor,
                ContentScope.restrictedActor(context) != null,
                ContentScope.restrictedReader(context, WorkspacePermission.FILE_READ) != null);
    }

    /** 没有可用附件的内容省略，不能通过批量标识探测不可见内容。 */
    public List<AssetFile> covers(UUID ws, List<UUID> ids, UUID actor, RequestMetadata request) {
        var result = eligible(ws, ids, null, actor, request);
        audit.recordReadSuccess(AuditContext.actor(ws, actor, request), AuditAction.FILE_LIST, "AssetPreview", null);
        return result;
    }

    /** 复核当前文件，无授权或失效统一隐藏，禁止自动改用原件下载。 */
    public Preview open(UUID ws, UUID asset, UUID fileId, boolean thumbnail, UUID actor, RequestMetadata request) {
        var action = thumbnail ? AuditAction.FILE_THUMBNAIL : AuditAction.FILE_PREVIEW;
        var context = AuditContext.actor(ws, actor, request);
        // 生成缩略图或读取较慢的原件期间可能发生撤回，交付结果前必须重读精确关联。
        java.util.function.Supplier<ContentFile> authorized =
                () -> eligible(ws, List.of(asset), fileId, actor, request).stream()
                        .findFirst()
                        .orElseThrow(() -> {
                            audit.recordDenied(context, action, "FileObject", fileId);
                            return new ApplicationExceptions.NotFound("文件已不可预览，请刷新后检查访问权限、许可和扫描状态");
                        })
                        .file();
        var file = authorized.get();
        FileDownloadPolicy.ASSET.requireClean(file);
        Runnable beforeDelivery = () -> {
            var current = authorized.get();
            FileDownloadPolicy.ASSET.requireClean(current);
            DownloadedFile.requireSameObject(file, current);
            audit.recordReadSuccess(context, action, "FileObject", fileId);
        };
        String type = file.mimeType();
        boolean plain = Set.of("text/plain", "text/markdown", "text/csv").contains(type);
        boolean office = type.startsWith("application/vnd.openxmlformats-officedocument.");
        if (thumbnail && !Set.of("image/png", "image/jpeg").contains(type))
            throw new ApplicationExceptions.BadRequest("仅支持 PNG 和 JPEG 缩略图");
        if (!MEDIA.contains(type) && !office && !plain) throw new ApplicationExceptions.Conflict("该格式暂不支持在线预览");
        if (!plain && file.sizeBytes() > LIMIT) throw new ApplicationExceptions.Conflict("文件超过 64 MiB，请下载后查看");
        try {
            if (!thumbnail && MEDIA.contains(type)) {
                var opened = DownloadedFile.openChecked(storage, file, beforeDelivery);
                return new Preview(opened.content(), type, file.sizeBytes());
            }
            try (var source = storage.open(file.objectKey())) {
                byte[] result = thumbnail
                        ? renderer.thumbnail(source)
                        : office ? renderer.excerpt(source, type) : source.readNBytes(TEXT_LIMIT);
                beforeDelivery.run();
                return new Preview(
                        new ByteArrayInputStream(result), thumbnail ? "image/jpeg" : "text/plain", result.length);
            }
        } catch (IOException e) {
            throw new ApplicationExceptions.Conflict("无法生成预览，请检查文件格式或下载后查看");
        }
    }
}
