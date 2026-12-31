package com.contentaiops.platform.infrastructure.config;

import com.contentaiops.platform.application.file.FileUploadPolicy;
import com.contentaiops.platform.application.file.PurgeJournal;
import com.contentaiops.platform.application.file.UploadPolicy;
import com.contentaiops.platform.application.importing.ImportPolicy;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.infrastructure.storage.LocalFileStorage;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;

/** 注册本地文件存储适配器和上传策略；后续可替换为对象存储实现而不改应用层。 */
@Configuration
public class FileStorageConfiguration {
    /** 清理意图和完整副本一同落到持久卷，文件名只使用后端标识。 */
    @Bean
    public PurgeJournal purgeJournal(@Value("${content-ai-ops.storage.root:./data/files}") String root) {
        return new PurgeJournal(Path.of(root).resolve(".pending-purge"));
    }

    /** 对账先于接收业务流量。数据库或原件不一致时阻断启动，保留最后一份副本。 */
    @Bean
    public SmartInitializingSingleton recoverPurges(
            PurgeJournal journal, FileStorage storage, ContentFileRepository files, TransactionTemplate tx) {
        return () -> journal.recover(storage, files, tx);
    }

    /** 创建单文件上传策略，上限来自运行配置。 */
    @Bean
    public FileUploadPolicy fileUploadPolicy(
            @Value("${content-ai-ops.storage.max-file-size:25MB}") DataSize maxFileSize) {
        return new FileUploadPolicy(maxFileSize.toBytes());
    }

    /** 创建独立上传任务策略，扩展名白名单与空间配额来自运行配置。 */
    @Bean
    public UploadPolicy uploadPolicy(
            @Value("${content-ai-ops.upload.allowed-extensions:pdf,docx,xlsx,pptx,txt,md,csv,png,jpg,jpeg,mp4,mp3}")
                    String allowedExtensions,
            @Value("${content-ai-ops.upload.workspace-quota:10GB}") DataSize workspaceQuota) {
        Set<String> extensions = Arrays.stream(allowedExtensions.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toSet());
        return new UploadPolicy(extensions, workspaceQuota.toBytes());
    }

    /** 创建 CSV 导入策略，最大数据行数来自运行配置。 */
    @Bean
    public ImportPolicy importPolicy(@Value("${content-ai-ops.import.max-rows:1000}") int maxRows) {
        return new ImportPolicy(maxRows);
    }

    /** 创建本地文件系统存储，根目录来自运行配置。 */
    @Bean
    public FileStorage fileStorage(
            @Value("${content-ai-ops.storage.root:./data/files}") String storageRoot,
            org.springframework.core.env.Environment environment) {
        return new LocalFileStorage(Path.of(storageRoot), !environment.matchesProfiles("prod", "production"));
    }
}
