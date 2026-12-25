package com.contentaiops.platform.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.domain.asset.Asset;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PlatformFlowIT {
    private static final Path STORAGE_ROOT = createStorageRoot();

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("content-ai-ops.storage.root", () -> STORAGE_ROOT.toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AssetRepository assets;

    @Autowired
    private Clock clock;

    @Autowired
    private Flyway flyway;

    @AfterAll
    static void deleteTemporaryStorage() throws IOException {
        if (!Files.exists(STORAGE_ROOT)) {
            return;
        }
        try (var paths = Files.walk(STORAGE_ROOT)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // 测试临时目录清理失败不影响断言结果。
                }
            });
        }
    }

    @Test
    void applicationStartsAndAppliesAllMigrations() throws Exception {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success = true", Integer.class);
        Boolean validated = jdbcTemplate.queryForObject(
                "SELECT convalidated FROM pg_constraint WHERE conname = 'asset_status_check'", Boolean.class);

        assertThat(applied).isGreaterThanOrEqualTo(5);
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(validated).isTrue();

        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("UP"));
    }

    @Test
    void readEndpointsAuditWithoutWritingThroughReadOnlyTransaction() throws Exception {
        String token = registerAndLogin("reader");
        String workspaceId = createWorkspace(token, "Reader workspace");

        mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/assets", workspaceId)
                        .header("satoken", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"First asset\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets", workspaceId)
                        .header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.page").value(0))
                .andExpect(jsonPath("$.data.size").value(20));

        MvcResult auditResult = mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/audit", workspaceId)
                        .header("satoken", token)
                        .param("page", "0")
                        .param("size", "100"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode events = objectMapper
                .readTree(auditResult.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data")
                .path("items");

        assertThat(events.findValuesAsText("action")).contains("ASSET_CREATE", "ASSET_LIST");
    }

    @Test
    void tenantIsolationRejectsMembersOfOtherWorkspaces() throws Exception {
        String ownerToken = registerAndLogin("owner");
        String outsiderToken = registerAndLogin("outsider");
        String workspaceId = createWorkspace(ownerToken, "Private workspace");

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets", workspaceId)
                        .header("satoken", ownerToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets", workspaceId)
                        .header("satoken", outsiderToken))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void validationErrorsUseChineseMessages() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"\",\"password\":\"password123\",\"displayName\":\"测试用户\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value(ErrorMessages.USERNAME_REQUIRED));
    }

    @Test
    void assetListAppliesPageAndSize() throws Exception {
        String token = registerAndLogin("pagination");
        String workspaceId = createWorkspace(token, "Pagination workspace");
        for (int index = 0; index < 3; index++) {
            mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/assets", workspaceId)
                            .header("satoken", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"Asset " + index + "\"}"))
                    .andExpect(status().isCreated());
        }

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets", workspaceId)
                        .header("satoken", token)
                        .param("page", "0")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.hasMore").value(true));

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets", workspaceId)
                        .header("satoken", token)
                        .param("page", "1")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.hasMore").value(false));
    }

    @Test
    void staleAssetVersionCannotOverwriteNewerStateOrCrossWorkspace() throws Exception {
        String token = registerAndLogin("concurrent");
        String workspaceId = createWorkspace(token, "Concurrent workspace");
        String secondWorkspaceId = createWorkspace(token, "Second workspace");

        mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/assets", workspaceId)
                        .header("satoken", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Concurrent asset\"}"))
                .andExpect(status().isCreated());
        List<Asset> assetList = assets.findByWorkspace(UUID.fromString(workspaceId), 0L, 100);
        Asset original = assetList.getFirst();

        Asset firstUpdate =
                assets.findById(original.workspaceId(), original.id()).orElseThrow();
        Asset staleUpdate =
                assets.findById(original.workspaceId(), original.id()).orElseThrow();
        OffsetDateTime now = OffsetDateTime.now(clock);

        firstUpdate.publish(now);
        Asset published = assets.update(firstUpdate);
        assertThat(published.lockVersion()).isEqualTo(original.lockVersion() + 1);

        staleUpdate.publish(now.plusSeconds(1));
        assertThatThrownBy(() -> assets.update(staleUpdate)).isInstanceOf(ApplicationExceptions.Conflict.class);

        assertThat(assets.findById(UUID.fromString(secondWorkspaceId), original.id()))
                .isEmpty();
        Asset crossWorkspace = Asset.reconstitute(
                original.id(),
                UUID.fromString(secondWorkspaceId),
                original.title(),
                original.status(),
                original.createdAt(),
                original.updatedAt(),
                original.lockVersion());
        assertThatThrownBy(() -> assets.update(crossWorkspace)).isInstanceOf(ApplicationExceptions.Conflict.class);
    }

    @Test
    void assetFilesUploadDeduplicateListAndDownload() throws Exception {
        String token = registerAndLogin("files");
        String workspaceId = createWorkspace(token, "Files workspace");
        String firstAssetId = createAsset(token, workspaceId, "First lesson");
        String secondAssetId = createAsset(token, workspaceId, "Second lesson");
        byte[] content = "hello".getBytes(StandardCharsets.UTF_8);

        MvcResult firstUpload = uploadFile(
                        token,
                        workspaceId,
                        firstAssetId,
                        "C:\\fakepath\\lesson.txt",
                        "text/plain; charset=UTF-8",
                        content)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.originalName").value("lesson.txt"))
                .andExpect(jsonPath("$.data.mimeType").value("text/plain"))
                .andExpect(jsonPath("$.data.sizeBytes").value(5))
                .andExpect(jsonPath("$.data.sha256")
                        .value("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"))
                .andExpect(jsonPath("$.data.uploadStatus").value("UPLOADED"))
                .andExpect(jsonPath("$.data.securityStatus").value("NOT_SCANNED"))
                .andExpect(jsonPath("$.data.contentProcessingStatus").value("NOT_STARTED"))
                .andReturn();
        String fileId = dataValue(firstUpload, "fileId");

        uploadFile(token, workspaceId, firstAssetId, "again.txt", "text/plain", content)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.fileId").value(fileId));
        uploadFile(token, workspaceId, secondAssetId, "copy.txt", "text/plain", content)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.fileId").value(fileId));

        Integer storedObjects = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM file_object WHERE workspace_id = ?", Integer.class, UUID.fromString(workspaceId));
        assertThat(storedObjects).isEqualTo(1);

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets/{assetId}/files", workspaceId, firstAssetId)
                        .header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].fileId").value(fileId))
                .andExpect(jsonPath("$.data.items[0].originalName").value("lesson.txt"));

        MvcResult download = mockMvc.perform(
                        get("/api/v1/workspaces/{workspaceId}/files/{fileId}/content", workspaceId, fileId)
                                .header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                .andReturn();
        assertThat(download.getResponse().getContentAsByteArray()).isEqualTo(content);

        MvcResult auditResult = mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/audit", workspaceId)
                        .header("satoken", token)
                        .param("page", "0")
                        .param("size", "100"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode events = objectMapper
                .readTree(auditResult.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data")
                .path("items");
        assertThat(events.findValuesAsText("action")).contains("FILE_UPLOAD", "FILE_LIST", "FILE_DOWNLOAD");
    }

    @Test
    void fileEndpointsEnforceWorkspaceAndValidationBoundaries() throws Exception {
        String ownerToken = registerAndLogin("file-owner");
        String outsiderToken = registerAndLogin("file-outsider");
        String workspaceId = createWorkspace(ownerToken, "Private files");
        String secondWorkspaceId = createWorkspace(ownerToken, "Second files");
        String assetId = createAsset(ownerToken, workspaceId, "Private lesson");
        byte[] content = "private".getBytes(StandardCharsets.UTF_8);
        MvcResult upload = uploadFile(ownerToken, workspaceId, assetId, "private.txt", "text/plain", content)
                .andExpect(status().isCreated())
                .andReturn();
        String fileId = dataValue(upload, "fileId");

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/files/{fileId}/content", workspaceId, fileId)
                        .header("satoken", outsiderToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/files/{fileId}/content", secondWorkspaceId, fileId)
                        .header("satoken", ownerToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets/{assetId}/files", secondWorkspaceId, assetId)
                        .header("satoken", ownerToken))
                .andExpect(status().isNotFound());

        uploadFile(ownerToken, workspaceId, assetId, "empty.txt", "text/plain", new byte[0])
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(ErrorMessages.FILE_EMPTY));

        mockMvc.perform(multipart("/api/v1/workspaces/{workspaceId}/assets/{assetId}/files", workspaceId, assetId)
                        .header("satoken", ownerToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(ErrorMessages.FILE_REQUIRED));
    }

    private org.springframework.test.web.servlet.ResultActions uploadFile(
            String token, String workspaceId, String assetId, String originalName, String contentType, byte[] content)
            throws Exception {
        MockMultipartFile upload = new MockMultipartFile("file", originalName, contentType, content);
        return mockMvc.perform(
                multipart("/api/v1/workspaces/{workspaceId}/assets/{assetId}/files", workspaceId, assetId)
                        .file(upload)
                        .header("satoken", token));
    }

    private String createAsset(String token, String workspaceId, String title) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/assets", workspaceId)
                        .header("satoken", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return dataValue(result, "id");
    }

    private String dataValue(MvcResult result, String field) throws Exception {
        return objectMapper
                .readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data")
                .path(field)
                .asText();
    }

    private static Path createStorageRoot() {
        try {
            return Files.createTempDirectory("content-ai-ops-it-storage-");
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private String registerAndLogin(String prefix) throws Exception {
        String username = prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
        String password = "password123";

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
                                {"username":"%s","password":"%s","displayName":"%s"}
                                """
                                        .formatted(username, password, prefix)))
                .andExpect(status().isCreated());

        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
                                {"username":"%s","password":"%s"}
                                """
                                        .formatted(username, password)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper
                .readTree(login.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data")
                .path("token")
                .asText();
    }

    private String createWorkspace(String token, String name) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/workspaces")
                        .header("satoken", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
                                {"name":"%s","timezone":"UTC"}
                                """
                                        .formatted(name)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper
                .readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data")
                .path("id")
                .asText();
    }
}
