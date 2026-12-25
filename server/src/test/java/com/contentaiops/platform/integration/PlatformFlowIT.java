package com.contentaiops.platform.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.domain.asset.Asset;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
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
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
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

    @Test
    void applicationStartsAndAppliesAllMigrations() throws Exception {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success = true", Integer.class);
        Boolean validated = jdbcTemplate.queryForObject(
                "SELECT convalidated FROM pg_constraint WHERE conname = 'asset_status_check'", Boolean.class);

        assertThat(applied).isGreaterThanOrEqualTo(4);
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
