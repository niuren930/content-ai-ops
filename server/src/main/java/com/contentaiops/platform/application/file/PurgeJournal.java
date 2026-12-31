package com.contentaiops.platform.application.file;

import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.application.port.out.file.FileStorage;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.FileLifecycleStatus;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.UUID;
import org.springframework.transaction.support.TransactionTemplate;

/** 清理日志只保存原始字节。数据库决定清理是否提交，副本文件名不能指定恢复目标路径。 */
public final class PurgeJournal {
    /** 持久存储根目录内的独立保留目录。 */
    private final Path directory;

    /** 使用独立目录，正常启动不遍历业务对象。 */
    public PurgeJournal(Path directory) {
        this.directory = directory.toAbsolutePath().normalize();
    }

    /** 只允许在写入完成、落盘并核验摘要后移除原件。中断复制时原件仍在。 */
    public Path stage(ContentFile file, FileStorage storage) throws IOException {
        // 清理副本只能写在已挂载的原件卷，不允许递归补建丢失的父目录。
        try {
            Files.createDirectory(directory);
        } catch (FileAlreadyExistsException existing) {
            // 并发创建或此前已存在时，仍由下方检查拒绝符号链接和普通文件。
        }
        requireDirectory();
        Path copy = Files.createTempFile(directory, file.workspaceId() + "." + file.id() + ".", ".pending");
        try {
            try (var source = storage.open(file.objectKey());
                    var output = FileChannel.open(copy, StandardOpenOption.WRITE)) {
                source.transferTo(java.nio.channels.Channels.newOutputStream(output));
                output.force(true);
            }
            verifyCopy(file, copy);
            return copy;
        } catch (IOException | RuntimeException failure) {
            Files.deleteIfExists(copy);
            throw failure;
        }
    }

    /** 每份副本独立加锁。恢复只处理字节，不重放业务动作、配额扣减或审计写入。 */
    public void recover(FileStorage storage, ContentFileRepository files, TransactionTemplate tx) {
        if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) return;
        requireDirectory();
        try (var entries = Files.list(directory)) {
            for (Path path : entries.toList()) {
                String[] parts = path.getFileName().toString().split("\\.");
                if (parts.length != 4 || !parts[3].equals("pending"))
                    throw new IllegalStateException("清理目录存在未知对象，请人工核对");
                var ws = UUID.fromString(parts[0]);
                var id = UUID.fromString(parts[1]);
                tx.executeWithoutResult(status -> {
                    files.lockForUse(ws, id);
                    if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return;
                    if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                        throw new IllegalStateException("清理副本类型异常");
                    var file = files.findById(ws, id).orElseThrow();
                    try {
                        if (file.lifecycleStatus() == FileLifecycleStatus.DELETED) {
                            if (storage.exists(file.objectKey())) throw new IllegalStateException("已清理对象仍存在，请人工核对");
                        } else {
                            if (!storage.exists(file.objectKey())) {
                                verifyCopy(file, path);
                                storage.put(file.objectKey(), path);
                            }
                            try (var restored = storage.open(file.objectKey())) {
                                FileIntakeService.verifyBytes(file, restored);
                            }
                        }
                        Files.deleteIfExists(path);
                    } catch (IOException error) {
                        throw new IllegalStateException("物理清理恢复失败，保留副本 " + id, error);
                    }
                });
            }
        } catch (IOException error) {
            throw new IllegalStateException("无法读取持久清理目录", error);
        }
    }

    /** 不允许跟随链接进入其他目录。 */
    private void requireDirectory() {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) throw new IllegalStateException("清理目录不可用");
    }

    /** 原件缺失时，只能恢复与当前空间记录匹配的完整副本。 */
    private static void verifyCopy(ContentFile file, Path copy) throws IOException {
        try (var input = Files.newInputStream(copy, LinkOption.NOFOLLOW_LINKS)) {
            FileIntakeService.verifyBytes(file, input);
        }
    }
}
