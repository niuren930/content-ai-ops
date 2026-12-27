package com.contentaiops.platform.application.upload;

import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.file.*;
import com.contentaiops.platform.domain.upload.UploadJob;
import java.io.*;
import java.util.*;
import org.springframework.stereotype.Service;

/** 网络接收与内容探测在事务外执行，状态变化与结果使用会话短事务。 */
@Service
public class UploadTransferService {
    private final UploadSessionService sessions;
    private final FileIntakeService intake;
    /** 注入阶段事务和统一文件入口。 */
    public UploadTransferService(UploadSessionService sessions, FileIntakeService intake) {
        this.sessions = sessions;
        this.intake = intake;
    }
    /** 绑定准备任务的文件身份，失败可重新选择文件创建重试项。 */
    public UploadJob receive(
            UUID workspaceId, UUID jobId, FileUploadCommand command, UUID actorId, RequestMetadata request) {
        boolean accepted = false;
        try (InputStream input = command.content()) {
            var job = sessions.claim(workspaceId, jobId, actorId, request);
            accepted = true;
            if (!job.originalName()
                    .equals(com.contentaiops.platform.domain.file.ContentFile.normalizeOriginalName(
                            command.originalName()))) throw new ApplicationExceptions.BadRequest("传输文件名与准备任务不一致");
            try (var staged = intake.inspect(
                    workspaceId,
                    command,
                    phase -> sessions.phase(workspaceId, jobId, phase, actorId, request),
                    () -> sessions.stopped(workspaceId, jobId))) {
                return sessions.complete(workspaceId, jobId, staged, actorId, request);
            }
        } catch (IOException | RuntimeException error) {
            if (accepted)
                sessions.fail(workspaceId, jobId, actorId, "UPLOAD_INTERRUPTED", "上传或预检中断，请重新选择文件重试", request);
            if (error instanceof RuntimeException runtime) throw runtime;
            throw new ApplicationExceptions.StorageFailure("上传读取中断", error);
        }
    }
}
