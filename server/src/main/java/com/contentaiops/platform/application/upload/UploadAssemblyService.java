package com.contentaiops.platform.application.upload;

import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.file.*;
import com.contentaiops.platform.application.port.out.upload.UploadParts;
import com.contentaiops.platform.domain.upload.*;
import java.io.*;
import java.util.*;
import org.springframework.stereotype.Service;

/** 逐片交给原有流式预检与存储入口，只在抢占合并后读取临时内容。 */
@Service
public class UploadAssemblyService {
    /** 合并权和完整性校验。 */
    private final UploadPartService parts;
    /** 分次读取已鉴权的原始分片。 */
    private final UploadParts storage;
    /** 任务状态由原上传会话服务推进。 */
    private final UploadSessionService sessions;
    /** 复用统一的内容探测、完整摘要和存储流程。 */
    private final FileIntakeService intake;
    /** 注入短事务与文件接收用例。 */
    public UploadAssemblyService(
            UploadPartService parts, UploadParts storage, UploadSessionService sessions, FileIntakeService intake) {
        this.parts = parts;
        this.storage = storage;
        this.sessions = sessions;
        this.intake = intake;
    }
    /** 已提交结果可重复读取，抢占失败不能中断其他正在进行的传输。 */
    public void complete(UUID ws, UUID id, UUID actor, RequestMetadata request) {
        var state = sessions.own(ws, id, actor, request, false).status();
        if (state == UploadJobStatus.READY_FOR_CONFIRM || state == UploadJobStatus.IMPORTED) return;
        var assembly = parts.claim(ws, id, actor, request);
        var job = assembly.job();
        var manifest = assembly.manifest();
        try (var stream =
                new SequenceInputStream(new Enumeration<InputStream>() {
                    /** 每次仅持有一个分片，取消时不再读取余下内容。 */
                    private int cursor;
                    /** 检查是否还需读取分片。 */
                    @Override
                    public boolean hasMoreElements() {
                        return cursor < manifest.hashes().size() && !sessions.stopped(ws, id);
                    }
                    /** 再次核对存储字节，防止缺片、错序或损坏后进入业务存储。 */
                    @Override
                    public InputStream nextElement() {
                        var block = storage.read(ws, id, cursor);
                        if (block == null || block.content() == null)
                            throw new ApplicationExceptions.Conflict("分片已不可用，请刷新任务");
                        byte[] bytes = block.content();
                        manifest.verify(cursor, bytes);
                        cursor++;
                        return new ByteArrayInputStream(bytes);
                    }
                }) {
                    /** 仅有已加载到内存的字节，关闭时不能触发后续分片的查询与校验。 */
                    @Override
                    public void close() throws IOException {
                        // 无外部流需要释放。
                    }
                }) {
            var command =
                    new FileUploadCommand(job.originalName(), job.declaredMimeType(), manifest.sizeBytes(), stream);
            try (var staged = intake.inspect(
                    ws,
                    command,
                    phase -> sessions.phase(ws, id, phase, actor, request),
                    () -> sessions.stopped(ws, id))) {
                if (staged.passed() && staged.sizeBytes() != manifest.sizeBytes())
                    throw new ApplicationExceptions.Conflict("文件合并长度不符");
                sessions.complete(ws, id, staged, actor, request);
            }
        } catch (IOException | RuntimeException failure) {
            sessions.fail(ws, id, actor, "UPLOAD_INTERRUPTED", "合并或预检未完成，请重新选择文件重试", request);
            if (failure instanceof RuntimeException runtime) throw runtime;
            throw new ApplicationExceptions.StorageFailure("分片读取失败", failure);
        }
    }
}
