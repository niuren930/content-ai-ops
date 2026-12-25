package com.contentaiops.platform.infrastructure.storage;

import com.contentaiops.platform.application.port.out.file.FileStorage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** 本地文件系统存储适配器，通过临时文件原子替换避免读到半写内容。 */
public final class LocalFileStorage implements FileStorage {
    private final Path root;

    /** 使用绝对规范化根目录初始化存储，防止相对路径穿越到工作目录外。 */
    public LocalFileStorage(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    /** 将源临时文件复制到根目录内的目标对象键。 */
    @Override
    public void put(String objectKey, Path source) throws IOException {
        Path target = resolve(objectKey);
        Path parent = target.getParent();
        Files.createDirectories(parent);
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
