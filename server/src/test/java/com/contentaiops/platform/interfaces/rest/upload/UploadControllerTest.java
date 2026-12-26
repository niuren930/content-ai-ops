package com.contentaiops.platform.interfaces.rest.upload;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.upload.UploadApplicationService;
import com.contentaiops.platform.application.upload.UploadJobDetail;
import com.contentaiops.platform.domain.upload.ConfirmAction;
import com.contentaiops.platform.domain.upload.UploadJob;
import com.contentaiops.platform.domain.upload.UploadJobStatus;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class UploadControllerTest {
    private static final UUID WORKSPACE_ID = UUID.randomUUID();
    private static final UUID ACTOR_ID = UUID.randomUUID();
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    @Mock
    private UploadApplicationService service;

    @Mock
    private CurrentUser currentUser;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new UploadController(service, currentUser))
                .build();
        when(currentUser.requireId()).thenReturn(ACTOR_ID);
    }

    @Test
    void uploadsMultipartFileAndReturnsPrecheckJob() throws Exception {
        UploadJob job = readyJob();
        when(service.upload(eq(WORKSPACE_ID), isNull(), any(), eq(ACTOR_ID), any()))
                .thenReturn(new UploadJobDetail(job, "NOT_SCANNED", List.of()));
        MockMultipartFile file =
                new MockMultipartFile("file", "guide.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/v1/workspaces/{workspaceId}/upload-jobs", WORKSPACE_ID)
                        .file(file))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("READY_FOR_CONFIRM"))
                .andExpect(jsonPath("$.data.originalName").value("guide.txt"))
                .andExpect(jsonPath("$.data.fileSecurityStatus").value("NOT_SCANNED"));
    }

    @Test
    void confirmPassesActionTitleAndAssetToService() throws Exception {
        UploadJob confirmed = UploadJob.reconstitute(
                UUID.randomUUID(),
                WORKSPACE_ID,
                UUID.randomUUID(),
                UploadJobStatus.IMPORTED,
                "guide.txt",
                5,
                "text/plain",
                "text/plain",
                "text/plain",
                "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
                UUID.randomUUID(),
                null,
                "",
                "",
                ConfirmAction.CREATE_ASSET,
                UUID.randomUUID(),
                null,
                ACTOR_ID,
                NOW,
                NOW,
                1L);
        when(service.confirm(
                        eq(WORKSPACE_ID),
                        eq(confirmed.id()),
                        eq(ConfirmAction.CREATE_ASSET),
                        isNull(),
                        eq("复习指南"),
                        isNull(),
                        isNull(),
                        eq(ACTOR_ID),
                        any()))
                .thenReturn(new UploadJobDetail(confirmed, "CLEAN", List.of()));

        mockMvc.perform(post(
                                "/api/v1/workspaces/{workspaceId}/upload-jobs/{jobId}/confirm",
                                WORKSPACE_ID,
                                confirmed.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"CREATE_ASSET\",\"title\":\"复习指南\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IMPORTED"))
                .andExpect(jsonPath("$.data.confirmAction").value("CREATE_ASSET"));
        verify(service)
                .confirm(
                        eq(WORKSPACE_ID),
                        eq(confirmed.id()),
                        eq(ConfirmAction.CREATE_ASSET),
                        isNull(),
                        eq("复习指南"),
                        isNull(),
                        isNull(),
                        eq(ACTOR_ID),
                        any());
    }

    @Test
    void listsBatchesForQueueAndCsvImportSelection() throws Exception {
        var batch = com.contentaiops.platform.domain.upload.UploadBatch.create(WORKSPACE_ID, ACTOR_ID, NOW);
        when(service.listBatches(
                        eq(WORKSPACE_ID),
                        eq(new com.contentaiops.platform.application.pagination.PageRequest(0, 20)),
                        eq(ACTOR_ID),
                        any()))
                .thenReturn(com.contentaiops.platform.application.pagination.PageResult.fromFetched(
                        List.of(batch), new com.contentaiops.platform.application.pagination.PageRequest(0, 20)));

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/upload-batches", WORKSPACE_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(batch.id().toString()))
                .andExpect(jsonPath("$.data.hasMore").value(false));
    }

    @Test
    void cancelReturnsCancelledJob() throws Exception {
        UploadJob job = readyJob();
        when(service.cancel(eq(WORKSPACE_ID), eq(job.id()), eq(ACTOR_ID), any()))
                .thenReturn(new UploadJobDetail(job, null, List.of()));

        mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/upload-jobs/{jobId}/cancel", WORKSPACE_ID, job.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(job.id().toString()));
    }

    private UploadJob readyJob() {
        return UploadJob.ready(
                WORKSPACE_ID,
                UUID.randomUUID(),
                "guide.txt",
                "text/plain",
                ACTOR_ID,
                NOW,
                UUID.randomUUID(),
                5,
                "text/plain",
                "text/plain",
                "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
                null);
    }
}
