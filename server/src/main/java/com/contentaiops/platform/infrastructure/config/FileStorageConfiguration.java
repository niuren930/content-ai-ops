package com.contentaiops.platform.infrastructure.config;

import com.contentaiops.platform.application.file.FileUploadPolicy;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.infrastructure.storage.LocalFileStorage;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

/** 注册本地文件存储适配器和上传策略；后续可替换为对象存储实现而不改应用层。 */
@Configuration
public class FileStorageConfiguration {
    /** 创建单文件上传策略，上限来自运行配置。 */
    @Bean
    public FileUploadPolicy fileUploadPolicy(
            @Value("${content-ai-ops.storage.max-file-size:25MB}") DataSize maxFileSize) {
        return new FileUploadPolicy(maxFileSize.toBytes());
    }

    /** 创建本地文件系统存储，根目录来自运行配置。 */
    @Bean
    public FileStorage fileStorage(@Value("${content-ai-ops.storage.root:./data/files}") String storageRoot) {
        return new LocalFileStorage(Path.of(storageRoot));
    }
}
