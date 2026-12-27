package com.contentaiops.platform.file;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.file.TransactionalFileRemoval;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.domain.file.ContentFile;
import java.io.*;
import java.nio.file.*;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.*;

/** 存储删除失败时仍执行事务回滚恢复，不能误报清理成功。 */
class TransactionalFileRemovalTest {
    /** 模拟删除部分成功后抛错，回滚仍用完整副本恢复字节。 */
    @Test
    void restoresBackupWhenStorageDeleteFails() throws Exception {
        FileStorage storage = mock(FileStorage.class);
        byte[] original = "original bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(storage.open("object")).thenReturn(new ByteArrayInputStream(original));
        doThrow(new IOException("删除失败")).when(storage).delete("object");
        doAnswer(call -> {
                    assertThat(Files.readAllBytes(call.getArgument(1, Path.class)))
                            .isEqualTo(original);
                    return null;
                })
                .when(storage)
                .put(eq("object"), any(Path.class));
        var file = ContentFile.create(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "old.txt",
                original.length,
                "text/plain",
                "a".repeat(64),
                "object",
                OffsetDateTime.now());
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var removal = new TransactionalFileRemoval(storage);
            assertThatThrownBy(() -> removal.remove(file)).isInstanceOf(ApplicationExceptions.StorageFailure.class);
            for (var sync : TransactionSynchronizationManager.getSynchronizations())
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            verify(storage).put(eq("object"), any(Path.class));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
    /** 仅开启同步而未开启真实事务时，不能进行不可逆的存储删除。 */
    @Test
    void requiresAnActualTransactionBeforeTouchingStorage() {
        var storage = mock(FileStorage.class);
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThatThrownBy(() -> new TransactionalFileRemoval(storage).remove(fileForTest()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("物理清理必须在业务事务内执行");
            verifyNoInteractions(storage);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
    /** 提交结果未知既不能恢复字节复活墓碑，也不能清理最后的回滚副本。 */
    @Test
    void keepsBackupWithoutRestoringWhenCommitOutcomeIsUnknown() throws Exception {
        var storage = mock(FileStorage.class);
        byte[] original = "unknown commit bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(storage.open("object")).thenReturn(new ByteArrayInputStream(original));
        var file = fileForTest();
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            new TransactionalFileRemoval(storage).remove(file);
            for (var sync : TransactionSynchronizationManager.getSynchronizations())
                sync.afterCompletion(TransactionSynchronization.STATUS_UNKNOWN);
            verify(storage).delete("object");
            verify(storage, never()).put(anyString(), any(Path.class));
            try (var paths = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
                var backups = paths.filter(path ->
                                path.getFileName().toString().startsWith("content-ai-ops-purge-" + file.id() + "-"))
                        .toList();
                assertThat(backups).hasSize(1);
                for (var backup : backups) {
                    try {
                        assertThat(Files.readAllBytes(backup)).isEqualTo(original);
                    } finally {
                        Files.deleteIfExists(backup);
                    }
                }
            }
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
    /** 合成唯一文件身份，以便定位当前测试产生的隔离回滚副本。 */
    private ContentFile fileForTest() {
        return ContentFile.create(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "old.txt",
                5,
                "text/plain",
                "a".repeat(64),
                "object",
                OffsetDateTime.now());
    }
}
