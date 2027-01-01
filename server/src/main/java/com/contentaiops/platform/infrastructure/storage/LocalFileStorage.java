package com.contentaiops.platform.infrastructure.storage;

import com.contentaiops.platform.application.port.out.file.FileStorage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** 本地文件系统存储适配器，通过临时文件原子替换避免读到半写内容。 */
public final class LocalFileStorage implements FileStorage {
    /** 唯一的原件根目录，运行中丢失后须由运维恢复，不能在父卷上重建。 */
    private final Path root;

    /** 使用绝对规范化根目录初始化存储，防止相对路径穿越到工作目录外。 */
    public LocalFileStorage(Path root) {
        this(root, true);
    }

    /** 本地开发时仅在初始化阶段创建根目录，生产环境要求事先完成挂载。 */
    public LocalFileStorage(Path root, boolean initialize) {
        this.root = root.toAbsolutePath().normalize();
        if (initialize) {
            try {
                Files.createDirectories(this.root);
            } catch (IOException | SecurityException failure) {
                // 就绪探针会持续检查，允许修复挂载后直接恢复。
                org.slf4j.LoggerFactory.getLogger(LocalFileStorage.class)
                        .warn(
                                "event=storage_init state=DOWN error_type={}",
                                failure.getClass().getSimpleName());
            }
        }
    }

    /** 检查根目录是否可读，避免把整卷丢失误判成多次单文件故障。 */
    @Override
    public boolean readable() {
        return Files.isDirectory(root) && Files.isReadable(root);
    }

    /** 将源临时文件复制到根目录内的目标对象键。 */
    @Override
    public void put(String objectKey, Path source) throws IOException {
        Path target = resolve(objectKey);
        Path parent = target.getParent();
        // 仅逐层创建根目录以下的目录，挂载在检查后消失也不会递归补建根目录。
        Path current = root;
        for (Path part : root.relativize(parent)) {
            if (part.toString().isEmpty()) continue;
            current = current.resolve(part);
            if (Files.isDirectory(current)) continue;
            try {
                Files.createDirectory(current);
            } catch (java.nio.file.FileAlreadyExistsException concurrent) {
                if (!Files.isDirectory(current)) throw concurrent;
            }
        }
        Path temporary = Files.createTempFile(parent, "object-", ".tmp");
        try {
            try (InputStream input = Files.newInputStream(source)) {
                Files.copy(input, temporary, StandardCopyOption.REPLACE_EXISTING);
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** 判断对象键对应的普通文件是否存在。 */
    @Override
    public boolean exists(String objectKey) throws IOException {
        return Files.isRegularFile(resolve(objectKey));
    }

    /** 打开对象键对应的只读内容流。 */
    @Override
    public InputStream open(String objectKey) throws IOException {
        return Files.newInputStream(resolve(objectKey));
    }

    /** 直接定位到播放位置，避免拖动进度条时读取之前的全部字节。 */
    @Override
    public byte[] readRange(String objectKey, long expectedSize, long offset, int length) throws IOException {
        if (offset < 0 || length <= 0 || expectedSize < length || offset > expectedSize - length)
            throw new IllegalArgumentException("文件片段超出范围");
        try (var channel = Files.newByteChannel(resolve(objectKey))) {
            if (channel.size() != expectedSize) throw new IOException("原件大小发生变化");
            channel.position(offset);
            var buffer = ByteBuffer.allocate(length);
            while (buffer.hasRemaining()) {
                if (channel.read(buffer) < 0) throw new IOException("原件片段不完整");
            }
            return buffer.array();
        }
    }

    /** 幂等删除对象文件。 */
    @Override
    public void delete(String objectKey) throws IOException {
        Files.deleteIfExists(resolve(objectKey));
    }

    /** 解析对象键并拒绝任何越出存储根目录的路径。 */
    private Path resolve(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new IllegalArgumentException("对象键不能为空");
        }
        Path resolved = root.resolve(objectKey).normalize();
        if (!resolved.startsWith(root) || resolved.equals(root)) {
            throw new IllegalArgumentException("对象键越出了存储根目录");
        }
        return resolved;
    }
}
