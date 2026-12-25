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

    @Test
    void rejectsKeysEscapingStorageRoot() throws Exception {
        Path source = temporaryDirectory.resolve("source.txt");
        Files.writeString(source, "hello", StandardCharsets.UTF_8);
        LocalFileStorage storage = new LocalFileStorage(temporaryDirectory.resolve("objects"));

        assertThrows(IllegalArgumentException.class, () -> storage.put("../escape.bin", source));
        assertThrows(IllegalArgumentException.class, () -> storage.open("../escape.bin"));
    }
}
