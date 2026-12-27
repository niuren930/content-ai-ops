package com.contentaiops.platform.application.file;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.domain.file.ContentFile;
import java.io.IOException;
import java.nio.file.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.*;

/** 仅为通过全部引用检查的孤立文件保留事务回滚副本，业务元数据作为墓碑保留。 */
@Service
public class TransactionalFileRemoval {
    private static final Logger LOG = LoggerFactory.getLogger(TransactionalFileRemoval.class);
    private final FileStorage storage;
    /** 注入存储端口，不依赖本地存储适配器。 */
    public TransactionalFileRemoval(FileStorage storage) {
        this.storage = storage;
    }
    /** 删除前备份完整字节，事务失败时恢复，成功提交后移除临时副本。 */
    public void remove(ContentFile file) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()
                || !TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("物理清理必须在业务事务内执行");
        Path backup;
        try {
            backup = Files.createTempFile("content-ai-ops-purge-" + file.id() + "-", ".tmp");
        } catch (IOException error) {
            throw new ApplicationExceptions.StorageFailure("无法准备文件清理回滚副本", error);
        }
        try (var input = storage.open(file.objectKey())) {
            Files.copy(input, backup, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException error) {
            cleanup(backup);
            throw new ApplicationExceptions.StorageFailure("无法读取文件清理回滚副本，原状态保留", error);
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_UNKNOWN) {
                    // 不能将提交结果未知当作已回滚，否则可能复活已清理对象或丢失最后副本。
                    LOG.error("文件 {} 清理事务结果未知，保留回滚副本，等待核对数据库状态", file.id());
                    return;
                }
                if (status == STATUS_ROLLED_BACK) {
                    try {
                        storage.put(file.objectKey(), backup);
                    } catch (IOException | RuntimeException error) {
                        // 双重存储故障保留副本，禁止清理唯一剩余字节，交由运维恢复。
                        LOG.error(
                                "文件 {} 回滚恢复失败，已保留清理副本 error_type={}",
                                file.id(),
                                error.getClass().getSimpleName());
                        return;
                    }
                }
                cleanup(backup);
            }
        });
        try {
            storage.delete(file.objectKey());
        } catch (IOException error) {
            throw new ApplicationExceptions.StorageFailure("文件物理清理失败，原状态保留", error);
        }
    }
    /** 临时副本清理失败记录运维错误，不删除其他对象。 */
    private void cleanup(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException error) {
            LOG.error("文件物理清理临时副本未移除 error_type={}", error.getClass().getSimpleName());
        }
    }
}
