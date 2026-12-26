package com.contentaiops.platform.interfaces.rest.importing;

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

import com.contentaiops.platform.application.importing.ImportApplicationService;
import com.contentaiops.platform.application.importing.ImportJobDetail;
import com.contentaiops.platform.application.importing.ImportRowDecision;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.pagination.PageResult;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.importing.ImportJob;
import com.contentaiops.platform.domain.importing.ImportRow;
import com.contentaiops.platform.domain.importing.ImportSuggestion;
import com.contentaiops.platform.domain.upload.ConfirmAction;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class ImportControllerTest {
    private static final UUID WORKSPACE_ID = UUID.randomUUID();
    private static final UUID BATCH_ID = UUID.randomUUID();
    private static final UUID ACTOR_ID = UUID.randomUUID();
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    @Mock
    private ImportApplicationService service;

    @Mock
    private CurrentUser currentUser;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new ImportController(service, currentUser, new ObjectMapper().findAndRegisterModules()))
                .build();
        when(currentUser.requireId()).thenReturn(ACTOR_ID);
    }

    @Test
    void createsPreviewFromMultipartWithBatchAndMapping() throws Exception {
        ImportJobDetail detail = detail();
        when(service.create(eq(WORKSPACE_ID), eq(BATCH_ID), any(), eq(Map.of("title", "标题")), eq(ACTOR_ID), any()))
                .thenReturn(detail);
        byte[] csv = "标题,类型,文件名\n产品手册,guide,manual.pdf\n".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile file = new MockMultipartFile("file", "import.csv", "text/csv", csv);

        mockMvc.perform(multipart("/api/v1/workspaces/{workspaceId}/import-jobs", WORKSPACE_ID)
                        .file(file)
                        .param("batchId", BATCH_ID.toString())
                        .param("mapping", "{\"title\":\"标题\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PREVIEW"))
                .andExpect(jsonPath("$.data.batchId").value(BATCH_ID.toString()))
                .andExpect(jsonPath("$.data.rows[0].rowNo").value(2))
                .andExpect(jsonPath("$.data.rows[0].suggestedResult").value("CREATE_ASSET"))
                .andExpect(jsonPath("$.data.rows[0].plannedWrites[0]").value("ASSET"))
                .andExpect(jsonPath("$.data.rows[0].plannedWrites[1]").value("ASSET_VERSION"));
        ArgumentCaptor<com.contentaiops.platform.application.file.FileUploadCommand> command =
                ArgumentCaptor.forClass(com.contentaiops.platform.application.file.FileUploadCommand.class);
        verify(service)
                .create(
                        eq(WORKSPACE_ID),
                        eq(BATCH_ID),
                        command.capture(),
                        eq(Map.of("title", "标题")),
                        eq(ACTOR_ID),
                        any());
        org.junit.jupiter.api.Assertions.assertEquals(
                "import.csv", command.getValue().originalName());
        org.junit.jupiter.api.Assertions.assertEquals(
                csv.length, command.getValue().declaredSizeBytes());
    }

    @Test
    void confirmPassesRowDecisions() throws Exception {
        ImportJobDetail detail = detail();
        ImportJob job = detail.job();
        when(service.confirm(
                        eq(WORKSPACE_ID),
                        eq(job.id()),
                        eq(List.of(new ImportRowDecision(2, ConfirmAction.SKIP, null, null))),
                        eq(ACTOR_ID),
                        any()))
                .thenReturn(detail);

        mockMvc.perform(post(
                                "/api/v1/workspaces/{workspaceId}/import-jobs/{importJobId}/confirm",
                                WORKSPACE_ID,
                                job.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decisions\":[{\"rowNo\":2,\"action\":\"SKIP\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(job.id().toString()))
                .andExpect(jsonPath("$.data.rows[0].resultStatus").value("PENDING"));
    }

    @Test
    void confirmWithoutBodyUsesPreviewSuggestions() throws Exception {
        ImportJobDetail detail = detail();
        ImportJob job = detail.job();
        when(service.confirm(eq(WORKSPACE_ID), eq(job.id()), isNull(), eq(ACTOR_ID), any()))
                .thenReturn(detail);

        mockMvc.perform(post(
                        "/api/v1/workspaces/{workspaceId}/import-jobs/{importJobId}/confirm", WORKSPACE_ID, job.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PREVIEW"));
    }

    @Test
    void listsAndGetsImportJobs() throws Exception {
        ImportJobDetail detail = detail();
        ImportJob job = detail.job();
        when(service.list(eq(WORKSPACE_ID), isNull(), isNull(), eq(new PageRequest(0, 20)), eq(ACTOR_ID), any()))
                .thenReturn(PageResult.fromFetched(List.of(job), new PageRequest(0, 20)));
        when(service.get(eq(WORKSPACE_ID), eq(job.id()), eq(ACTOR_ID), any())).thenReturn(detail);

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/import-jobs", WORKSPACE_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(job.id().toString()))
                .andExpect(jsonPath("$.data.items[0].totalRows").value(1))
                .andExpect(jsonPath("$.data.hasMore").value(false));
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/import-jobs/{importJobId}", WORKSPACE_ID, job.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].fileKey").value("manual.pdf"));
    }

    private ImportJobDetail detail() {
        List<String> headers = List.of("title", "type_code", "file_key");
        Map<String, String> mapping = Map.of("title", "title", "type_code", "type_code", "file_key", "file_key");
        ImportJob job = ImportJob.preview(
                WORKSPACE_ID, BATCH_ID, "import.csv", 20, "a".repeat(64), headers, mapping, 1, ACTOR_ID, NOW);
        ImportRow row = ImportRow.preview(
                WORKSPACE_ID,
                job.id(),
                2,
                "IMP-001",
                Map.of("title", "产品手册"),
                "产品手册",
                "guide",
                "manual.pdf",
                "",
                List.of(),
                "自制",
                "LIC-001",
                "2027-04-01",
                "2027-04-30",
                null,
                null,
                null,
                null,
                "",
                List.of(),
                List.of(),
                List.of(),
                "",
                "",
                ConfirmAction.CREATE_ASSET,
                ImportSuggestion.CREATE_ASSET,
                null,
                NOW);
        return new ImportJobDetail(job, List.of(row));
    }
}
