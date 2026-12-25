package com.contentaiops.platform.interfaces.rest.file;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.contentaiops.platform.application.file.AssetFileApplicationService;
import com.contentaiops.platform.application.file.DownloadedFile;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.ContentProcessingStatus;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.file.UploadStatus;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class AssetFileControllerTest {
    private static final UUID WORKSPACE_ID = UUID.randomUUID();
    private static final UUID ACTOR_ID = UUID.randomUUID();

    @Mock
    private AssetFileApplicationService service;

    @Mock
    private CurrentUser currentUser;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new AssetFileController(service, currentUser))
                .build();
        when(currentUser.requireId()).thenReturn(ACTOR_ID);
    }

    @Test
    void downloadsBinaryWithAttachmentHeadersAndNosniff() throws Exception {
        UUID fileId = UUID.randomUUID();
        ContentFile file = ContentFile.reconstitute(
                fileId,
                WORKSPACE_ID,
                "课程 资料.html",
                5,
                "text/html",
                "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
                "objects/file.bin",
                UploadStatus.UPLOADED,
                SecurityStatus.NOT_SCANNED,
                ContentProcessingStatus.NOT_STARTED,
                1,
                OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        byte[] bytes = "hello".getBytes(StandardCharsets.UTF_8);
        when(service.download(any(), any(), any(), any()))
                .thenReturn(new DownloadedFile(file, new ByteArrayInputStream(bytes)));

        var result = mockMvc.perform(
                        get("/api/v1/workspaces/{workspaceId}/files/{fileId}/content", WORKSPACE_ID, fileId))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                .andReturn();

        byte[] body = result.getResponse().getContentAsByteArray();
        assertEquals("hello", new String(body, StandardCharsets.UTF_8));
        assertTrue(result.getResponse().getContentType().startsWith("text/html"));
    }
}
