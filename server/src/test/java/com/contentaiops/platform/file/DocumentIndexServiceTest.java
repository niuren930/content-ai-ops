package com.contentaiops.platform.file;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.contentaiops.platform.application.port.out.file.*;
import com.contentaiops.platform.application.processing.DocumentIndexService;
import com.contentaiops.platform.domain.file.DocumentText;
import java.io.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** 提取失败、存储失联和超限均不能触发业务状态流转。 */
class DocumentIndexServiceTest {
    /** 使用模拟存储和实际校验逻辑。 */
    private final FileStorage storage = mock(FileStorage.class);
    /** 记录提交结果，正文不应出现在失败记录中。 */
    private final TextIndexRepository index = mock(TextIndexRepository.class);
    /** 验证原件校验失败时不能调用解析器。 */
    private final DocumentExtractor extractor = mock(DocumentExtractor.class);
    /** 每项使用独立文件标识。 */
    private TextIndexRepository.Source source(String name, int attempt, long bytes) {
        return new TextIndexRepository.Source(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, name, "text/plain", bytes, "0".repeat(64), attempt);
    }
    /** 存储失联直接结束，过大文件不打开，摘要不符停止解析，失败计次封顶。 */
    @Test
    void verifiesInputBeforeParsingAndCapsRetries() throws Exception {
        var service = new DocumentIndexService(index, storage, extractor);
        assertThat(service.runBatch(8)).isZero();
        verifyNoInteractions(index, extractor);
        var tooLarge = source("large", 1, DocumentText.MAX_BYTES + 1L);
        var changed = source("changed", 1, 3);
        var missing = source("missing", 3, 4);
        when(storage.readable()).thenReturn(true);
        when(index.pending(DocumentText.FORMATS, 8)).thenReturn(List.of(tooLarge, changed, missing));
        when(storage.open("changed")).thenReturn(new ByteArrayInputStream(new byte[] {1, 2, 3}));
        when(storage.open("missing")).thenThrow(new IOException("无法读取"));
        when(index.save(any(), any())).thenReturn(1);
        assertThat(service.runBatch(8)).isEqualTo(3);
        verify(storage, never()).open("large");
        verifyNoInteractions(extractor);
        verify(index).save(tooLarge, new DocumentText(DocumentText.Status.TOO_LARGE, ""));
        verify(index).save(changed, new DocumentText(DocumentText.Status.RETRY, ""));
        verify(index).save(missing, new DocumentText(DocumentText.Status.FAILED, ""));
    }
}
