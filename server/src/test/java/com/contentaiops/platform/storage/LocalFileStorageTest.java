package com.contentaiops.platform.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.contentaiops.platform.infrastructure.storage.LocalFileStorage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalFileStorageTest {
    @TempDir
    private Path temporaryDirectory;

    @Test
    void storesReadsOverwritesAndDeletesObjectsInsideRoot() throws Exception {
        Path source = temporaryDirectory.resolve("source.txt");
        Files.writeString(source, "hello", StandardCharsets.UTF_8);
        LocalFileStorage storage = new LocalFileStorage(temporaryDirectory.resolve("objects"));

        String key = "workspaces/workspace-1/objects/file-1.bin";
        storage.put(key, source);
        assertTrue(storage.exists(key));
        try (var input = storage.open(key)) {
            assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8), input.readAllBytes());
        }

        Files.writeString(source, "updated", StandardCharsets.UTF_8);
        storage.put(key, source);
        try (var input = storage.open(key)) {
            assertArrayEquals("updated".getBytes(StandardCharsets.UTF_8), input.readAllBytes());
        }

        storage.delete(key);
        storage.delete(key);
        assertFalse(storage.exists(key));
    }

    /** 超过 32 位的稀疏文件定位不应读取前缀，大小变动必须拒绝。 */
    @Test
    void seeksToLargeOffsetsAndRejectsSizeChanges() throws Exception {
        var storage = new LocalFileStorage(temporaryDirectory);
        long offset = 3L * 1024 * 1024 * 1024;
        try (var data =
                new java.io.RandomAccessFile(temporaryDirectory.resolve("movie").toFile(), "rw")) {
            data.seek(offset);
            data.write(new byte[] {1, 2, 3, 4});
        }
        assertArrayEquals(new byte[] {2, 3}, storage.readRange("movie", offset + 4, offset + 1, 2));
        assertThrows(java.io.IOException.class, () -> storage.readRange("movie", offset + 5, offset + 1, 2));
        assertThrows(IllegalArgumentException.class, () -> storage.readRange("movie", offset + 4, offset + 3, 2));
        assertThrows(IllegalArgumentException.class, () -> storage.readRange("../movie", offset + 4, offset + 1, 2));
    }

    /** 写入和清理都不能在卷消失后把原件重新落到父卷。 */
    @Test
    void missingRootMustBeRestoredBeforeWriting() throws Exception {
        var root = temporaryDirectory.resolve("managed");
        var storage = new LocalFileStorage(root);
        var source = Files.writeString(temporaryDirectory.resolve("incoming"), "sample");
        var journal = new com.contentaiops.platform.application.file.PurgeJournal(root.resolve(".pending-purge"));
        Files.delete(root);
        assertFalse(storage.readable());
        assertThrows(java.nio.file.NoSuchFileException.class, () -> storage.put("space/object", source));
        assertThrows(java.nio.file.NoSuchFileException.class, () -> storage.put("object", source));
        var file = org.mockito.Mockito.mock(com.contentaiops.platform.domain.file.ContentFile.class);
        assertThrows(java.nio.file.NoSuchFileException.class, () -> journal.stage(file, storage));
        assertFalse(Files.exists(root));
        Files.createDirectory(root);
        assertTrue(storage.readable());
        storage.put("space/object", source);
        assertTrue(storage.exists("space/object"));
    }

    @Test
    void rejectsKeysEscapingStorageRoot() throws Exception {
        Path source = temporaryDirectory.resolve("source.txt");
        Files.writeString(source, "hello", StandardCharsets.UTF_8);
        LocalFileStorage storage = new LocalFileStorage(temporaryDirectory.resolve("objects"));

        assertThrows(IllegalArgumentException.class, () -> storage.put("../escape.bin", source));
        assertThrows(IllegalArgumentException.class, () -> storage.open("../escape.bin"));
    }
}
