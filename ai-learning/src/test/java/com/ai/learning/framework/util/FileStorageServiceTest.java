package com.ai.learning.framework.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FileStorageServiceTest {
    @TempDir
    Path root;

    @Test
    void storesCompleteMultipartFileAndSupportsLegacyPathDeletion() throws IOException {
        var storage = storage();
        byte[] sample = {1, 3, 5, 7};
        var file = new MockMultipartFile("paperFiles", "scan.JPEG", "image/jpeg", sample);
        Path saved = Path.of(storage.saveFile(file, "practice/tenant-1/2026/11/28/user-1/batch/paper"));
        assertArrayEquals(sample, Files.readAllBytes(saved));
        assertEquals("paper", saved.getParent().getFileName().toString());
        try (var files = Files.list(saved.getParent())) {
            assertEquals(1, files.count());
        }

        Path legacy = Files.createDirectories(root.resolve("旧目录")).resolve("scan.png");
        Files.write(legacy, sample);
        storage.deleteStoredFile(legacy.toString());
        assertFalse(Files.exists(legacy));
    }

    @Test
    void excludesPartialFileWhenTransferFails() throws IOException {
        var file = new MockMultipartFile("paper", "test.jpg", "image/jpeg", new byte[]{1}) {
            @Override
            public void transferTo(java.io.File destination) throws IOException {
                Files.write(destination.toPath(), new byte[]{1});
                throw new IOException("transfer failed");
            }
        };
        assertThrows(IOException.class, () -> storage().saveFile(file, "paper"));
        try (var files = Files.list(root.resolve("paper"))) {
            assertEquals(0, files.count());
        }
    }

    private FileStorageService storage() {
        var storage = new FileStorageService();
        ReflectionTestUtils.setField(storage, "basePath", root.toString());
        return storage;
    }
}
