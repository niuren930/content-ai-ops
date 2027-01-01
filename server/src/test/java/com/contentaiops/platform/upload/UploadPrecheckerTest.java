package com.contentaiops.platform.upload;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.contentaiops.platform.application.file.UploadPrechecker;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UploadPrecheckerTest {
    private final UploadPrechecker prechecker = new UploadPrechecker();

    @TempDir
    Path tempDir;

    @Test
    void acceptsValidTextAndPdfFiles() throws IOException {
        Path text = write("note.txt", "第一行内容\nsecond line".getBytes(StandardCharsets.UTF_8));
        var textResult = prechecker.check("txt", "text/plain", text);
        assertEquals(UploadPrechecker.Outcome.PASSED, textResult.outcome());
        assertEquals("text/plain", textResult.canonicalMimeType());

        Path pdf = write("doc.pdf", "%PDF-1.4\n1 0 obj\n<<>>\nendobj".getBytes(StandardCharsets.US_ASCII));
        var pdfResult = prechecker.check("pdf", "application/pdf", pdf);
        assertEquals(UploadPrechecker.Outcome.PASSED, pdfResult.outcome());
        assertEquals("application/pdf", pdfResult.canonicalMimeType());
    }

    @Test
    void acceptsOfficeZipOnlyWhenStructureMatchesExtension() throws IOException {
        Path docx = writeZip("report.docx", "word/document.xml");
        assertEquals(
                UploadPrechecker.Outcome.PASSED,
                prechecker.check("docx", null, docx).outcome());

        var mismatch = prechecker.check("xlsx", null, docx);
        assertEquals(UploadPrechecker.Outcome.QUARANTINED, mismatch.outcome());
        assertEquals("MIME_MISMATCH", mismatch.failureCode());
    }

    @Test
    void quarantinesEncryptedPdfAndLegacyOfficeContainer() throws IOException {
        Path encrypted = write(
                "locked.pdf", "%PDF-1.7\n1 0 obj\n<< /Encrypt 2 0 R >>\nendobj".getBytes(StandardCharsets.US_ASCII));
        var result = prechecker.check("pdf", "application/pdf", encrypted);
        assertEquals(UploadPrechecker.Outcome.QUARANTINED, result.outcome());
        assertEquals("ENCRYPTED_FILE", result.failureCode());

        byte[] ole = new byte[] {
            (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1, 0, 0
        };
        var legacy = prechecker.check("docx", null, write("legacy.docx", ole));
        assertEquals(UploadPrechecker.Outcome.QUARANTINED, legacy.outcome());
        assertEquals("ENCRYPTED_FILE", legacy.failureCode());
    }

    @Test
    void quarantinesExtensionContentAndDeclaredTypeMismatch() throws IOException {
        byte[] png = new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0};
        var wrongExtension = prechecker.check("jpg", "image/jpeg", write("image.jpg", png));
        assertEquals(UploadPrechecker.Outcome.QUARANTINED, wrongExtension.outcome());
        assertEquals("MIME_MISMATCH", wrongExtension.failureCode());
        assertEquals("image/png", wrongExtension.detectedMimeType());

        var wrongDeclared = prechecker.check("png", "application/pdf", write("image.png", png));
        assertEquals(UploadPrechecker.Outcome.QUARANTINED, wrongDeclared.outcome());
        assertEquals("MIME_MISMATCH", wrongDeclared.failureCode());

        var genericDeclared = prechecker.check("png", "application/octet-stream", write("image2.png", png));
        assertEquals(UploadPrechecker.Outcome.PASSED, genericDeclared.outcome());
    }

    @Test
    void quarantinesBinaryContentDisguisedAsText() throws IOException {
        Path binary = write("fake.txt", new byte[] {0x00, 0x01, 0x02, 0x03});
        var result = prechecker.check("txt", "text/plain", binary);
        assertEquals(UploadPrechecker.Outcome.QUARANTINED, result.outcome());
        assertEquals("MIME_MISMATCH", result.failureCode());
    }

    @Test
    void acceptsLargeChineseTextBeyondHeaderBoundary() throws IOException {
        byte[] large = "复习指南内容".repeat(500).getBytes(StandardCharsets.UTF_8);
        assertTrue(large.length > 8192);
        var result = prechecker.check("txt", "text/plain", write("large.txt", large));
        assertEquals(UploadPrechecker.Outcome.PASSED, result.outcome());
        assertEquals("text/plain", result.canonicalMimeType());
    }

    /** 长空白、名称和引用均可跨缓冲区，普通相似单词不能触发隔离。 */
    @Test
    void checksPdfReferencesAcrossBuffers() throws IOException {
        String header = "%PDF-1.7\n";
        String spaces = " ".repeat(16387);
        for (int split = 0; split <= 8; split++) {
            String prefix = header + " ".repeat(8192 - header.length() - split);
            for (String suffix :
                    new String[] {"<<", " 12" + spaces + "0\r\nR", spaces + "2 0 R/Next", "</Encrypt 2 0 R "}) {
                Path pdf = write("locked.pdf", (prefix + "/Encrypt" + suffix).getBytes(StandardCharsets.US_ASCII));
                assertEquals(
                        "ENCRYPTED_FILE",
                        prechecker.check("pdf", "application/pdf", pdf).failureCode());
            }
            Path plain = write(
                    "plain.pdf",
                    (prefix + "/Encrypt 2 0 Rx /Encrypt2 0 R /Encrypt 2 0R x/Encrypt<< /Encrypt<")
                            .getBytes(StandardCharsets.US_ASCII));
            assertEquals(
                    UploadPrechecker.Outcome.PASSED,
                    prechecker.check("pdf", "application/pdf", plain).outcome());
        }
    }

    @Test
    void treatsLiteralEncryptWordsInRegularPdfAsNotEncrypted() throws IOException {
        Path plain = write(
                "plain.pdf",
                "%PDF-1.4\n1 0 obj\n(see /Encrypt note and /Encrypted words)\nendobj"
                        .getBytes(StandardCharsets.US_ASCII));
        var result = prechecker.check("pdf", "application/pdf", plain);
        assertEquals(UploadPrechecker.Outcome.PASSED, result.outcome());
        assertEquals("application/pdf", result.canonicalMimeType());
    }

    @Test
    void rejectsUnsupportedExtensionAndReportsSupport() throws IOException {
        Path file = write("tool.exe", new byte[] {0x4D, 0x5A});
        var result = prechecker.check("exe", "application/octet-stream", file);
        assertEquals(UploadPrechecker.Outcome.FAILED, result.outcome());
        assertEquals("UNSUPPORTED_EXTENSION", result.failureCode());
        assertTrue(prechecker.supports("pdf"));
        assertFalse(prechecker.supports("exe"));
    }

    private Path write(String name, byte[] bytes) throws IOException {
        Path target = tempDir.resolve(name);
        Files.write(target, bytes);
        return target;
    }

    private Path writeZip(String name, String entryName) throws IOException {
        Path target = tempDir.resolve(name);
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(target))) {
            output.putNextEntry(new ZipEntry(entryName));
            output.write("<xml/>".getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        return target;
    }
}
