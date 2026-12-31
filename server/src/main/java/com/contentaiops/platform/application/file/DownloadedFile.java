package com.contentaiops.platform.application.file;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.domain.file.ContentFile;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/** 文件下载用例结果，包含元数据与已打开的内容流。 */
public record DownloadedFile(ContentFile file, InputStream content) {
    /** 确保下载流存在，并由 HTTP 响应写出后关闭。 */
    public DownloadedFile {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(content, "content");
    }

    /** 仅打开已经授权的原件。交付前执行调用方的复查和审计，失败时由本方法关闭流。 */
    public static DownloadedFile open(
            FileStorage storage, ContentFile file, String unavailable, Runnable beforeDelivery) {
        try {
            return openChecked(storage, file, beforeDelivery);
        } catch (IOException exception) {
            throw new ApplicationExceptions.StorageFailure(unavailable, exception);
        }
    }

    /** 原件预览与下载共用流的交接规则，读取错误由各入口按既有协议转换。 */
    static DownloadedFile openChecked(FileStorage storage, ContentFile file, Runnable beforeDelivery)
            throws IOException {
        InputStream content = storage.open(file.objectKey());
        try {
            beforeDelivery.run();
            return new DownloadedFile(file, content);
        } catch (RuntimeException | Error failure) {
            try {
                content.close();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    /** 防止以新授权和新元数据交付等待期间已被替换的旧对象。 */
    public static void requireSameObject(ContentFile opened, ContentFile current) {
        if (!current.workspaceId().equals(opened.workspaceId())
                || !current.id().equals(opened.id())
                || !current.objectKey().equals(opened.objectKey())
                || current.storageRevision() != opened.storageRevision())
            throw new ApplicationExceptions.Conflict("文件已变更，请重新打开");
    }
}
