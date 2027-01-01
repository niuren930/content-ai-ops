package com.contentaiops.platform.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.application.port.out.asset.AssetRepository;
import com.contentaiops.platform.application.port.out.identity.UserAccountRepository;
import com.contentaiops.platform.application.port.out.security.MalwareScanResult;
import com.contentaiops.platform.application.port.out.security.MalwareScanner;
import com.contentaiops.platform.application.port.out.security.MalwareVerdict;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.processing.FileProcessingCoordinator;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.identity.UserAccount;
import com.contentaiops.platform.domain.workspace.MembershipStatus;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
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
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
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
@Import(PlatformFlowIT.ScannerConfig.class)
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
        registry.add("content-ai-ops.processing.scheduling-enabled", () -> "false");
        // 集成测试使用真实本地规则，不连接外部模型。每个空间允许两次，便于验证超限。
        registry.add("content-ai-ops.metadata.mode", () -> "RULES");
        registry.add("content-ai-ops.metadata.hourly-limit", () -> "2");
        // 锁竞争超过十秒必须使测试失败，防止独立审计等待外层事务时无限挂起。
        registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET lock_timeout = '10s'");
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
    private FileProcessingCoordinator processing;

    @Autowired
    private Clock clock;

    @Autowired
    private com.contentaiops.platform.application.upload.UploadTransferService uploadTransfers;

    @Autowired
    private com.contentaiops.platform.application.upload.UploadSessionService uploadSessions;

    @Autowired
    private com.contentaiops.platform.application.port.out.upload.UploadJobRepository uploadJobsForRecovery;

    /** 测试以固定入口手动驱动恢复，不启用后台扫描调度。 */
    private com.contentaiops.platform.application.upload.UploadRecoveryScheduler uploadRecovery() {
        return new com.contentaiops.platform.application.upload.UploadRecoveryScheduler(
                uploadJobsForRecovery, uploadSessions, clock);
    }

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

    /** 绕过应用层预查，直接验证数据库并发兜底只识别用户名和空间成员的唯一约束。 */
    @Test
    void translatesOnlyKnownIdentityConstraints(
            @Autowired UserAccountRepository users, @Autowired WorkspaceRepository workspaces) {
        var now = OffsetDateTime.now(clock);
        var account = users.save(UserAccount.create("constraint-" + UUID.randomUUID(), "hash", "成员", now));
        assertThatThrownBy(() -> users.save(UserAccount.create(account.username(), "hash", "同名用户", now)))
                .isInstanceOf(ApplicationExceptions.Conflict.class)
                .hasMessage(ErrorMessages.USERNAME_ALREADY_EXISTS);
        var duplicateId =
                new UserAccount(account.id(), "different-" + UUID.randomUUID(), "hash", "主键重复", account.status(), now);
        assertThatThrownBy(() -> users.save(duplicateId)).isInstanceOf(DuplicateKeyException.class);

        var workspace = workspaces.create("约束回归", "Asia/Shanghai", account.id());
        assertThatThrownBy(() -> workspaces.addMember(
                        workspace.id(),
                        account.id(),
                        account.username(),
                        account.displayName(),
                        Set.of(WorkspaceRole.VIEWER),
                        MembershipStatus.ACTIVE))
                .isInstanceOf(ApplicationExceptions.Conflict.class)
                .hasMessage(ErrorMessages.USER_ALREADY_WORKSPACE_MEMBER);
        // 历史成员的 subject 可能不同，此时只触发 (workspace_id, user_id) 唯一约束。
        jdbcTemplate.update(
                "UPDATE membership SET subject = ? WHERE workspace_id = ? AND user_id = ?",
                "legacy",
                workspace.id(),
                account.id());
        assertThatThrownBy(() -> workspaces.addMember(
                        workspace.id(),
                        account.id(),
                        account.username(),
                        account.displayName(),
                        Set.of(WorkspaceRole.VIEWER),
                        MembershipStatus.ACTIVE))
                .isInstanceOf(ApplicationExceptions.Conflict.class)
                .hasMessage(ErrorMessages.USER_ALREADY_WORKSPACE_MEMBER);
        assertThatThrownBy(() -> workspaces.addMember(
                        workspace.id(),
                        UUID.randomUUID(),
                        "missing",
                        "用户不存在",
                        Set.of(WorkspaceRole.VIEWER),
                        MembershipStatus.ACTIVE))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /** 锁定版本候选必须属于对应资产，多资产清单不能产生资产与版本的笛卡尔积。 */
    @Test
    void lockedVersionCandidatesStayBoundToTheirOwningAssets(
            @Autowired com.contentaiops.platform.application.port.out.planning.PlanningCandidateRepository candidates)
            throws Exception {
        String owner = registerAndLogin("locked-candidate-owner");
        String workspace = createWorkspace(owner, "锁定版本归属回归");
        var expected = new java.util.HashMap<UUID, UUID>();
        for (String title : List.of("指南甲", "指南乙")) {
            String asset = createAsset(owner, workspace, title);
            String file = dataValue(
                    uploadFile(
                                    owner,
                                    workspace,
                                    asset,
                                    title + ".txt",
                                    "text/plain",
                                    title.getBytes(StandardCharsets.UTF_8))
                            .andExpect(status().isCreated())
                            .andReturn(),
                    "fileId");
            String version = dataValue(
                    mockMvc.perform(post("/api/v1/workspaces/" + workspace + "/assets/" + asset + "/versions")
                                    .header("satoken", owner)
                                    .header("Idempotency-Key", UUID.randomUUID())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(Map.of(
                                            "content",
                                            Map.of(
                                                    "title",
                                                    title,
                                                    "typeCode",
                                                    "guide",
                                                    "fileIds",
                                                    List.of(file),
                                                    "sourceLicense",
                                                    Map.of())))))
                            .andExpect(status().isCreated())
                            .andReturn(),
                    "id");
            expected.put(UUID.fromString(asset), UUID.fromString(version));
        }
        var actual = candidates.forVersions(UUID.fromString(workspace), Set.copyOf(expected.values()));
        assertThat(actual).hasSize(2);
        assertThat(actual).allSatisfy(candidate -> assertThat(candidate.versionId())
                .isEqualTo(expected.get(candidate.assetId())));
        UUID onlyVersion = expected.values().iterator().next();
        assertThat(candidates.forVersions(UUID.fromString(workspace), Set.of(onlyVersion)))
                .singleElement()
                .satisfies(candidate -> assertThat(candidate.versionId()).isEqualTo(expected.get(candidate.assetId())));
        String otherWorkspace = createWorkspace(owner, "其他候选空间");
        assertThat(candidates.forVersions(UUID.fromString(otherWorkspace), Set.copyOf(expected.values())))
                .isEmpty();
        assertThat(candidates.forVersions(UUID.fromString(workspace), Set.of(UUID.randomUUID())))
                .isEmpty();
    }

    @Test
    void applicationStartsAndAppliesAllMigrations() throws Exception {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success = true", Integer.class);
        Boolean validated = jdbcTemplate.queryForObject(
                "SELECT convalidated FROM pg_constraint WHERE conname = 'asset_status_check'", Boolean.class);

        assertThat(applied).isGreaterThanOrEqualTo(8);
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(validated).isTrue();

        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scanner").value("signature"))
                .andExpect(jsonPath("$.data.processingEnabled").value(false))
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
    void assetSearchFiltersVisibleTitlesBeforePaging() throws Exception {
        String owner = registerAndLogin("search-owner");
        String producer = registerAndLogin("search-producer");
        String workspace = createWorkspace(owner, "检索空间");
        addMember(owner, workspace, producer, List.of("PRODUCER"));
        createAsset(owner, workspace, "A%_0");
        createAsset(producer, workspace, "A%_2");
        createAsset(producer, workspace, "A%_1");
        createAsset(producer, workspace, "AX_0");
        createAsset(owner, createWorkspace(owner, "其他空间"), "A%_0");
        String path = "/api/v1/workspaces/" + workspace + "/assets";
        mockMvc.perform(get(path)
                        .header("satoken", producer)
                        .param("title", " a%_ ")
                        .param("publication", "PENDING")
                        .param("sort", "TITLE")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].title").value("A%_1"))
                .andExpect(jsonPath("$.data.hasMore").value(true));
        mockMvc.perform(get(path).header("satoken", owner).param("title", "a%_"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(3));
        mockMvc.perform(get(path).header("satoken", owner).param("publication", "PUBLISHED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(0));
        mockMvc.perform(get(path).header("satoken", producer).param("sort", "unknown"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void staleAssetLockVersionCannotOverwriteNewerStateOrCrossWorkspace() throws Exception {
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

    /** 真实 PostgreSQL 下核对到期、退避、尝试耗尽和租约边界。测试事务回滚，不留下可领取任务。 */
    @Test
    void instanceQueueCountsOnlyActionableWork(
            @Autowired com.contentaiops.platform.infrastructure.mapper.InstanceQueueMapper queues) throws Exception {
        String owner = registerAndLogin("monitor-queue");
        String ws = createWorkspace(owner, "队列边界");
        String asset = createAsset(owner, ws, "监控样本");
        String file = dataValue(
                uploadFile(owner, ws, asset, "queue.txt", "text/plain", "queue".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        processing.runBatch(100);
        var space = UUID.fromString(ws);
        var fileId = UUID.fromString(file);
        // 以早于其他测试数据的固定时刻观察，避免依赖执行顺序及数据库时钟。
        var now = OffsetDateTime.parse("2001-01-01T00:00:00Z");
        var lease = now.minusMinutes(5);
        var tx = lifecycleTransactions.getTransaction(null);
        try {
            jdbcTemplate.update(
                    """
                    INSERT INTO outbox_event(workspace_id,aggregate_type,aggregate_id,event_type,status,attempts,available_at,locked_at)
                    SELECT ?, 'FileObject', gen_random_uuid(), 'FILE_UPLOADED', state, tries,
                        CAST(? AS timestamptz) + delta * interval '1 second', CAST(? AS timestamptz) + delta * interval '1 second'
                    FROM (VALUES ('PENDING',0,-60),('PENDING',1,0),('PENDING',1,5),
                         ('PENDING',5,-90),('PROCESSING',1,-1),('PROCESSING',1,0),('FAILED',5,-200)) data(state,tries,delta)
                    """,
                    space,
                    now,
                    lease);
            jdbcTemplate.update(
                    """
                    UPDATE file_processing_task SET status='PENDING', attempts=1, available_at=?
                    WHERE workspace_id=? AND file_object_id=?
                    """,
                    now.minusSeconds(65),
                    space,
                    fileId);
            var samples = queues.sample(now, lease, 5);
            assertThat(samples)
                    .containsExactlyInAnyOrder(
                            new com.contentaiops.platform.infrastructure.mapper.InstanceQueueMapper.Sample(
                                    "OUTBOX", 2, 60, 1),
                            new com.contentaiops.platform.infrastructure.mapper.InstanceQueueMapper.Sample(
                                    "SCAN", 1, 65, 0));
            jdbcTemplate.update(
                    """
                    UPDATE file_processing_task SET status='PROCESSING', attempts=max_attempts, started_at=?
                    WHERE workspace_id=? AND file_object_id=?
                    """,
                    lease.minusSeconds(1),
                    space,
                    fileId);
            assertThat(queues.sample(now, lease, 5))
                    .contains(new com.contentaiops.platform.infrastructure.mapper.InstanceQueueMapper.Sample(
                            "SCAN", 0, 0, 1));
        } finally {
            lifecycleTransactions.rollback(tx);
        }
    }

    /** 仅在本用例中模拟连接池拒绝借用，测试完成后恢复真实的容器连接。 */
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private com.zaxxer.hikari.HikariDataSource probeDatabase;

    /** 外部引擎拒绝探测时事件照常中继，扫描任务不消耗尝试，恢复后用真实协议完成首次扫描。 */
    @Test
    void unavailableScannerPreservesPendingWorkAndRecovers(
            @Autowired com.contentaiops.platform.application.processing.OutboxRelayService relay,
            @Autowired com.contentaiops.platform.application.processing.ProcessingTaskClaimService claims,
            @Autowired com.contentaiops.platform.application.processing.ProcessingCompletionService completions)
            throws Exception {
        processing.runBatch(100);
        String owner = registerAndLogin("probe-owner");
        String ws = createWorkspace(owner, "扫描恢复");
        String asset = createAsset(owner, ws, "扫描恢复样本");
        byte[] body = "probe-file".getBytes(StandardCharsets.UTF_8);
        String id = dataValue(
                uploadFile(owner, ws, asset, "sample.txt", "text/plain", body)
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        String path = "/api/v1/workspaces/" + ws + "/files/" + id + "/content";
        try (var server = new java.net.ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"));
                var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            server.setSoTimeout(8000);
            var scanner = new com.contentaiops.platform.infrastructure.security.ClamAvMalwareScanner(
                    "127.0.0.1", server.getLocalPort(), 1500);
            var worker = new FileProcessingCoordinator(relay, claims, completions, lifecycleStorage, scanner);
            var responses = executor.submit(() -> {
                for (String reply : List.of("FAIL", "PONG")) {
                    try (var socket = server.accept()) {
                        socket.setSoTimeout(3000);
                        assertThat(socket.getInputStream().readNBytes(6))
                                .isEqualTo("zPING\0".getBytes(StandardCharsets.US_ASCII));
                        socket.getOutputStream().write((reply + "\0").getBytes(StandardCharsets.US_ASCII));
                    }
                }
                try (var socket = server.accept()) {
                    socket.setSoTimeout(3000);
                    var input = new java.io.DataInputStream(socket.getInputStream());
                    assertThat(input.readNBytes(10)).isEqualTo("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
                    assertThat(input.readInt()).isEqualTo(body.length);
                    assertThat(input.readNBytes(body.length)).isEqualTo(body);
                    assertThat(input.readInt()).isZero();
                    socket.getOutputStream().write("stream: OK\0".getBytes(StandardCharsets.US_ASCII));
                }
                return null;
            });
            assertThat(scanner.ready()).isFalse();
            scanner.probe();
            assertThat(scanner.ready()).isFalse();
            for (int i = 0; i < 5; i++) worker.runBatch(20);
            assertThat(jdbcTemplate.queryForMap(
                            "SELECT status,attempts FROM file_processing_task WHERE workspace_id=? AND file_object_id=?",
                            UUID.fromString(ws),
                            UUID.fromString(id)))
                    .containsEntry("status", "PENDING")
                    .containsEntry("attempts", 0);
            mockMvc.perform(get(path).header("satoken", owner)).andExpect(status().isConflict());
            scanner.probe();
            assertThat(scanner.ready()).isTrue();
            // 扫描器已恢复但原件卷仍不可用时，任务仍不应被领取。
            var offline = new com.contentaiops.platform.infrastructure.storage.LocalFileStorage(
                    STORAGE_ROOT.resolve(UUID.randomUUID().toString()), false);
            assertThat(new FileProcessingCoordinator(relay, claims, completions, offline, scanner).runBatch(20))
                    .isZero();
            worker.runBatch(20);
            responses.get(8, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(jdbcTemplate.queryForMap(
                            "SELECT status,attempts FROM file_processing_task WHERE workspace_id=? AND file_object_id=?",
                            UUID.fromString(ws),
                            UUID.fromString(id)))
                    .containsEntry("status", "COMPLETED")
                    .containsEntry("attempts", 1);
            mockMvc.perform(get(path).header("satoken", owner))
                    .andExpect(status().isOk())
                    .andExpect(content().bytes(body));
        }
    }

    /** 数据库故障摘除流量，存活探针与配置查询仍可用，恢复后无需重启。 */
    @Test
    void databaseFailureRemovesTrafficWithoutRestart(
            @Autowired com.contentaiops.platform.infrastructure.monitoring.AdmissionHealthIndicator admission)
            throws Exception {
        String live = "/actuator/health/liveness";
        String ready = "/actuator/health/readiness";
        admission.sample();
        mockMvc.perform(get(ready))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"status\":\"UP\"}", true));
        org.mockito.Mockito.doThrow(new java.sql.SQLException("private-database-marker"))
                .when(probeDatabase)
                .getConnection();
        try {
            admission.sample();
            mockMvc.perform(get(ready))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(content().json("{\"status\":\"DOWN\"}", true));
            mockMvc.perform(get(live))
                    .andExpect(status().isOk())
                    .andExpect(content().json("{\"status\":\"UP\"}", true));
            mockMvc.perform(get("/api/v1/health"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("UP"));
        } finally {
            org.mockito.Mockito.doCallRealMethod().when(probeDatabase).getConnection();
            admission.sample();
        }
        mockMvc.perform(get(ready))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"status\":\"UP\"}", true));
        mockMvc.perform(get("/actuator/metrics")).andExpect(status().isNotFound());
    }

    /** 两个实际空间的成功请求应共用路由模板，避免业务标识消耗指标容量。 */
    @Test
    void httpMetricsKeepWorkspaceIdsOutOfTags(@Autowired io.micrometer.core.instrument.MeterRegistry registry)
            throws Exception {
        String owner = registerAndLogin("http-metrics");
        String first = createWorkspace(owner, "指标一");
        String second = createWorkspace(owner, "指标二");
        String template = "/api/v1/workspaces/{workspaceId}/members/me";
        var timers = registry.find("http.server.requests").tags("uri", template, "status", "200");
        long before = timers.timers().stream()
                .mapToLong(io.micrometer.core.instrument.Timer::count)
                .sum();
        for (String id : List.of(first, second)) {
            mockMvc.perform(get(template, id).header("satoken", owner)).andExpect(status().isOk());
        }
        assertThat(timers.timers().stream()
                        .mapToLong(io.micrometer.core.instrument.Timer::count)
                        .sum())
                .isEqualTo(before + 2);
        assertThat(registry.find("http.server.requests").timers())
                .allSatisfy(
                        timer -> assertThat(timer.getId().getTags().toString()).doesNotContain(first, second));
    }

    /** 注册所有真实的 MVC 路由模板，保证后注册的路由不会因框架默认上限丢失。 */
    @Test
    void httpMetricsCoverRegisteredRoutes(
            @Autowired @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
                    org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping mappings,
            @Autowired io.micrometer.core.instrument.MeterRegistry registry) {
        var paths = mappings.getHandlerMethods().keySet().stream()
                .flatMap(mapping -> mapping.getPatternValues().stream())
                .filter(path -> path.startsWith("/api/v1/"))
                .distinct()
                .sorted()
                .toList();
        var missing = new java.util.ArrayList<String>();
        for (String path : paths) {
            registry.timer(
                    "http.server.requests",
                    "uri",
                    path,
                    "method",
                    "GET",
                    "status",
                    "200",
                    "outcome",
                    "SUCCESS",
                    "exception",
                    "none");
            if (registry.find("http.server.requests").tag("uri", path).timer() == null) missing.add(path);
        }
        System.out.printf("http-route-coverage mapped=%d missing=%d%n", paths.size(), missing.size());
        assertThat(paths).isNotEmpty();
        assertThat(missing).isEmpty();
    }

    /** 原件缺少文字层时仅启用 OCR 的部署补建一次，关闭时不能再通过搜索获取旧的识别内容。 */
    @Test
    void recognizesEmptyPdfsOnceAndLimitsResultsByAttachment(
            @Autowired com.contentaiops.platform.application.port.out.file.TextIndexRepository index,
            @Autowired com.contentaiops.platform.infrastructure.mapper.AssetFileMapper mapper)
            throws Exception {
        var owner = registerAndLogin("ocr-owner");
        var member = registerAndLogin("ocr-maker");
        var ws = createWorkspace(owner, "图像文字");
        addMember(owner, ws, member, List.of("PRODUCER"));
        var asset = createAsset(member, ws, "设备卡");
        var file = dataValue(
                uploadFile(
                                owner,
                                ws,
                                asset,
                                "card.pdf",
                                "application/pdf",
                                "%PDF-1.7".getBytes(StandardCharsets.US_ASCII))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        processing.runBatch(100);
        var formats = com.contentaiops.platform.domain.file.DocumentText.formats(true);
        UUID space = UUID.fromString(ws), fileId = UUID.fromString(file);
        var reader = UUID.fromString(currentMembership(owner, ws).path("userId").asText());
        var author =
                UUID.fromString(currentMembership(member, ws).path("userId").asText());
        var source = index.pending(formats, 1000).stream()
                .filter(item -> item.fileId().equals(fileId))
                .findFirst()
                .orElseThrow();
        assertThat(index.save(source, com.contentaiops.platform.domain.file.DocumentText.extracted("", false)))
                .isOne();
        assertThat(index.pending(com.contentaiops.platform.domain.file.DocumentText.FORMATS, 1000))
                .doesNotContain(source);
        assertThat(index.pending(formats, 1000)).contains(source);
        var active = new com.contentaiops.platform.infrastructure.persistence.repository.AssetFileRepositoryImpl(
                mapper, new com.contentaiops.platform.application.file.TextIndexPolicy(true));
        assertThat(active.textCoverage(space, reader, false, false, false).pending())
                .isOne();
        var recognized = new com.contentaiops.platform.domain.file.DocumentText(
                com.contentaiops.platform.domain.file.DocumentText.Status.READY,
                "目录 更换滤网",
                true,
                List.of(
                        new com.contentaiops.platform.domain.file.DocumentText.Page(1, 1, 98),
                        new com.contentaiops.platform.domain.file.DocumentText.Page(3, 4, 65)));
        assertThat(index.save(source, recognized)).isOne();
        assertThat(index.save(source, recognized)).isZero();
        assertThat(index.pending(formats, 1000)).doesNotContain(source);
        var hits = active.searchText(space, reader, false, false, "滤网", false, 0, 10);
        assertThat(hits).singleElement().satisfies(hit -> {
            assertThat(hit.ocrPage()).isEqualTo(3);
            assertThat(hit.ocrConfidence()).isEqualTo(65);
        });
        assertThat(active.searchText(space, reader, false, false, "目录", false, 0, 10)
                        .getFirst()
                        .ocrPage())
                .isOne();
        assertThat(active.searchText(space, author, true, true, "滤网", false, 0, 10))
                .isEmpty();
        assertThat(active.searchText(space, reader, false, false, "滤网", true, 0, 10))
                .isEmpty();
        bodySearch(owner, ws, "滤网", 0)
                .andExpect(jsonPath("$.data.ocrEnabled").value(false))
                .andExpect(jsonPath("$.data.hits.items").isEmpty())
                .andExpect(jsonPath("$.data.coverage.empty").value(1));
        jdbcTemplate.update(
                "UPDATE file_object SET security_status='SCANNING',lock_version=lock_version+1 WHERE workspace_id=? AND id=?",
                space,
                fileId);
        assertThat(active.searchText(space, reader, false, false, "滤网", false, 0, 10))
                .isEmpty();
        assertThat(index.save(source, recognized)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM file_text_index WHERE workspace_id=? AND file_id=?",
                        Integer.class,
                        space,
                        fileId))
                .isZero();
    }

    /** 正文查询始终按附件重新鉴权，不能根据资产归属借用另一成员的权限。 */
    @Test
    void bodySearchRequiresExactVisibleAttachmentAndDropsStaleText(
            @Autowired com.contentaiops.platform.application.processing.DocumentIndexService worker,
            @Autowired com.contentaiops.platform.application.port.out.file.TextIndexRepository index)
            throws Exception {
        String owner = registerAndLogin("search-owner");
        String maker = registerAndLogin("search-maker");
        String admin = registerAndLogin("search-admin");
        String ws = createWorkspace(owner, "正文检索");
        String other = createWorkspace(owner, "其他检索空间");
        addMember(owner, ws, maker, List.of("PRODUCER"));
        addMember(owner, ws, admin, List.of("ADMIN"));
        String first = createAsset(maker, ws, "物料一");
        String second = createAsset(maker, ws, "物料二");
        byte[] content = "标题以外的内容\n  型号 A!%_09  供培训使用".getBytes(StandardCharsets.UTF_8);
        String file = dataValue(
                uploadFile(owner, ws, first, "first.txt", "text/plain", content)
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        String phrase = "内容 型号 a!%_09";
        bodySearch(owner, ws, phrase, 0)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hits.items").isEmpty());
        bodySearch(admin, ws, phrase, 0).andExpect(status().isForbidden());
        bodySearch(maker, other, phrase, 0).andExpect(status().isForbidden());
        bodySearch(owner, ws, "  ", 0).andExpect(status().isBadRequest());
        bodySearch(owner, ws, "字".repeat(129), 0).andExpect(status().isBadRequest());
        processing.runBatch(100);
        bodySearch(owner, ws, phrase, 0)
                .andExpect(jsonPath("$.data.coverage.pending").value(1));
        var source = index.pending(com.contentaiops.platform.domain.file.DocumentText.FORMATS, 1000).stream()
                .filter(row -> row.fileId().toString().equals(file))
                .findFirst()
                .orElseThrow();
        worker.runBatch(1000);
        bodySearch(owner, ws, phrase, 0)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.hits.items[0].matched").value("内容 型号 A!%_09"))
                .andExpect(jsonPath("$.data.hits.items[0].after").value(" 供培训使用"))
                .andExpect(jsonPath("$.data.hits.items[0].file.fileId").value(file))
                .andExpect(jsonPath("$.data.hits.items[0].file.objectKey").doesNotExist())
                .andExpect(jsonPath("$.data.coverage.searchable").value(1));
        bodySearch(owner, other, phrase, 0)
                .andExpect(jsonPath("$.data.coverage.searchable").value(0));
        bodySearch(maker, ws, phrase, 0)
                .andExpect(jsonPath("$.data.hits.items").isEmpty())
                .andExpect(jsonPath("$.data.coverage.searchable").value(0));
        bodySearch(owner, ws, "A%09", 0).andExpect(jsonPath("$.data.hits.items").isEmpty());
        bodySearch(owner, ws, "A!%_09", 0)
                .andExpect(jsonPath("$.data.hits.items[0].matched").value("A!%_09"));
        String linked = dataValue(
                uploadFile(maker, ws, second, "second.txt", "text/plain", content)
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        assertThat(linked).isEqualTo(file);
        bodySearch(maker, ws, phrase, 0)
                .andExpect(jsonPath("$.data.hits.items[0].file.assetId").value(second))
                .andExpect(jsonPath("$.data.hits.hasMore").value(false));
        bodySearch(owner, ws, phrase, 0)
                .andExpect(jsonPath("$.data.hits.hasMore").value(true));
        bodySearch(owner, ws, phrase, 1)
                .andExpect(jsonPath("$.data.hits.items[0].file.assetId").value(first))
                .andExpect(jsonPath("$.data.hits.hasMore").value(false));
        UUID uuid = UUID.fromString(ws), fid = UUID.fromString(file);
        jdbcTemplate.update(
                "UPDATE asset SET status='WITHDRAWN' WHERE workspace_id=? AND id=?", uuid, UUID.fromString(second));
        bodySearch(maker, ws, phrase, 0).andExpect(jsonPath("$.data.hits.items").isEmpty());
        bodySearch(owner, ws, phrase, 0)
                .andExpect(jsonPath("$.data.hits.items[0].file.assetId").value(first));
        jdbcTemplate.update(
                "UPDATE file_object SET security_status='SCANNING',lock_version=lock_version+1 WHERE workspace_id=? AND id=?",
                uuid,
                fid);
        bodySearch(owner, ws, phrase, 0).andExpect(jsonPath("$.data.hits.items").isEmpty());
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM file_text_index WHERE workspace_id=? AND file_id=?",
                        Integer.class,
                        uuid,
                        fid))
                .isZero();
        jdbcTemplate.update(
                "UPDATE file_object SET security_status='CLEAN',lock_version=lock_version+1 WHERE workspace_id=? AND id=?",
                uuid,
                fid);
        assertThat(index.save(source, com.contentaiops.platform.domain.file.DocumentText.extracted("迟到正文", false)))
                .isZero();
        worker.runBatch(1000);
        bodySearch(owner, ws, phrase, 0)
                .andExpect(jsonPath("$.data.coverage.searchable").value(1));
        jdbcTemplate.update(
                "UPDATE file_object SET lifecycle_status='ARCHIVED',archived_at=now(),lifecycle_reason='归档',lock_version=lock_version+1 WHERE workspace_id=? AND id=?",
                uuid,
                fid);
        bodySearch(owner, ws, phrase, 0).andExpect(jsonPath("$.data.hits.items").isEmpty());
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM file_text_index WHERE workspace_id=? AND file_id=?",
                        Integer.class,
                        uuid,
                        fid))
                .isZero();
    }
    /** 单页只取一个命中，便于核验权限先于分页。 */
    private org.springframework.test.web.servlet.ResultActions bodySearch(
            String actor, String ws, String keyword, int page) throws Exception {
        return mockMvc.perform(post("/api/v1/workspaces/" + ws + "/library/text-search")
                .param("size", "1")
                .param("page", String.valueOf(page))
                .header("satoken", actor)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(Map.of("keyword", keyword))));
    }

    /** 播放范围只接受原账号的原件修订，每段受限且二次核验后才可交付。 */
    @Test
    void playbackRechecksExactAttachmentAndBoundedRanges() throws Exception {
        String owner = registerAndLogin("media-owner");
        String producer = registerAndLogin("media-other");
        String ws = createWorkspace(owner, "媒体播放");
        addMember(owner, ws, producer, List.of("PRODUCER"));
        String actor = currentMembership(owner, ws).path("userId").asText();
        String other = currentMembership(producer, ws).path("userId").asText();
        String asset = createAsset(owner, ws, "培训原件");
        int block = 1024 * 1024;
        byte[] bytes = new byte[block + 17];
        System.arraycopy("ID3".getBytes(StandardCharsets.US_ASCII), 0, bytes, 0, 3);
        bytes[block] = 42;
        bytes[bytes.length - 1] = 87;
        var file = dataValue(
                uploadFile(owner, ws, asset, "lesson.mp3", "audio/mpeg", bytes)
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        String root = "/api/v1/workspaces/" + ws + "/assets/" + asset + "/files/" + file + "/playback";
        String path = root + "?viewer=" + actor + "&revision=1";
        mockMvc.perform(get(path).header("Range", "bytes=0-").header("satoken", owner))
                .andExpect(status().isNotFound());
        processing.runBatch(100);
        mockMvc.perform(get(path).header("Range", "bytes=0-")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(path).header("Range", "bytes=0-").cookie(new jakarta.servlet.http.Cookie("satoken", owner)))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Accept-Ranges", "bytes"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cross-Origin-Resource-Policy", "same-origin"))
                .andExpect(header().string("Content-Range", "bytes 0-1048575/" + bytes.length))
                .andExpect(header().longValue("Content-Length", block))
                .andExpect(content().contentType("audio/mpeg"))
                .andExpect(content().bytes(java.util.Arrays.copyOf(bytes, block)));
        mockMvc.perform(get(path)
                        .header("Range", "bytes=" + block + "-99999999")
                        .header("satoken", owner))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 1048576-1048592/1048593"))
                .andExpect(content().bytes(java.util.Arrays.copyOfRange(bytes, block, bytes.length)));
        mockMvc.perform(get(path).header("Range", "bytes=-1").header("satoken", owner))
                .andExpect(status().isPartialContent())
                .andExpect(content().bytes(new byte[] {87}));
        mockMvc.perform(get(path).header("Range", "bytes=0-0").header("satoken", owner))
                .andExpect(status().isPartialContent())
                .andExpect(content().bytes(new byte[] {73}));
        for (String range : List.of("bytes=-0", "bytes=21-20", "bytes=" + bytes.length + "-"))
            mockMvc.perform(get(path).header("Range", range).header("satoken", owner))
                    .andExpect(status().isRequestedRangeNotSatisfiable())
                    .andExpect(header().string("Content-Range", "bytes */" + bytes.length));
        for (String range : List.of("items=0-12", "bytes=2-5,8-10", "bytes=9223372036854775808-", "bytes=-"))
            mockMvc.perform(get(path).header("Range", range).header("satoken", owner))
                    .andExpect(status().isBadRequest());
        mockMvc.perform(get(path).header("satoken", owner)).andExpect(status().isBadRequest());
        mockMvc.perform(get(root).header("satoken", owner).header("Range", "bytes=1-"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(path.replace("revision=1", "revision=2"))
                        .header("satoken", owner)
                        .header("Range", "bytes=1-"))
                .andExpect(status().isConflict());
        mockMvc.perform(get(path).header("satoken", producer).header("Range", "bytes=1-"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(path.replace(actor, other))
                        .header("satoken", producer)
                        .header("Range", "bytes=9999999-"))
                .andExpect(status().isNotFound())
                .andExpect(header().doesNotExist("Content-Range"));
        mockMvc.perform(get(path.replace(ws, createWorkspace(owner, "其他空间")))
                        .header("satoken", owner)
                        .header("Range", "bytes=0-"))
                .andExpect(status().isNotFound());
        String text = dataValue(
                uploadFile(owner, ws, asset, "note.txt", "text/plain", new byte[] {65})
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        processing.runBatch(100);
        mockMvc.perform(get(path.replace(file, text)).header("satoken", owner).header("Range", "bytes=0-"))
                .andExpect(status().isBadRequest());
        String key = lifecycleFiles
                .findById(UUID.fromString(ws), UUID.fromString(file))
                .orElseThrow()
                .objectKey();
        org.mockito.Mockito.doAnswer(call -> {
                    var result = call.callRealMethod();
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                                    .isActualTransactionActive())
                            .isFalse();
                    jdbcTemplate.update(
                            "UPDATE file_object SET security_status='SCANNING' WHERE workspace_id=? AND id=?",
                            UUID.fromString(ws),
                            UUID.fromString(file));
                    return result;
                })
                .when(lifecycleStorage)
                .readRange(key, (long) bytes.length, 2L, 3);
        mockMvc.perform(get(path).header("satoken", owner).header("Range", "bytes=2-4"))
                .andExpect(status().isNotFound())
                .andExpect(header().doesNotExist("Content-Range"));
        mockMvc.perform(get(path).header("satoken", owner).header("Range", "bytes=0-"))
                .andExpect(status().isNotFound());
    }

    /** 缩略图和在线预览必须同时满足内容读取、附件读取和实时扫描要求。 */
    @Test
    void previewOnlyShowsCleanVisibleAttachments() throws Exception {
        String owner = registerAndLogin("preview-owner");
        String author = registerAndLogin("preview-maker");
        String admin = registerAndLogin("preview-admin");
        String ws = createWorkspace(owner, "在线预览");
        addMember(owner, ws, author, List.of("PRODUCER"));
        addMember(owner, ws, admin, List.of("ADMIN"));
        String id = createAsset(author, ws, "相册");
        String other = createAsset(owner, ws, "其他内容");
        var output = new java.io.ByteArrayOutputStream();
        var image = new java.awt.image.BufferedImage(1200, 800, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        javax.imageio.ImageIO.write(image, "png", output);
        String file = dataValue(
                uploadFile(owner, ws, id, "banner.png", "image/png", output.toByteArray())
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        String root = "/api/v1/workspaces/" + ws;
        String page = root + "/library/previews";
        String url = root + "/assets/" + id + "/files/" + file + "/preview";
        mockMvc.perform(get(page).param("assetIds", id).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        mockMvc.perform(get(url).param("thumbnail", "true").header("satoken", owner))
                .andExpect(status().isNotFound());
        processing.runBatch(100);
        mockMvc.perform(get(page).param("assetIds", id, other).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].fileId").value(file))
                .andExpect(jsonPath("$.data[0].objectKey").doesNotExist());
        mockMvc.perform(get(page).param("assetIds", id).header("satoken", author))
                .andExpect(jsonPath("$.data").isEmpty());
        mockMvc.perform(get(page).param("assetIds", id).header("satoken", admin))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(url).header("satoken", author)).andExpect(status().isNotFound());
        mockMvc.perform(get(url.replace(id, other)).header("satoken", owner)).andExpect(status().isNotFound());
        String otherWs = createWorkspace(owner, "其他预览空间");
        mockMvc.perform(get(url.replace(ws, otherWs)).header("satoken", owner)).andExpect(status().isNotFound());
        var response = mockMvc.perform(get(url).param("thumbnail", "true").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .contentType("image/jpeg"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Cache-Control", "no-store"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("X-Content-Type-Options", "nosniff"))
                .andReturn()
                .getResponse();
        var thumb = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(response.getContentAsByteArray()));
        assertThat(thumb.getWidth()).isEqualTo(480);
        assertThat(thumb.getHeight()).isEqualTo(320);
        mockMvc.perform(get(url).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .bytes(output.toByteArray()));
        revokeDuringOpen(
                ws,
                file,
                url + "?thumbnail=true",
                owner,
                404,
                () -> jdbcTemplate.update(
                        "UPDATE file_object SET security_status='SCANNING' WHERE workspace_id=? AND id=?",
                        UUID.fromString(ws),
                        UUID.fromString(file)));
        jdbcTemplate.update(
                "UPDATE file_object SET security_status='CLEAN' WHERE workspace_id=? AND id=?",
                UUID.fromString(ws),
                UUID.fromString(file));
        revokeDuringOpen(
                ws,
                file,
                url,
                owner,
                404,
                () -> jdbcTemplate.update(
                        "UPDATE file_object SET security_status='SCANNING' WHERE workspace_id=? AND id=?",
                        UUID.fromString(ws),
                        UUID.fromString(file)));
        mockMvc.perform(get(url).header("satoken", owner)).andExpect(status().isNotFound());
        String text = dataValue(
                uploadFile(author, ws, id, "note.txt", "text/plain", "说明".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        processing.runBatch(100);
        mockMvc.perform(get(url.replace(file, text)).header("satoken", author))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .bytes("说明".getBytes(StandardCharsets.UTF_8)));
        mockMvc.perform(get(url.replace(file, text)).param("thumbnail", "true").header("satoken", author))
                .andExpect(status().isBadRequest());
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
        processing.runBatch(100);

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets/{assetId}/files", workspaceId, firstAssetId)
                        .header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].fileId").value(fileId))
                .andExpect(jsonPath("$.data.items[0].originalName").value("lesson.txt"))
                .andExpect(jsonPath("$.data.items[0].securityStatus").value("CLEAN"));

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

    @Test
    void uploadedFilesAreScannedAsynchronouslyAndInfectedFilesAreQuarantined() throws Exception {
        String token = registerAndLogin("scanner");
        String workspaceId = createWorkspace(token, "Scanner workspace");
        String cleanAssetId = createAsset(token, workspaceId, "Clean lesson");
        String infectedAssetId = createAsset(token, workspaceId, "Infected lesson");
        byte[] cleanContent = "safe lesson".getBytes(StandardCharsets.UTF_8);
        byte[] infectedContent = "SIMULATED_MALWARE_PAYLOAD".getBytes(StandardCharsets.UTF_8);

        MvcResult cleanUpload = uploadFile(token, workspaceId, cleanAssetId, "safe.txt", "text/plain", cleanContent)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.securityStatus").value("NOT_SCANNED"))
                .andReturn();
        String cleanFileId = dataValue(cleanUpload, "fileId");
        MvcResult infectedUpload = uploadFile(
                        token, workspaceId, infectedAssetId, "eicar.txt", "text/plain", infectedContent)
                .andExpect(status().isCreated())
                .andReturn();
        String infectedFileId = dataValue(infectedUpload, "fileId");

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/files/{fileId}/content", workspaceId, cleanFileId)
                        .header("satoken", token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(ErrorMessages.FILE_SECURITY_PENDING));

        assertThat(processing.runBatch(100)).isGreaterThanOrEqualTo(2);

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets/{assetId}/files", workspaceId, cleanAssetId)
                        .header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].securityStatus").value("CLEAN"));
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets/{assetId}/files", workspaceId, infectedAssetId)
                        .header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].securityStatus").value("INFECTED"));

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/files/{fileId}/content", workspaceId, cleanFileId)
                        .header("satoken", token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/files/{fileId}/content", workspaceId, infectedFileId)
                        .header("satoken", token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value(ErrorMessages.FILE_QUARANTINED));

        Integer completedTasks = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM file_processing_task WHERE workspace_id = ? AND status = 'COMPLETED'",
                Integer.class,
                UUID.fromString(workspaceId));
        Integer publishedEvents = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_event WHERE workspace_id = ? AND status = 'PUBLISHED'",
                Integer.class,
                UUID.fromString(workspaceId));
        assertThat(completedTasks).isEqualTo(2);
        assertThat(publishedEvents).isEqualTo(2);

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
        assertThat(events.findValuesAsText("action")).contains("FILE_SECURITY_SCAN");
    }

    @Test
    void failedScanTaskIsResetByNewUploadEvent() throws Exception {
        String token = registerAndLogin("scan-retry");
        String workspaceId = createWorkspace(token, "Scan retry workspace");
        String assetId = createAsset(token, workspaceId, "Retry lesson");
        byte[] content = "retryable content".getBytes(StandardCharsets.UTF_8);

        MvcResult firstUpload = uploadFile(token, workspaceId, assetId, "retry.txt", "text/plain", content)
                .andExpect(status().isCreated())
                .andReturn();
        String fileId = dataValue(firstUpload, "fileId");
        processing.runBatch(100);

        jdbcTemplate.update(
                """
                UPDATE file_processing_task
                SET status = 'FAILED', attempts = max_attempts, last_error = 'simulated failure',
                    finished_at = now(), updated_at = now()
                WHERE workspace_id = ? AND file_object_id = ?
                """,
                UUID.fromString(workspaceId),
                UUID.fromString(fileId));
        jdbcTemplate.update(
                """
                UPDATE file_object
                SET security_status = 'SCAN_FAILED', updated_at = now()
                WHERE workspace_id = ? AND id = ?
                """,
                UUID.fromString(workspaceId),
                UUID.fromString(fileId));

        uploadFile(token, workspaceId, assetId, "retry-again.txt", "text/plain", content)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.fileId").value(fileId));
        processing.runBatch(100);

        String taskStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM file_processing_task WHERE workspace_id = ? AND file_object_id = ?",
                String.class,
                UUID.fromString(workspaceId),
                UUID.fromString(fileId));
        Integer attempts = jdbcTemplate.queryForObject(
                "SELECT attempts FROM file_processing_task WHERE workspace_id = ? AND file_object_id = ?",
                Integer.class,
                UUID.fromString(workspaceId),
                UUID.fromString(fileId));
        String securityStatus = jdbcTemplate.queryForObject(
                "SELECT security_status FROM file_object WHERE workspace_id = ? AND id = ?",
                String.class,
                UUID.fromString(workspaceId),
                UUID.fromString(fileId));

        assertThat(taskStatus).isEqualTo("COMPLETED");
        assertThat(attempts).isEqualTo(1);
        assertThat(securityStatus).isEqualTo("CLEAN");
    }

    @Test
    void outboxFailurePersistsAttemptAndBackoff() throws Exception {
        String token = registerAndLogin("outbox-retry");
        String workspaceId = createWorkspace(token, "Outbox retry workspace");
        // 与领取服务使用同一时钟，避免容器数据库时间略快导致事件尚未到期。
        var available = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        UUID eventId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO outbox_event (
                    id, workspace_id, aggregate_type, aggregate_id, event_type, payload,
                    status, attempts, available_at, created_at
                ) VALUES (?, ?, 'Unsupported', ?, 'UNKNOWN_EVENT', '{}'::jsonb, 'PENDING', 0, ?, ?)
                """,
                eventId,
                UUID.fromString(workspaceId),
                UUID.randomUUID(),
                available,
                available);

        processing.runBatch(100);

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT status, attempts, last_error, available_at >= created_at + interval '5 seconds' AS backed_off FROM outbox_event WHERE id = ?",
                eventId);
        assertThat(row.get("backed_off")).isEqualTo(true);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(((Number) row.get("attempts")).intValue()).isEqualTo(1);
        assertThat(row.get("last_error")).asString().contains("不支持的 Outbox 事件类型");
    }

    @Test
    void expiredExhaustedTaskIsFailedInsteadOfReclaimed() throws Exception {
        String token = registerAndLogin("lease-expired");
        String workspaceId = createWorkspace(token, "Lease workspace");
        String assetId = createAsset(token, workspaceId, "Lease lesson");
        MvcResult upload = uploadFile(
                        token,
                        workspaceId,
                        assetId,
                        "lease.txt",
                        "text/plain",
                        "lease content".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isCreated())
                .andReturn();
        String fileId = dataValue(upload, "fileId");
        processing.runBatch(100);

        jdbcTemplate.update(
                """
                UPDATE file_processing_task
                SET status = 'PROCESSING', attempts = max_attempts, started_at = now() - interval '10 minutes',
                    finished_at = NULL, last_error = NULL, updated_at = now()
                WHERE workspace_id = ? AND file_object_id = ?
                """,
                UUID.fromString(workspaceId),
                UUID.fromString(fileId));
        jdbcTemplate.update(
                "UPDATE file_object SET security_status = 'SCANNING' WHERE workspace_id = ? AND id = ?",
                UUID.fromString(workspaceId),
                UUID.fromString(fileId));

        String metricsUrl = "/api/v1/workspaces/" + workspaceId + "/operations/metrics";
        mockMvc.perform(get(metricsUrl).header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.queues[1].expired").value(1));
        processing.runBatch(100);
        mockMvc.perform(get(metricsUrl).header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.queues[1].expired").value(0))
                .andExpect(jsonPath("$.data.queues[1].failed").value(1));

        String taskStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM file_processing_task WHERE workspace_id = ? AND file_object_id = ?",
                String.class,
                UUID.fromString(workspaceId),
                UUID.fromString(fileId));
        String securityStatus = jdbcTemplate.queryForObject(
                "SELECT security_status FROM file_object WHERE workspace_id = ? AND id = ?",
                String.class,
                UUID.fromString(workspaceId),
                UUID.fromString(fileId));
        assertThat(taskStatus).isEqualTo("FAILED");
        assertThat(securityStatus).isEqualTo("SCAN_FAILED");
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

    private org.springframework.test.web.servlet.ResultActions uploadJob(
            String token, String workspaceId, String batchId, String originalName, String contentType, byte[] content)
            throws Exception {
        MockMultipartFile upload = new MockMultipartFile("file", originalName, contentType, content);
        var request = multipart("/api/v1/workspaces/{workspaceId}/upload-jobs", workspaceId)
                .file(upload)
                .header("satoken", token);
        if (batchId != null && !batchId.isBlank()) {
            request.param("batchId", batchId);
        }
        return mockMvc.perform(request);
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
        return dataNode(result).path(field).asText();
    }

    /** 草稿改名按创建归属与版本双重限制，查看角色不扩大写入范围。 */
    /** 自定义角色可单独分配，验证空间隔离、范围组合、冲突、停用和受保护的删除。 */
    @Test
    void customRoleLifecycleAndScope() throws Exception {
        String owner = registerAndLogin("custom-role-owner");
        String writer = registerAndLogin("custom-role-writer");
        String ws = createWorkspace(owner, "角色测试");
        String other = createWorkspace(owner, "其他空间");
        String root = "/api/v1/workspaces/" + ws;
        String roles = root + "/roles";
        String create =
                """
          {"name":"编辑","scope":"RELATED","permissions":["ASSET_READ","ASSET_WRITE"],"enabled":true}
          """;
        mockMvc.perform(post(roles)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(create.replace("ASSET_WRITE", "WORKSPACE_MANAGE_MEMBERS")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(roles)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(create.replace("ASSET_WRITE", "PLAN_MANAGE")))
                .andExpect(status().isBadRequest());
        var result = mockMvc.perform(post(roles)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(create))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.lockVersion").value(0))
                .andReturn();
        String id = dataValue(result, "id"), code = dataValue(result, "code");
        assertThat(code).isEqualTo("R_" + id);
        mockMvc.perform(post(roles)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(create))
                .andExpect(status().isConflict());
        mockMvc.perform(get(roles).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.customRoles[0].code").value(code));
        String username = dataValue(
                mockMvc.perform(get("/api/v1/auth/me").header("satoken", writer))
                        .andReturn(),
                "username");
        mockMvc.perform(post("/api/v1/workspaces/" + other + "/members")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", username, "roles", List.of(code)))))
                .andExpect(status().isBadRequest());
        var member = addMember(owner, ws, writer, List.of(code));
        String uid = member.path("userId").asText();
        assertThat(member.path("roleCode").asText()).isEqualTo(code);
        mockMvc.perform(get(roles).header("satoken", writer)).andExpect(status().isForbidden());
        String theirs = createAsset(owner, ws, "团队稿件");
        String mine = createAsset(writer, ws, "个人稿件");
        mockMvc.perform(get(root + "/assets/" + theirs).header("satoken", writer))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(root + "/assets").header("satoken", writer))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(mine));
        String update =
                """
          {"name":"空间阅读","scope":"WORKSPACE","permissions":["ASSET_READ"],"enabled":true,"lockVersion":0}
          """;
        mockMvc.perform(put(roles + "/" + id)
                        .header("satoken", writer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/workspaces/" + other + "/roles/" + id)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update))
                .andExpect(status().isNotFound());
        mockMvc.perform(put(roles + "/" + id)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lockVersion").value(1));
        mockMvc.perform(put(roles + "/" + id)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update))
                .andExpect(status().isConflict());
        mockMvc.perform(get(root + "/assets/" + theirs).header("satoken", writer))
                .andExpect(status().isOk());
        updateMember(owner, ws, uid, List.of(code, "PRODUCER"), "ACTIVE", 0).andExpect(status().isConflict());
        updateMember(owner, ws, uid, List.of(code, "PRODUCER"), "ACTIVE", 1).andExpect(status().isOk());
        mockMvc.perform(put(root + "/assets/" + theirs + "/title")
                        .header("satoken", writer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"不可覆盖\",\"lockVersion\":0}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(put(root + "/members/" + uid)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "roles",
                                List.of(code),
                                "status",
                                "ACTIVE",
                                "lockVersion",
                                2,
                                "deniedPermissions",
                                List.of("ASSET_READ")))))
                .andExpect(status().isOk());
        mockMvc.perform(get(root + "/assets").header("satoken", writer)).andExpect(status().isForbidden());
        mockMvc.perform(put(roles + "/" + id)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update.replace("true", "false").replace(":0", ":1")))
                .andExpect(status().isOk());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                                roles + "/" + id + "?lockVersion=2")
                        .header("satoken", owner))
                .andExpect(status().isConflict());
        updateMember(owner, ws, uid, List.of("CONSUMER"), "ACTIVE", 4).andExpect(status().isOk());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                                roles + "/" + id + "?lockVersion=2")
                        .header("satoken", owner))
                .andExpect(status().isNoContent());
        mockMvc.perform(get(roles).header("satoken", owner))
                .andExpect(jsonPath("$.data.customRoles").isEmpty());
    }

    /** 角色被修改后不能使用旧邀请接受新的授权。 */
    @Test
    void customRoleInvitationRequiresReissue() throws Exception {
        String owner = registerAndLogin("role-invite-owner");
        String target = registerAndLogin("role-invite-target");
        String ws = createWorkspace(owner, "角色邀请");
        String root = "/api/v1/workspaces/" + ws;
        String body =
                """
          {"name":"资料员","scope":"RELATED","permissions":["ASSET_READ"],"enabled":true}
          """;
        var role = mockMvc.perform(post(root + "/roles")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        String code = dataValue(role, "code");
        String username = dataValue(
                mockMvc.perform(get("/api/v1/auth/me").header("satoken", target))
                        .andReturn(),
                "username");
        String path = root + "/invitations";
        var invite = mockMvc.perform(post(path)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("roles", List.of(code), "username", username))))
                .andExpect(status().isCreated())
                .andReturn();
        String id = dataValue(invite, "id");
        mockMvc.perform(put(root + "/roles/" + dataValue(role, "id"))
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.replace("RELATED", "WORKSPACE").replace("true}", "true,\"lockVersion\":0}")))
                .andExpect(status().isOk());
        mockMvc.perform(post(path + "/" + id + "/accept").header("satoken", target))
                .andExpect(status().isConflict());
        String replacement = dataValue(
                mockMvc.perform(post(path + "/" + id + "/reissue").header("satoken", owner))
                        .andExpect(status().isOk())
                        .andReturn(),
                "id");
        mockMvc.perform(post(path + "/" + replacement + "/accept").header("satoken", target))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roles[0]").value(code));
    }

    @Test
    void draftRenameChecksOwnershipWorkspaceAndVersion() throws Exception {
        String owner = registerAndLogin("rename-owner");
        String workspace = createWorkspace(owner, "文档整理");
        String other = createWorkspace(owner, "其他空间");
        String writer = registerAndLogin("rename-writer");
        addMember(owner, workspace, writer, List.of("PRODUCER", "VIEWER"));
        String reader = registerAndLogin("rename-reader");
        addMember(owner, workspace, reader, List.of("VIEWER"));
        String draft = createAsset(writer, workspace, "原始标题");
        String path = "/api/v1/workspaces/{space}/assets/{asset}/title";
        String body = """
            {"title":"  课程大纲  ","lockVersion":0}
            """;
        mockMvc.perform(put(path, workspace, draft)
                        .header("satoken", writer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("课程大纲"))
                .andExpect(jsonPath("$.data.lockVersion").value(1));
        mockMvc.perform(put(path, workspace, draft)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict());
        mockMvc.perform(put(path, other, draft)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound());
        String another = createAsset(owner, workspace, "团队文件");
        mockMvc.perform(put(path, workspace, another)
                        .header("satoken", writer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound());
        mockMvc.perform(put(path, workspace, another)
                        .header("satoken", reader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(put(path, workspace, another)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"   \",\"lockVersion\":0}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/workspaces/{space}/assets/{asset}", workspace, draft)
                        .header("satoken", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("课程大纲"));
    }

    /** 旧请求保留全功能，跨空间切换不串权，服务端及时撤销既有会话的模块访问。 */
    @Test
    void workspaceModesRespectPermissionsVersionsAndIsolation() throws Exception {
        String owner = registerAndLogin("modes");
        String existing = createWorkspace(owner, "原有空间");
        String member = registerAndLogin("modes-operator");
        var created = mockMvc.perform(
                        post("/api/v1/workspaces")
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                    {"name":"内容库","timezone":"UTC","mode":"SIMPLE","joinAsProducer":true}
                    """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.mode").value("SIMPLE"))
                .andExpect(jsonPath("$.data.enabledFeatures").isEmpty())
                .andExpect(jsonPath("$.data.lockVersion").value(0))
                .andReturn();
        String id = dataValue(created, "id");
        String root = "/api/v1/workspaces/" + id;
        assertThat(currentMembership(owner, id).path("permissions").toString())
                .contains("FILE_WRITE", "WORKSPACE_MANAGE_MEMBERS")
                .doesNotContain("EXPORT_DATA", "WORK_ORDER_READ");
        assertThat(addMember(owner, id, member, List.of("OPERATOR"))
                        .path("permissions")
                        .toString())
                .contains("ASSET_WRITE")
                .doesNotContain("PLAN_READ", "FEEDBACK_READ");
        mockMvc.perform(get(root + "/plans").header("satoken", member)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/workspaces/" + existing + "/plans").header("satoken", owner))
                .andExpect(status().isOk());
        String publisher = registerAndLogin("modes-pub");
        addMember(owner, id, publisher, List.of("PUBLISHER"));
        assertThat(currentMembership(publisher, id).path("permissions").toString())
                .contains("ASSET_PUBLISH");
        mockMvc.perform(post(root + "/work-orders/" + UUID.randomUUID() + "/publish")
                        .header("satoken", publisher)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockVersion\":0}"))
                .andExpect(status().isForbidden());
        String settings =
                """
            {"mode":"TEAM","enabledFeatures":["PLANNING","WORK_ORDERS","FEEDBACK"],"lockVersion":0}
            """;
        mockMvc.perform(put(root + "/features")
                        .header("satoken", member)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(settings))
                .andExpect(status().isForbidden());
        mockMvc.perform(put(root + "/features")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(settings.replace("\"PLANNING\",", "")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put(root + "/features")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(settings))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lockVersion").value(1));
        mockMvc.perform(put(root + "/features")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(settings))
                .andExpect(status().isConflict());
        mockMvc.perform(get(root + "/plans").header("satoken", member)).andExpect(status().isOk());
        assertThat(currentMembership(owner, id).path("permissions").toString())
                .contains("WORK_ORDER_READ")
                .doesNotContain("PLAN_READ");
        var current = currentMembership(member, id);
        assertThat(current.path("permissions").toString())
                .contains("PLAN_READ", "WORK_ORDER_READ")
                .doesNotContain("RELEASE_READ");
        assertThat(current.path("deniedPermissions").size()).isZero();
        mockMvc.perform(post(root + "/feedback")
                        .header("satoken", member)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "assetId",
                                UUID.randomUUID(),
                                "versionId",
                                UUID.randomUUID(),
                                "claimId",
                                UUID.randomUUID(),
                                "scenario",
                                "使用",
                                "content",
                                "回归"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        put(root + "/features")
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                {"mode":"SIMPLE","enabledFeatures":[],"lockVersion":1}
                """))
                .andExpect(status().isOk());
        mockMvc.perform(get(root + "/work-orders").header("satoken", member)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/workspaces").header("satoken", member))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].mode").value("SIMPLE"))
                .andExpect(jsonPath("$.data.items[0].lockVersion").value(2));
    }

    /** 最后管理员保护包含显式拒绝，拒绝生效后旧会话立即失去操作权。 */
    @Test
    void explicitDenialsPersistAndProtectTheLastAdministrator() throws Exception {
        String owner = registerAndLogin("denials-owner");
        String workspace = createWorkspace(owner, "拒绝策略");
        String user = currentMembership(owner, workspace).path("userId").asText();
        String root = "/api/v1/workspaces/" + workspace;
        mockMvc.perform(put(root + "/members/" + user)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "roles",
                                List.of("OWNER", "OPERATOR", "PUBLISHER"),
                                "status",
                                "ACTIVE",
                                "lockVersion",
                                1,
                                "deniedPermissions",
                                List.of("WORKSPACE_MANAGE_MEMBERS")))))
                .andExpect(status().isConflict());
        mockMvc.perform(put(root + "/members/" + user)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "roles",
                                List.of("OWNER", "OPERATOR", "PUBLISHER"),
                                "status",
                                "ACTIVE",
                                "lockVersion",
                                1,
                                "deniedPermissions",
                                List.of("ASSET_WRITE")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deniedPermissions[0]").value("ASSET_WRITE"));
        mockMvc.perform(post(root + "/assets")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"禁止新建\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(root + "/members/me").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lockVersion").value(2));
    }

    /** 真实解析和下载同时覆盖危险公式、内嵌双引号、逗号和跨行文本。 */
    @Test
    void importErrorsEscapeEveryCellAndRespectRevocation() throws Exception {
        String owner = registerAndLogin("csv-safe");
        String workspace = createWorkspace(owner, "安全明细");
        String producer = registerAndLogin("csv-writer");
        var member = addMember(owner, workspace, producer, List.of("PRODUCER"));
        String root = "/api/v1/workspaces/" + workspace;
        String batch = createUploadBatchForTest(producer, root);
        String csv = "external_key,title,type_code,file_key\n=1+1,\"@名称,\"\"引号\"\"\n第二行\",guide,+missing.txt\n";
        String id = dataValue(
                mockMvc.perform(multipart(root + "/import-jobs")
                                .file(new MockMultipartFile(
                                        "file", "errors.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                                .param("batchId", batch)
                                .header("satoken", producer))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        String path = root + "/import-jobs/" + id + "/errors.csv";
        String text = mockMvc.perform(get(path).header("satoken", producer))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(text).contains("\"'=1+1\"", "\"'@名称,\"\"引号\"\"\n第二行\"", "\"'+missing.txt\"");
        updateMember(owner, workspace, member.path("userId").asText(), List.of("VIEWER"), "ACTIVE", 0)
                .andExpect(status().isOk());
        mockMvc.perform(get(path).header("satoken", producer)).andExpect(status().isForbidden());
    }

    /** 站内邀请必须由本人接受，过期、重发、撤销、跨空间和重复请求均不得产生额外成员。 */
    @Test
    void invitationsBindAccountAndExpireOrRotateAtomically() throws Exception {
        String owner = registerAndLogin("invite-owner");
        String target = registerAndLogin("invite-target");
        String other = registerAndLogin("invite-other");
        String workspace = createAdministrativeWorkspace(owner, "站内邀请");
        String path = "/api/v1/workspaces/" + workspace + "/invitations";
        String inbox = "/api/v1/workspaces/invitations";
        String username = dataValue(
                mockMvc.perform(get("/api/v1/auth/me").header("satoken", target))
                        .andReturn(),
                "username");
        String body = objectMapper.writeValueAsString(
                Map.of("username", username, "roles", List.of("CONSUMER", "VIEWER"), "audienceGroups", List.of("甲组")));
        mockMvc.perform(post(path)
                        .header("satoken", other)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(path)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.replace("VIEWER", "OWNER")))
                .andExpect(status().isBadRequest());
        String first = dataValue(
                mockMvc.perform(post(path)
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        mockMvc.perform(post(path)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict());
        mockMvc.perform(get(inbox).header("satoken", other))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        mockMvc.perform(get(inbox).header("satoken", target))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(first));
        mockMvc.perform(get(path).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].username").value(username));
        mockMvc.perform(post(path + "/" + first + "/accept").header("satoken", other))
                .andExpect(status().isNotFound());
        String secondSpace = createAdministrativeWorkspace(owner, "其他空间");
        mockMvc.perform(post("/api/v1/workspaces/" + secondSpace + "/invitations/" + first + "/accept")
                        .header("satoken", target))
                .andExpect(status().isNotFound());
        assertThat(countRows("membership", workspace)).isOne();
        jdbcTemplate.update(
                "UPDATE workspace_invitation SET issued_at=now()-interval '8 days',expires_at=now()-interval '1 day' WHERE id=?",
                UUID.fromString(first));
        mockMvc.perform(get(inbox).header("satoken", target))
                .andExpect(jsonPath("$.data.items").isEmpty());
        mockMvc.perform(post(path + "/" + first + "/accept").header("satoken", target))
                .andExpect(status().isConflict());
        String second = dataValue(
                mockMvc.perform(post(path + "/" + first + "/reissue").header("satoken", owner))
                        .andExpect(status().isOk())
                        .andReturn(),
                "id");
        assertThat(second).isNotEqualTo(first);
        mockMvc.perform(post(path + "/" + first + "/accept").header("satoken", target))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete(path + "/" + second).header("satoken", owner)).andExpect(status().isNoContent());
        mockMvc.perform(post(path + "/" + second + "/accept").header("satoken", target))
                .andExpect(status().isNotFound());
        String third = dataValue(
                mockMvc.perform(post(path)
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        mockMvc.perform(post(path + "/" + third + "/accept").header("satoken", target))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roles.length()").value(2))
                .andExpect(jsonPath("$.data.audienceGroups[0]").value("甲组"));
        mockMvc.perform(post(path + "/" + third + "/accept").header("satoken", target))
                .andExpect(status().isNotFound());
        assertThat(countRows("membership", workspace)).isEqualTo(2);
        assertThat(countRows("workspace_invitation", workspace)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE workspace_id=? AND action='INVITATION_ACCEPT' AND outcome='SUCCESS'",
                        Integer.class,
                        UUID.fromString(workspace)))
                .isOne();
    }

    /** 签发者撤权后不得继续授予管理员身份，直接添加同时清理待处理邀请。 */
    @Test
    void invitationRechecksIssuerAndDirectMembership() throws Exception {
        String owner = registerAndLogin("issuer-owner");
        String admin = registerAndLogin("issuer-admin");
        String target = registerAndLogin("issuer-recipient");
        String workspace = createAdministrativeWorkspace(owner, "邀请撤权");
        String path = "/api/v1/workspaces/" + workspace + "/invitations";
        String adminId = addMember(owner, workspace, admin, List.of("ADMIN"))
                .path("userId")
                .asText();
        String username = dataValue(
                mockMvc.perform(get("/api/v1/auth/me").header("satoken", target))
                        .andReturn(),
                "username");
        String body = objectMapper.writeValueAsString(Map.of("username", username, "roles", List.of("ADMIN")));
        String id = dataValue(
                mockMvc.perform(post(path)
                                .header("satoken", admin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        updateMember(owner, workspace, adminId, List.of("VIEWER"), "ACTIVE", 0).andExpect(status().isOk());
        mockMvc.perform(post(path + "/" + id + "/accept").header("satoken", target))
                .andExpect(status().isConflict());
        addMember(owner, workspace, target, List.of("CONSUMER"));
        mockMvc.perform(post(path + "/" + id + "/accept").header("satoken", target))
                .andExpect(status().isNotFound());
        assertThat(currentMembership(target, workspace).path("roles").toString())
                .isEqualTo("[\"CONSUMER\"]");
        assertThat(countRows("workspace_invitation", workspace)).isZero();
    }

    /** 明细覆盖摘要上限以外的行，权限组合、跨空间与撤权必须在每次下载时重新检查。 */
    @Test
    void detailExportIsScopedAndNeverCappedAtPreviewSize() throws Exception {
        String owner = registerAndLogin("detail-owner");
        String viewer = registerAndLogin("detail-reader");
        String workspace = createWorkspace(owner, "明细");
        String url = "/api/v1/workspaces/" + workspace + "/exports/business/details";
        String other = createWorkspace(owner, "隔离");
        createAsset(owner, other, "不可泄漏的外部标题");
        jdbcTemplate.update(
                "INSERT INTO asset(workspace_id,title) SELECT ?, '明细条目'||n FROM generate_series(1,1001) n",
                UUID.fromString(workspace));
        mockMvc.perform(get(url).header("satoken", viewer)).andExpect(status().isForbidden());
        var member = addMember(owner, workspace, viewer, List.of("VIEWER"));
        var result = mockMvc.perform(get(url).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.assets.length()").value(1001))
                .andExpect(jsonPath("$.members.length()").value(2))
                .andExpect(jsonPath("$.auditEvents").isArray())
                .andExpect(jsonPath("$.workOrders").isArray())
                .andExpect(jsonPath("$.contentFiles").isArray())
                .andReturn();
        assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain("不可泄漏的外部标题", "password_hash", "object_key", "request_key");
        mockMvc.perform(get(url).header("satoken", viewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.members").doesNotExist())
                .andExpect(jsonPath("$.auditEvents").doesNotExist())
                .andExpect(jsonPath("$.assets.length()").value(1001));
        updateMember(owner, workspace, member.path("userId").asText(), List.of("PRODUCER"), "ACTIVE", 0)
                .andExpect(status().isOk());
        mockMvc.perform(get(url).header("satoken", viewer)).andExpect(status().isForbidden());
    }

    /** 同空间重复候选和管理员叠加制作角色的导出不得泄露其他人的对象。 */
    @Test
    void duplicateHintsAndExportRespectTheSameObjectScope() throws Exception {
        String owner = registerAndLogin("scoped-owner");
        String producer = registerAndLogin("scoped-producer");
        String workspace = createWorkspace(owner, "对象范围");
        addMember(owner, workspace, producer, List.of("ADMIN", "PRODUCER"));
        String root = "/api/v1/workspaces/" + workspace;
        String asset = dataNode(mockMvc.perform(post(root + "/assets")
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"title\":\"不应透露的资产标题\"}"))
                        .andExpect(status().isCreated())
                        .andReturn())
                .path("id")
                .asText();
        byte[] bytes = "same synthetic text".getBytes(StandardCharsets.UTF_8);
        mockMvc.perform(multipart(root + "/assets/" + asset + "/files")
                        .file(new MockMultipartFile("file", "secret.txt", "text/plain", bytes))
                        .header("satoken", owner))
                .andExpect(status().isCreated());
        mockMvc.perform(multipart(root + "/upload-jobs")
                        .file(new MockMultipartFile("file", "mine.txt", "text/plain", bytes))
                        .header("satoken", producer))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.duplicateAssets").isEmpty());
        mockMvc.perform(get(root + "/exports/business/details").header("satoken", producer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assets").isEmpty())
                .andExpect(jsonPath("$.assetVersions").isEmpty())
                .andExpect(jsonPath("$.contentFiles").isEmpty())
                .andExpect(jsonPath("$.members.length()").value(2));
        mockMvc.perform(get(root + "/exports/business").header("satoken", producer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.counts.assets").value(0))
                .andExpect(jsonPath("$.data.counts.assetVersions").value(0))
                .andExpect(jsonPath("$.data.fileManifest").isEmpty());
    }

    /** 相同数量下的资格变更也标过时，冻结截止结果不被迟到补录或后增需求改写。 */
    @Test
    void coverageEpochAndDeadlineEvidenceRemainTraceable() throws Exception {
        String owner = registerAndLogin("history-owner");
        String workspace = createWorkspace(owner, "截止留档");
        String root = "/api/v1/workspaces/" + workspace;
        var now = OffsetDateTime.now(clock);
        String plan = dataNode(mockMvc.perform(post(root + "/plans")
                                .header("satoken", owner)
                                .header("Idempotency-Key", UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.ofEntries(
                                        Map.entry("title", "留档计划"),
                                        Map.entry("purpose", "EXTERNAL"),
                                        Map.entry("audience", "group"),
                                        Map.entry("channel", "LOCAL"),
                                        Map.entry("region", "CN"),
                                        Map.entry("timezone", "UTC"),
                                        Map.entry("useFrom", now.plusDays(3)),
                                        Map.entry("useUntil", now.plusDays(4)),
                                        Map.entry("preparationDeadline", now.plusDays(1))))))
                        .andExpect(status().isCreated())
                        .andReturn())
                .path("id")
                .asText();
        String planRoot = root + "/plans/" + plan;
        Map<String, Object> requirement = Map.of(
                "stableKey",
                "guide",
                "title",
                "指南",
                "typeCode",
                "guide",
                "quantity",
                1,
                "required",
                true,
                "deadlineAt",
                now.plusDays(1),
                "acceptanceItems",
                List.of("CONTENT_CORRECT"),
                "changeReason",
                "首次登记");
        mockMvc.perform(post(planRoot + "/requirements")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(requirement)))
                .andExpect(status().isCreated());
        mockMvc.perform(post(planRoot + "/activate")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockVersion\":1}"))
                .andExpect(status().isOk());
        JsonNode initial = dataNode(mockMvc.perform(post(planRoot + "/coverage/recalculate")
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stale").value(false))
                .andReturn());
        assertThat(initial.at("/metrics/all/onTime/reason").asText()).isEqualTo("NOT_DUE");
        assertThat(initial.at("/metrics/gapItems/value").asInt()).isOne();
        assertThat(initial.at("/metrics/gapUnits/value").asInt()).isOne();
        String run = initial.path("run").path("id").asText();
        // 固定测试时序，使既有批次成为截止前证据；生产不会修改历史批次。
        jdbcTemplate.update(
                "UPDATE coverage_run SET as_of=? WHERE workspace_id=? AND id=?",
                now.minusMinutes(2),
                UUID.fromString(workspace),
                UUID.fromString(run));
        jdbcTemplate.update(
                "UPDATE coverage_deadline_snapshot SET deadline_at=? WHERE workspace_id=? AND plan_id=?",
                now.minusMinutes(1),
                UUID.fromString(workspace),
                UUID.fromString(plan));
        JsonNode frozen = dataNode(mockMvc.perform(get(planRoot + "/coverage").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metrics.all.onTime.value").value(0.0))
                .andExpect(jsonPath("$.data.metrics.all.onTime.denominator").value(1))
                .andExpect(jsonPath("$.data.deadlines[0].status").value("VERIFIED"))
                .andExpect(jsonPath("$.data.deadlines[0].readyQuantity").value(0))
                .andReturn());
        String asset = dataNode(mockMvc.perform(post(root + "/assets")
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"title\":\"新增资格输入\"}"))
                        .andExpect(status().isCreated())
                        .andReturn())
                .path("id")
                .asText();
        mockMvc.perform(get(planRoot + "/coverage").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stale").value(true))
                .andExpect(jsonPath("$.data.deadlines[0].frozenAt")
                        .value(frozen.path("deadlines").get(0).path("frozenAt").asText()));
        mockMvc.perform(post(planRoot + "/coverage/recalculate")
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stale").value(false));
        jdbcTemplate.update(
                "UPDATE asset SET title='相同候选数量但内容改变' WHERE workspace_id=? AND id=?",
                UUID.fromString(workspace),
                UUID.fromString(asset));
        mockMvc.perform(get(planRoot + "/coverage").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stale").value(true));
        Map<String, Object> added = new java.util.HashMap<>(requirement);
        added.put("stableKey", "added");
        mockMvc.perform(post(planRoot + "/requirements")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(added)))
                .andExpect(status().isCreated());
        mockMvc.perform(get(planRoot + "/coverage").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deadlines[0].afterBaseline").value(false))
                .andExpect(jsonPath("$.data.deadlines[1].afterBaseline").value(true));
        // 新增需求缺少截止前同修订计算证据，不能用之后的库存回填达标。
        jdbcTemplate.update(
                "UPDATE coverage_deadline_snapshot SET deadline_at=? WHERE workspace_id=? AND plan_id=? AND after_baseline",
                now.minusSeconds(1),
                UUID.fromString(workspace),
                UUID.fromString(plan));
        mockMvc.perform(get(planRoot + "/coverage").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metrics.all.onTime.denominator").value(1))
                .andExpect(jsonPath("$.data.metrics.all.added").value(1))
                .andExpect(jsonPath("$.data.deadlines[1].status").value("UNVERIFIED"))
                .andExpect(jsonPath("$.data.deadlines[1].readyQuantity").doesNotExist());
    }

    /** 准备、开始与实际文件请求之间的状态可独立读取，重复内容不能覆盖成功结果。 */
    @Test
    void preparedUploadsPersistPhasesAndRejectDuplicateContent() throws Exception {
        String token = registerAndLogin("prepared-owner");
        String workspace = createWorkspace(token, "持久化上传");
        String root = "/api/v1/workspaces/" + workspace;
        String batch = createUploadBatchForTest(token, root);
        UUID key = UUID.randomUUID();
        JsonNode queued = prepareUploadForTest(token, root, batch, "guide.txt", 5, null, key);
        String job = queued.path("id").asText();
        assertThat(queued.path("status").asText()).isEqualTo("QUEUED");
        assertThat(prepareUploadForTest(token, root, batch, "guide.txt", 5, null, key)
                        .path("id")
                        .asText())
                .isEqualTo(job);
        String jobRoot = root + "/upload-jobs/" + job;
        mockMvc.perform(post(jobRoot + "/start").header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("UPLOADING"));
        mockMvc.perform(get(jobRoot + "/phases").header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status").value("QUEUED"))
                .andExpect(jsonPath("$.data[1].status").value("UPLOADING"));
        mockMvc.perform(multipart(jobRoot + "/content")
                        .file(new MockMultipartFile(
                                "file", "guide.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8)))
                        .header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("READY_FOR_CONFIRM"));
        mockMvc.perform(get(jobRoot + "/phases").header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[2].status").value("UPLOADED"))
                .andExpect(jsonPath("$.data[3].status").value("CHECKING"))
                .andExpect(jsonPath("$.data[4].status").value("READY_FOR_CONFIRM"));
        mockMvc.perform(multipart(jobRoot + "/content")
                        .file(new MockMultipartFile(
                                "file", "guide.txt", "text/plain", "other".getBytes(StandardCharsets.UTF_8)))
                        .header("satoken", token))
                .andExpect(status().isConflict());
        mockMvc.perform(get(jobRoot).header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("READY_FOR_CONFIRM"));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM file_object WHERE workspace_id=?",
                        Long.class,
                        UUID.fromString(workspace)))
                .isEqualTo(1);
        // 只取消待确认项，批次随后封闭；新准备请求不得再进入。
        mockMvc.perform(post(root + "/upload-batches/" + batch + "/cancel").header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cancelledCount").value(1));
        mockMvc.perform(post(root + "/upload-jobs/prepare")
                        .header("satoken", token)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("batchId", batch, "originalName", "new.txt", "declaredSizeBytes", 1))))
                .andExpect(status().isConflict());
        mockMvc.perform(post(jobRoot + "/start").header("satoken", token)).andExpect(status().isConflict());
    }

    /** 空间限制同时约束旧资产上传、独立队列与制作暂存附件，服务器拒绝伪造类型和配额超限。 */
    @Test
    void workspacePolicyConstrainsEveryUploadEntry() throws Exception {
        String owner = registerAndLogin("upload-policy-owner");
        String producer = registerAndLogin("upload-policy-producer");
        String workspace = createWorkspace(owner, "上传策略");
        addMember(owner, workspace, producer, List.of("PRODUCER"));
        String root = "/api/v1/workspaces/" + workspace;
        Map<String, Object> limits = Map.of(
                "allowedExtensions",
                List.of("txt"),
                "maxFileSizeBytes",
                8,
                "workspaceQuotaBytes",
                10,
                "lockVersion",
                0);
        mockMvc.perform(put(root + "/upload-policy")
                        .header("satoken", producer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(limits)))
                .andExpect(status().isForbidden());
        mockMvc.perform(put(root + "/upload-policy")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(limits)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lockVersion").value(1));
        mockMvc.perform(put(root + "/upload-policy")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(limits)))
                .andExpect(status().isConflict());
        mockMvc.perform(get(root + "/upload-policy").header("satoken", producer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.maxFileSizeBytes").value(8))
                .andExpect(jsonPath("$.data.workspaceQuotaBytes").value(10));
        String asset = createAsset(owner, workspace, "一致性附件");
        uploadFile(owner, workspace, asset, "forbidden.pdf", "application/pdf", "%PDF".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isBadRequest());
        uploadFile(owner, workspace, asset, "fake.txt", "image/png", new byte[] {(byte) 137, 80, 78, 71, 13, 10, 26, 10
                })
                .andExpect(status().isBadRequest());
        uploadFile(owner, workspace, asset, "first.txt", "text/plain", "123456".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isCreated());
        // 同摘要复用不额外计入空间配额。
        uploadFile(owner, workspace, asset, "same.txt", "text/plain", "123456".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isCreated());
        uploadFile(owner, workspace, asset, "next.txt", "text/plain", "abcdef".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isBadRequest());
        String batch = createUploadBatchForTest(owner, root);
        JsonNode oversized = prepareUploadForTest(owner, root, batch, "large.txt", 9, null, UUID.randomUUID());
        assertThat(oversized.path("status").asText()).isEqualTo("FAILED");
        assertThat(oversized.path("failureCode").asText()).isEqualTo("FILE_TOO_LARGE");
        JsonNode queued = prepareUploadForTest(owner, root, batch, "queued.txt", 6, null, UUID.randomUUID());
        String jobRoot = root + "/upload-jobs/" + queued.path("id").asText();
        mockMvc.perform(post(jobRoot + "/start").header("satoken", owner)).andExpect(status().isOk());
        mockMvc.perform(multipart(jobRoot + "/content")
                        .file(new MockMultipartFile(
                                "file", "queued.txt", "text/plain", "qwerty".getBytes(StandardCharsets.UTF_8)))
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failureCode").value("WORKSPACE_QUOTA_EXCEEDED"));
        mockMvc.perform(get(root + "/operations/metrics").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.quotaBytes").value(10))
                .andExpect(jsonPath("$.data.usedBytes").value(6))
                .andExpect(jsonPath("$.data.activity.uploadFailed").value(2));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM file_object WHERE workspace_id=?",
                        Long.class,
                        UUID.fromString(workspace)))
                .isEqualTo(1);
    }

    /** 重试创建独立 RETRYING 记录，原失败历史保留，断网超时项可再次选择文件。 */
    @Test
    void preparedRetryPreservesOriginalFailureAndTimeoutRecovery() throws Exception {
        String token = registerAndLogin("prepared-retry");
        String workspace = createWorkspace(token, "重试记录");
        String root = "/api/v1/workspaces/" + workspace;
        String batch = createUploadBatchForTest(token, root);
        String original = prepareUploadForTest(token, root, batch, "empty.txt", 0, null, UUID.randomUUID())
                .path("id")
                .asText();
        mockMvc.perform(post(root + "/upload-jobs/" + original + "/start").header("satoken", token))
                .andExpect(status().isOk());
        mockMvc.perform(multipart(root + "/upload-jobs/" + original + "/content")
                        .file(new MockMultipartFile("file", "empty.txt", "text/plain", new byte[0]))
                        .header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"));
        JsonNode retried = prepareUploadForTest(token, root, batch, "replacement.txt", 5, original, UUID.randomUUID());
        assertThat(retried.path("status").asText()).isEqualTo("RETRYING");
        assertThat(retried.path("retryOfJobId").asText()).isEqualTo(original);
        mockMvc.perform(post(root + "/upload-jobs/prepare")
                        .header("satoken", token)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("batchId", batch, "originalName", "replacement.txt", "retryOfJobId", original))))
                .andExpect(status().isConflict());
        String retriedId = retried.path("id").asText();
        jdbcTemplate.update(
                "UPDATE upload_job SET updated_at=clock_timestamp()-interval '31 minutes' WHERE workspace_id=? AND id=?",
                UUID.fromString(workspace),
                UUID.fromString(retriedId));
        uploadRecovery().recover();
        mockMvc.perform(get(root + "/upload-jobs/" + retriedId).header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failureCode").value("UPLOAD_TIMEOUT"));
        mockMvc.perform(get(root + "/upload-jobs/" + original).header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"));
    }

    /** 取消与接收并发时，迟到的字节和预检结果不能产生文件或复活任务。 */
    @Test
    void cancellationDuringReceiveNeverRevivesTheTask() throws Exception {
        String token = registerAndLogin("cancel-receive");
        String workspace = createWorkspace(token, "取消传输");
        String root = "/api/v1/workspaces/" + workspace;
        String batch = createUploadBatchForTest(token, root);
        String job = prepareUploadForTest(token, root, batch, "slow.txt", 5, null, UUID.randomUUID())
                .path("id")
                .asText();
        String actor = currentMembership(token, workspace).path("userId").asText();
        mockMvc.perform(post(root + "/upload-jobs/" + job + "/start").header("satoken", token))
                .andExpect(status().isOk());
        var reading = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        java.io.InputStream input = new java.io.ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public synchronized int read(byte[] buffer, int offset, int length) {
                reading.countDown();
                try {
                    if (!release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                        throw new IllegalStateException("测试读取等待超时");
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(error);
                }
                return super.read(buffer, offset, length);
            }
        };
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var future = executor.submit(() -> uploadTransfers.receive(
                    UUID.fromString(workspace),
                    UUID.fromString(job),
                    new com.contentaiops.platform.application.file.FileUploadCommand(
                            "slow.txt", "text/plain", 5, input),
                    UUID.fromString(actor),
                    new com.contentaiops.platform.application.context.RequestMetadata(
                            "cancel-receive", "cancel-receive")));
            assertThat(reading.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            mockMvc.perform(post(root + "/upload-jobs/" + job + "/cancel").header("satoken", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("CANCELLED"));
            release.countDown();
            try {
                future.get(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (java.util.concurrent.ExecutionException expected) {
                assertThat(expected.getCause()).isInstanceOf(ApplicationExceptions.Conflict.class);
            }
        } finally {
            release.countDown();
        }
        mockMvc.perform(get(root + "/upload-jobs/" + job).header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM file_object WHERE workspace_id=?",
                        Long.class,
                        UUID.fromString(workspace)))
                .isZero();
    }

    /** 客户端主动报告中断后可立即创建重试，不依赖后台三十分钟恢复。 */
    @Test
    void interruptedNetworkAttemptCanBeRetriedImmediately() throws Exception {
        String token = registerAndLogin("network-interrupted");
        String workspace = createWorkspace(token, "断网上传");
        String root = "/api/v1/workspaces/" + workspace;
        String batch = createUploadBatchForTest(token, root);
        String job = prepareUploadForTest(token, root, batch, "network.txt", 5, null, UUID.randomUUID())
                .path("id")
                .asText();
        mockMvc.perform(post(root + "/upload-jobs/" + job + "/start").header("satoken", token))
                .andExpect(status().isOk());
        mockMvc.perform(post(root + "/upload-jobs/" + job + "/interrupt").header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failureCode").value("UPLOAD_INTERRUPTED"));
        JsonNode retry = prepareUploadForTest(token, root, batch, "network.txt", 5, job, UUID.randomUUID());
        assertThat(retry.path("status").asText()).isEqualTo("RETRYING");
        assertThat(retry.path("retryOfJobId").asText()).isEqualTo(job);
    }

    /** 只读角色扩大查询范围时不能扩大制作人的任务和批次写入范围。 */
    @Test
    void broadReadRoleCannotMutateOtherUploadTasks() throws Exception {
        String owner = registerAndLogin("upload-scope-owner");
        String reader = registerAndLogin("upload-scope-reader");
        String workspace = createWorkspace(owner, "上传写入范围");
        addMember(owner, workspace, reader, List.of("VIEWER", "PRODUCER"));
        String root = "/api/v1/workspaces/" + workspace;
        String batch = createUploadBatchForTest(owner, root);
        String job = prepareUploadForTest(owner, root, batch, "owner.txt", 5, null, UUID.randomUUID())
                .path("id")
                .asText();
        mockMvc.perform(get(root + "/upload-jobs/" + job).header("satoken", reader))
                .andExpect(status().isOk());
        mockMvc.perform(post(root + "/upload-jobs/" + job + "/cancel").header("satoken", reader))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(root + "/upload-jobs/" + job + "/confirm")
                        .header("satoken", reader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"SKIP\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(root + "/upload-batches/" + batch + "/cancel").header("satoken", reader))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(root + "/upload-jobs/prepare")
                        .header("satoken", reader)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("batchId", batch, "originalName", "reader.txt", "declaredSizeBytes", 1))))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(root + "/upload-jobs/" + job).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("QUEUED"));
        String ownBatch = createUploadBatchForTest(reader, root);
        prepareUploadForTest(reader, root, ownBatch, "mine.txt", 1, null, UUID.randomUUID());
        mockMvc.perform(post(root + "/upload-batches/" + ownBatch + "/cancel").header("satoken", reader))
                .andExpect(status().isOk());
    }

    /** 同幂等键变更声明大小必须冲突，跨批次并发也只能创建一个任务。 */
    @Test
    void prepareRejectsChangedSizeAndSerializesCrossBatchKeys() throws Exception {
        String token = registerAndLogin("prepare-key-owner");
        String workspace = createWorkspace(token, "准备幂等");
        String root = "/api/v1/workspaces/" + workspace;
        String first = createUploadBatchForTest(token, root);
        String second = createUploadBatchForTest(token, root);
        UUID key = UUID.randomUUID();
        prepareUploadForTest(token, root, first, "same.txt", 5, null, key);
        mockMvc.perform(post(root + "/upload-jobs/prepare")
                        .header("satoken", token)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "batchId",
                                first,
                                "originalName",
                                "same.txt",
                                "declaredMimeType",
                                "text/plain",
                                "declaredSizeBytes",
                                6))))
                .andExpect(status().isConflict());
        UUID concurrentKey = UUID.randomUUID();
        var gate = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
            for (String batch : List.of(first, second))
                results.add(executor.submit(() -> {
                    if (!gate.await(10, java.util.concurrent.TimeUnit.SECONDS))
                        throw new IllegalStateException("测试准备等待超时");
                    return mockMvc.perform(post(root + "/upload-jobs/prepare")
                                    .header("satoken", token)
                                    .header("Idempotency-Key", concurrentKey)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(Map.of(
                                            "batchId",
                                            batch,
                                            "originalName",
                                            "concurrent.txt",
                                            "declaredMimeType",
                                            "text/plain",
                                            "declaredSizeBytes",
                                            5))))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                }));
            gate.countDown();
            var statuses = new java.util.ArrayList<Integer>();
            for (var result : results) statuses.add(result.get(10, java.util.concurrent.TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        }
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM upload_job WHERE workspace_id=? AND original_name='concurrent.txt'",
                        Long.class,
                        UUID.fromString(workspace)))
                .isEqualTo(1);
    }

    /** 完整清单绑定本人任务，验证乱序续传、重复提交、同名异文、隔离和唯一入库。 */
    @Test
    void chunkedUploadResumesOnlyTheOriginalFileAndReusesIntake() throws Exception {
        String token = registerAndLogin("parts-owner");
        String peer = registerAndLogin("parts-other");
        String ws = createWorkspace(token, "受控分片");
        addMember(token, ws, peer, List.of("OPERATOR"));
        String other = createWorkspace(token, "其他上传空间");
        String root = "/api/v1/workspaces/" + ws;
        String batch = createUploadBatchForTest(token, root);
        byte[] head = "a".repeat(4 * 1024 * 1024).getBytes(StandardCharsets.UTF_8);
        byte[] tail = "结束".getBytes(StandardCharsets.UTF_8);
        String job = prepareUploadForTest(
                        token, root, batch, "guide.txt", head.length + tail.length, null, UUID.randomUUID())
                .path("id")
                .asText();
        String jobRoot = root + "/upload-jobs/" + job;
        String path = jobRoot + "/parts";
        mockMvc.perform(post(jobRoot + "/start").header("satoken", token)).andExpect(status().isOk());
        manifest(path, token, List.of(partHash(head))).andExpect(status().isBadRequest());
        manifest(path, token, List.of(partHash(head), partHash(tail)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.receivedBytes").value(0));
        mockMvc.perform(get(path).header("satoken", peer)).andExpect(status().isNotFound());
        mockMvc.perform(get(path.replace(ws, other)).header("satoken", token)).andExpect(status().isNotFound());
        mockMvc.perform(get(jobRoot).header("satoken", peer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.receivedPartBytes").doesNotExist());
        mockMvc.perform(multipart(jobRoot + "/content")
                        .file(new MockMultipartFile("file", "guide.txt", "text/plain", tail))
                        .header("satoken", token))
                .andExpect(status().isConflict());
        part(path, 1, peer, tail).andExpect(status().isNotFound());
        part(path, 1, token, new byte[] {1}).andExpect(status().isBadRequest());
        part(path, 2, token, tail).andExpect(status().isBadRequest());
        part(path, 1, token, tail).andExpect(status().isOk());
        part(path, 1, token, tail).andExpect(status().isOk());
        part(path, 1, token, new byte[tail.length]).andExpect(status().isConflict());
        mockMvc.perform(post(path + "/complete").header("satoken", token)).andExpect(status().isConflict());
        manifest(path, token, List.of(partHash(new byte[head.length]), partHash(tail)))
                .andExpect(status().isConflict());
        manifest(path, token, List.of(partHash(head), partHash(tail)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.received[0]").value(1));
        mockMvc.perform(get(jobRoot).header("satoken", token))
                .andExpect(jsonPath("$.data.receivedPartBytes").value(tail.length))
                .andExpect(jsonPath("$.data.declaredSizeBytes").value(head.length + tail.length));
        mockMvc.perform(get(path).header("satoken", token))
                .andExpect(jsonPath("$.data.receivedBytes").value(tail.length));
        part(path, 0, token, head).andExpect(status().isOk());
        var digest = java.security.MessageDigest.getInstance("SHA-256");
        digest.update(head);
        var expected = java.util.HexFormat.of().formatHex(digest.digest(tail));
        var complete = mockMvc.perform(post(path + "/complete").header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("READY_FOR_CONFIRM"))
                .andExpect(jsonPath("$.data.sha256").value(expected))
                .andExpect(jsonPath("$.data.sizeBytes").value(head.length + tail.length))
                .andReturn();
        String id = dataValue(complete, "fileId");
        mockMvc.perform(post(path + "/complete").header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fileId").value(id));
        mockMvc.perform(get(path).header("satoken", token)).andExpect(status().isNotFound());
        part(path, 1, token, tail).andExpect(status().isConflict());
        processing.runBatch(100);
        mockMvc.perform(get(jobRoot).header("satoken", token))
                .andExpect(jsonPath("$.data.fileSecurityStatus").value("CLEAN"));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM upload_job_part WHERE workspace_id=?",
                        Integer.class,
                        UUID.fromString(ws)))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM file_object WHERE workspace_id=?", Integer.class, UUID.fromString(ws)))
                .isEqualTo(1);
    }
    /** 暂存按声明全额占用，取消后释放，空间收紧策略不能用旧清单继续写入。 */
    @Test
    void partReservationsAndUpdatedLimitsApplyBeforeStorage() throws Exception {
        String token = registerAndLogin("parts-budget");
        String root = "/api/v1/workspaces/" + createWorkspace(token, "暂存预算");
        String batch = createUploadBatchForTest(token, root);
        byte[] data = "12345678".getBytes(StandardCharsets.UTF_8);
        var hashes = List.of(partHash(data));
        var limits = new java.util.HashMap<String, Object>();
        limits.put("allowedExtensions", List.of("txt"));
        limits.put("workspaceQuotaBytes", 10);
        limits.put("maxFileSizeBytes", 8);
        limits.put("lockVersion", 0);
        mockMvc.perform(put(root + "/upload-policy")
                        .header("satoken", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(limits)))
                .andExpect(status().isOk());
        var jobs = new java.util.ArrayList<String>();
        for (int i = 0; i < 2; i++) {
            String id = prepareUploadForTest(
                            token, root, batch, "sample" + i + ".txt", data.length, null, UUID.randomUUID())
                    .path("id")
                    .asText();
            String path = root + "/upload-jobs/" + id;
            mockMvc.perform(post(path + "/start").header("satoken", token)).andExpect(status().isOk());
            jobs.add(path);
        }
        manifest(jobs.getFirst() + "/parts", token, hashes).andExpect(status().isOk());
        String path = jobs.getLast() + "/parts";
        manifest(path, token, hashes).andExpect(status().isConflict());
        mockMvc.perform(post(jobs.getFirst() + "/cancel").header("satoken", token))
                .andExpect(status().isOk());
        manifest(path, token, hashes).andExpect(status().isOk());
        limits.put("maxFileSizeBytes", 7);
        limits.put("lockVersion", 1);
        mockMvc.perform(put(root + "/upload-policy")
                        .header("satoken", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(limits)))
                .andExpect(status().isOk());
        part(path, 0, token, data).andExpect(status().isConflict());
        manifest(path, token, hashes).andExpect(status().isConflict());
        mockMvc.perform(get(jobs.getLast()).header("satoken", token))
                .andExpect(jsonPath("$.data.receivedPartBytes").value(0));
    }
    /** 取消、超时和预检失败各自清除未扫描分片，禁止恢复已结束的尝试。 */
    @Test
    void partsArePurgedOnCancelTimeoutAndQuarantine() throws Exception {
        String token = registerAndLogin("parts-cleanup");
        String ws = createWorkspace(token, "临时分片清理");
        String root = "/api/v1/workspaces/" + ws;
        byte[] content = "%PDF-1.4".getBytes(StandardCharsets.UTF_8);
        for (String reason : List.of("cancel", "batch", "timeout", "precheck")) {
            String batch = createUploadBatchForTest(token, root);
            String id = prepareUploadForTest(
                            token, root, batch, "mismatch.txt", content.length, null, UUID.randomUUID())
                    .path("id")
                    .asText();
            String job = root + "/upload-jobs/" + id;
            mockMvc.perform(post(job + "/start").header("satoken", token)).andExpect(status().isOk());
            manifest(job + "/parts", token, List.of(partHash(content))).andExpect(status().isOk());
            part(job + "/parts", 0, token, content).andExpect(status().isOk());
            switch (reason) {
                case "cancel" -> mockMvc.perform(post(job + "/cancel").header("satoken", token))
                        .andExpect(status().isOk());
                case "batch" -> mockMvc.perform(post(root + "/upload-batches/" + batch + "/cancel")
                                .header("satoken", token))
                        .andExpect(status().isOk());
                case "timeout" -> {
                    jdbcTemplate.update(
                            "UPDATE upload_job SET updated_at=now()-interval '31 minutes' WHERE workspace_id=? AND id=?",
                            UUID.fromString(ws),
                            UUID.fromString(id));
                    uploadRecovery().recover();
                    mockMvc.perform(get(job).header("satoken", token))
                            .andExpect(jsonPath("$.data.failureCode").value("UPLOAD_TIMEOUT"));
                }
                case "precheck" -> mockMvc.perform(post(job + "/parts/complete").header("satoken", token))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.status").value("QUARANTINED"));
            }
            mockMvc.perform(get(job + "/parts").header("satoken", token)).andExpect(status().isNotFound());
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT count(*) FROM upload_job_part WHERE workspace_id=?",
                            Integer.class,
                            UUID.fromString(ws)))
                    .isZero();
        }
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM file_object WHERE workspace_id=?", Integer.class, UUID.fromString(ws)))
                .isZero();
    }
    /** 计算测试分片摘要，使用真正的字节序列。 */
    private String partHash(byte[] bytes) throws Exception {
        return java.util.HexFormat.of()
                .formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    /** 按序号提交单片。 */
    private org.springframework.test.web.servlet.ResultActions part(String path, int number, String token, byte[] bytes)
            throws Exception {
        return mockMvc.perform(multipart(path + "/" + number)
                .file(new MockMultipartFile("file", "part.bin", "application/octet-stream", bytes))
                .header("satoken", token));
    }
    /** 通过真实 JSON 接口提交完整摘要清单。 */
    private org.springframework.test.web.servlet.ResultActions manifest(String path, String token, List<String> hashes)
            throws Exception {
        return mockMvc.perform(post(path)
                .header("satoken", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(Map.of("hashes", hashes))));
    }

    /** 接收者真正开始读取时续期，后台不能用旧阶段时间误判新传输超时。 */
    @Test
    void claimingContentRefreshesTheRecoveryDeadline() throws Exception {
        String token = registerAndLogin("claim-lease-owner");
        String workspace = createWorkspace(token, "接收租期");
        String root = "/api/v1/workspaces/" + workspace;
        String batch = createUploadBatchForTest(token, root);
        String job = prepareUploadForTest(token, root, batch, "lease.txt", 5, null, UUID.randomUUID())
                .path("id")
                .asText();
        String actor = currentMembership(token, workspace).path("userId").asText();
        mockMvc.perform(post(root + "/upload-jobs/" + job + "/start").header("satoken", token))
                .andExpect(status().isOk());
        jdbcTemplate.update(
                "UPDATE upload_job SET updated_at=clock_timestamp()-interval '31 minutes' WHERE workspace_id=? AND id=?",
                UUID.fromString(workspace),
                UUID.fromString(job));
        uploadSessions.claim(
                UUID.fromString(workspace),
                UUID.fromString(job),
                UUID.fromString(actor),
                new com.contentaiops.platform.application.context.RequestMetadata("lease", "lease"));
        uploadRecovery().recover();
        mockMvc.perform(get(root + "/upload-jobs/" + job).header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("UPLOADING"));
    }

    /** 共享批次封闭后，未被当前操作者取消的条目也不能继续确认写入资产。 */
    @Test
    void closedBatchBlocksUncancelledSharedTaskConfirmation() throws Exception {
        String operator = registerAndLogin("shared-batch-operator");
        String producer = registerAndLogin("shared-batch-producer");
        String workspace = createWorkspace(operator, "共享批次封闭");
        addMember(operator, workspace, producer, List.of("PRODUCER"));
        String root = "/api/v1/workspaces/" + workspace;
        String batch = createUploadBatchForTest(producer, root);
        var ready = dataNode(mockMvc.perform(multipart(root + "/upload-jobs")
                        .file(new MockMultipartFile(
                                "file", "shared.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8)))
                        .param("batchId", batch)
                        .header("satoken", operator))
                .andExpect(status().isCreated())
                .andReturn());
        String job = ready.path("id").asText();
        byte[] bytes = "shared".getBytes(StandardCharsets.UTF_8);
        String pending = root + "/upload-jobs/"
                + prepareUploadForTest(operator, root, batch, "pending.txt", bytes.length, null, UUID.randomUUID())
                        .path("id")
                        .asText();
        mockMvc.perform(post(pending + "/start").header("satoken", operator)).andExpect(status().isOk());
        manifest(pending + "/parts", operator, List.of(partHash(bytes))).andExpect(status().isOk());
        part(pending + "/parts", 0, operator, bytes).andExpect(status().isOk());
        mockMvc.perform(post(root + "/upload-batches/" + batch + "/cancel").header("satoken", producer))
                .andExpect(status().isOk());
        mockMvc.perform(get(pending).header("satoken", operator))
                .andExpect(jsonPath("$.data.status").value("UPLOADING"))
                .andExpect(jsonPath("$.data.receivedPartBytes").doesNotExist());
        mockMvc.perform(post(pending + "/parts/complete").header("satoken", operator))
                .andExpect(status().isConflict());
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM upload_job_part WHERE workspace_id=?",
                        Integer.class,
                        UUID.fromString(workspace)))
                .isZero();
        mockMvc.perform(post(root + "/upload-jobs/" + job + "/confirm")
                        .header("satoken", operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"CREATE_ASSET\",\"title\":\"迟到确认\"}"))
                .andExpect(status().isConflict());
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM asset WHERE workspace_id=?", Long.class, UUID.fromString(workspace)))
                .isZero();
    }

    @Autowired
    private com.contentaiops.platform.application.port.out.file.ContentFileRepository lifecycleFiles;

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private com.contentaiops.platform.application.port.out.file.FileStorage lifecycleStorage;

    /** 复用启动时的同卷日志，模拟事务回调缺失。 */
    @Autowired
    private com.contentaiops.platform.application.file.PurgeJournal purgeJournal;

    /** 引擎升级在真实 PostgreSQL 上重置不可信的旧检查。 */
    @Autowired
    private com.contentaiops.platform.infrastructure.mapper.ContentFileMapper scanFiles;

    /** 回滚隔离全实例复扫，避免影响其他用例积累的合成任务。 */
    @Test
    void realScannerUpgradePreservesEvidenceAndBlocksOldCleanResults() throws Exception {
        var token = registerAndLogin("scan-upgrade");
        var ws = createWorkspace(token, "扫描升级");
        var file = createLifecycleOrphan(ws, "legacy", OffsetDateTime.now(clock));
        var trusted = createLifecycleOrphan(ws, "verified", OffsetDateTime.now(clock));
        var tx = new org.springframework.transaction.support.TransactionTemplate(lifecycleTransactions);
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbcTemplate.update("UPDATE file_object SET security_status='CLEAN' WHERE id=?", file.id());
            jdbcTemplate.update(
                    "UPDATE file_object SET security_status='CLEAN',scan_engine='clamav',scanned_at=now() WHERE id=?",
                    trusted.id());
            assertThat(scanFiles.queueUnverifiedFiles(3)).isPositive();
            assertThat(scanFiles.queueUnverifiedFiles(3)).isZero();
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT security_status FROM file_object WHERE id=?", String.class, file.id()))
                    .isEqualTo("NOT_SCANNED");
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT security_status FROM file_object WHERE id=?", String.class, trusted.id()))
                    .isEqualTo("CLEAN");
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT count(*) FROM file_processing_task WHERE workspace_id=? AND status='PENDING' AND file_object_id=?",
                            Integer.class,
                            file.workspaceId(),
                            file.id()))
                    .isOne();
            jdbcTemplate.update(
                    "UPDATE file_processing_task SET status='COMPLETED', attempts=2 WHERE file_object_id=?", file.id());
            jdbcTemplate.update(
                    "UPDATE file_object SET security_status='CLEAN',scan_engine='signature-eicar',scanned_at=now() WHERE id=?",
                    file.id());
            assertThat(scanFiles.queueUnverifiedFiles(3)).isOne();
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT attempts FROM file_processing_task WHERE file_object_id=?",
                            Integer.class,
                            file.id()))
                    .isZero();
        });
    }

    /** 在独立 JVM 强制退出。用新的启动对账实例验证重启后字节、墓碑和配额一致。 */
    @Test
    void reconcilesHardStopsAtEveryPurgeBoundary() throws Exception {
        String owner = registerAndLogin("crash-boundaries");
        var config = new com.contentaiops.platform.infrastructure.config.FileStorageConfiguration();
        var tx = new org.springframework.transaction.support.TransactionTemplate(lifecycleTransactions);
        for (var phase : PurgeCrashProcess.Phase.values()) {
            String ws = createWorkspace(owner, "强制中断" + phase);
            var file = createLifecycleOrphan(ws, "isolated crash test", OffsetDateTime.now(clock));
            var builder = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Xmx64m",
                    "-cp",
                    System.getProperty("java.class.path"),
                    PurgeCrashProcess.class.getName(),
                    phase.name(),
                    STORAGE_ROOT.toString(),
                    ws,
                    file.id().toString());
            builder.environment().put("TEST_JDBC_URL", POSTGRES.getJdbcUrl());
            builder.environment().put("TEST_DB_USER", POSTGRES.getUsername());
            builder.environment().put("TEST_DB_PASSWORD", POSTGRES.getPassword());
            var child = builder.redirectErrorStream(true).start();
            try {
                assertThat(child.waitFor(30, java.util.concurrent.TimeUnit.SECONDS))
                        .isTrue();
                assertThat(child.exitValue())
                        .as(new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8))
                        .isEqualTo(PurgeCrashProcess.INTERRUPTED);
            } finally {
                if (child.isAlive()) child.destroyForcibly().waitFor();
            }
            Path pending = STORAGE_ROOT.resolve(".pending-purge");
            assertThat(pending).isNotEmptyDirectory();
            assertThat(lifecycleStorage.exists(file.objectKey())).isEqualTo(phase == PurgeCrashProcess.Phase.STAGED);
            boolean committed = phase == PurgeCrashProcess.Phase.AFTER_COMMIT;
            for (int run = 0; run < 2; run++) {
                config.recoverPurges(config.purgeJournal(STORAGE_ROOT.toString()), lifecycleStorage, lifecycleFiles, tx)
                        .afterSingletonsInstantiated();
                assertThat(pending).isEmptyDirectory();
                assertThat(lifecycleFiles.sumStoredBytes(file.workspaceId()))
                        .isEqualTo(committed ? 0 : file.sizeBytes());
                assertThat(lifecycleFiles
                                .findById(file.workspaceId(), file.id())
                                .orElseThrow()
                                .lifecycleStatus()
                                .name())
                        .isEqualTo(committed ? "DELETED" : "ACTIVE");
                assertThat(lifecycleStorage.exists(file.objectKey())).isEqualTo(!committed);
                if (!committed)
                    assertThat(Files.readString(STORAGE_ROOT.resolve(file.objectKey())))
                            .isEqualTo("isolated crash test");
            }
        }
    }

    /** 模拟暂存完成及原件删除后进程中断，重启对账不能重复扣费或覆盖损坏证据。 */
    @Test
    void recoversInterruptedPurgesWithoutReplayingCommands() throws Exception {
        var owner = registerAndLogin("purge-recovery");
        var ws = createWorkspace(owner, "清理恢复");
        var file = createLifecycleOrphan(ws, "retained", OffsetDateTime.now(clock));
        var tx = new org.springframework.transaction.support.TransactionTemplate(lifecycleTransactions);
        Path copy = purgeJournal.stage(file, lifecycleStorage);
        purgeJournal.recover(lifecycleStorage, lifecycleFiles, tx);
        assertThat(copy).doesNotExist();
        copy = purgeJournal.stage(file, lifecycleStorage);
        lifecycleStorage.delete(file.objectKey());
        var original = Files.readAllBytes(copy);
        Files.writeString(copy, "bad");
        try {
            assertThatThrownBy(() -> purgeJournal.recover(lifecycleStorage, lifecycleFiles, tx))
                    .isInstanceOf(com.contentaiops.platform.application.error.ApplicationExceptions.BadRequest.class);
            assertThat(copy).exists();
            assertThat(lifecycleStorage.exists(file.objectKey())).isFalse();
        } finally {
            Files.write(copy, original);
        }
        purgeJournal.recover(lifecycleStorage, lifecycleFiles, tx);
        purgeJournal.recover(lifecycleStorage, lifecycleFiles, tx);
        assertThat(copy).doesNotExist();
        try (var input = lifecycleStorage.open(file.objectKey())) {
            assertThat(input.readAllBytes()).isEqualTo(original);
        }
        assertThat(lifecycleFiles.sumStoredBytes(file.workspaceId())).isEqualTo(original.length);
    }

    @Autowired
    private com.contentaiops.platform.application.file.FileLifecycleService fileLifecycle;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager lifecycleTransactions;

    /** 默认删除归档保留字节，旧版本拒绝，损坏内容不能恢复或复用。 */
    @Test
    void fileArchiveRestoreAndIntegrityPreserveOriginalBytesAndSafety() throws Exception {
        String owner = registerAndLogin("life-archive");
        String ws = createWorkspace(owner, "归档恢复");
        String asset = createAsset(owner, ws, "生命周期草稿");
        String root = "/api/v1/workspaces/" + ws;
        byte[] bytes = "lifecycle source".getBytes(StandardCharsets.UTF_8);
        String id = dataValue(
                uploadFile(owner, ws, asset, "source.txt", "text/plain", bytes)
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        processing.runBatch(100);
        var current = fileLifecycleForTest(owner, root, id);
        long version = current.path("lockVersion").asLong();
        mockMvc.perform(post(root + "/files/" + id + "/archive")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("lockVersion", version + 1, "reason", "错误版本"))))
                .andExpect(status().isConflict());
        var archived =
                dataNode(mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                                        root + "/files/" + id)
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(
                                        Map.of("lockVersion", version, "reason", "不再使用"))))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.lifecycleStatus").value("ARCHIVED"))
                        .andReturn());
        var file = lifecycleFiles
                .findById(UUID.fromString(ws), UUID.fromString(id))
                .orElseThrow();
        assertThat(lifecycleStorage.exists(file.objectKey())).isTrue();
        assertThat(lifecycleFiles.sumStoredBytes(UUID.fromString(ws))).isEqualTo(bytes.length);
        mockMvc.perform(get(root + "/files")
                        .param("lifecycleStatus", "ARCHIVED")
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].fileId").value(id))
                .andExpect(jsonPath("$.data.items.length()").value(1));
        mockMvc.perform(get(root + "/files/" + id + "/content").header("satoken", owner))
                .andExpect(status().isConflict());
        mockMvc.perform(get(root + "/assets/" + asset + "/files").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].lifecycleStatus").value("ARCHIVED"));
        uploadFile(owner, ws, asset, "again.txt", "text/plain", bytes).andExpect(status().isConflict());
        Files.write(STORAGE_ROOT.resolve(file.objectKey()), "corrupt".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(post(root + "/files/" + id + "/restore")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion", archived.path("lockVersion").asLong(), "reason", "核对恢复"))))
                .andExpect(status().isBadRequest());
        assertThat(fileLifecycleForTest(owner, root, id).path("lifecycleStatus").asText())
                .isEqualTo("ARCHIVED");
        Files.write(STORAGE_ROOT.resolve(file.objectKey()), bytes);
        mockMvc.perform(post(root + "/files/" + id + "/restore")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion", archived.path("lockVersion").asLong(), "reason", "补正后恢复"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lifecycleStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.securityStatus").value("CLEAN"));
        mockMvc.perform(get(root + "/files/" + id + "/content").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(content().bytes(bytes));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE workspace_id=? AND object_id=? AND action IN ('FILE_ARCHIVE','FILE_RESTORE')",
                        Long.class,
                        UUID.fromString(ws),
                        UUID.fromString(id)))
                .isEqualTo(2);
    }

    /** 只读组合角色不扩大生命周期写入范围，共享去重对象也不能由制作人全局改动。 */
    @Test
    void fileLifecycleSeparatesReadWriteAndSharedOwnership() throws Exception {
        String owner = registerAndLogin("life-scope-owner");
        String producer = registerAndLogin("life-scope-producer");
        String outsider = registerAndLogin("life-scope-outside");
        String ws = createWorkspace(owner, "生命周期范围");
        addMember(owner, ws, producer, List.of("VIEWER", "PRODUCER"));
        String root = "/api/v1/workspaces/" + ws;
        String asset = createAsset(owner, ws, "他人草稿");
        byte[] bytes = "shared lifecycle".getBytes(StandardCharsets.UTF_8);
        String id = dataValue(
                uploadFile(owner, ws, asset, "shared.txt", "text/plain", bytes)
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        var visible = fileLifecycleForTest(producer, root, id);
        assertThat(visible.path("canManage").asBoolean()).isFalse();
        mockMvc.perform(post(root + "/files/" + id + "/archive")
                        .header("satoken", producer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion", visible.path("lockVersion").asLong(), "reason", "越权"))))
                .andExpect(status().isNotFound());
        String ownAsset = createAsset(producer, ws, "本人草稿");
        uploadFile(producer, ws, ownAsset, "shared.txt", "text/plain", bytes)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.fileId").value(id));
        assertThat(fileLifecycleForTest(producer, root, id).path("canManage").asBoolean())
                .isFalse();
        String own = dataValue(
                uploadFile(
                                producer,
                                ws,
                                ownAsset,
                                "own.txt",
                                "text/plain",
                                "mine only".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        var ownView = fileLifecycleForTest(producer, root, own);
        mockMvc.perform(post(root + "/files/" + own + "/archive")
                        .header("satoken", producer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion", ownView.path("lockVersion").asLong(), "reason", "本人归档"))))
                .andExpect(status().isOk());
        mockMvc.perform(get(root + "/files").header("satoken", outsider)).andExpect(status().isForbidden());
        String privateId = dataValue(
                uploadFile(
                                owner,
                                ws,
                                asset,
                                "private.txt",
                                "text/plain",
                                "private source".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        var member = currentMembership(producer, ws);
        updateMember(
                        owner,
                        ws,
                        member.path("userId").asText(),
                        List.of("PRODUCER"),
                        "ACTIVE",
                        member.path("lockVersion").asLong())
                .andExpect(status().isOk());
        mockMvc.perform(get(root + "/files/" + privateId + "/lifecycle").header("satoken", producer))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(root + "/files")
                        .param("lifecycleStatus", "ARCHIVED")
                        .header("satoken", producer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].fileId").value(own));
        String otherWs = createWorkspace(owner, "另一个空间");
        mockMvc.perform(get("/api/v1/workspaces/" + otherWs + "/files/" + id + "/lifecycle")
                        .header("satoken", owner))
                .andExpect(status().isNotFound());
    }

    /** 归档与不可变版本确认使用同一空间锁，不能提交引用归档文件的版本。 */
    @Test
    void archiveRacingVersionConfirmationNeverBreaksFrozenReferences() throws Exception {
        String owner = registerAndLogin("life-race");
        String ws = createWorkspace(owner, "归档引用竞争");
        String root = "/api/v1/workspaces/" + ws;
        String asset = createAsset(owner, ws, "版本目标");
        var upload = dataNode(
                uploadJob(owner, ws, "", "race.txt", "text/plain", "race source".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn());
        String file = upload.path("fileId").asText();
        String job = upload.path("id").asText();
        long version =
                fileLifecycleForTest(owner, root, file).path("lockVersion").asLong();
        String body = objectMapper.writeValueAsString(Map.of(
                "action",
                "APPEND_VERSION",
                "assetId",
                asset,
                "content",
                Map.of("title", "并发稿件", "typeCode", "guide", "fileIds", List.of(file), "sourceLicense", Map.of())));
        var gate = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var archive = executor.submit(() -> {
                if (!gate.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("并发归档等待超时");
                return mockMvc.perform(post(root + "/files/" + file + "/archive")
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(
                                        Map.of("lockVersion", version, "reason", "归档竞争"))))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            });
            var confirm = executor.submit(() -> {
                if (!gate.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("并发确认等待超时");
                return mockMvc.perform(post(root + "/upload-jobs/" + job + "/confirm")
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            });
            gate.countDown();
            assertThat(List.of(
                            archive.get(10, java.util.concurrent.TimeUnit.SECONDS),
                            confirm.get(10, java.util.concurrent.TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        var after = fileLifecycleForTest(owner, root, file);
        if (after.path("lifecycleStatus").asText().equals("ARCHIVED")) {
            mockMvc.perform(post(root + "/files/" + file + "/restore")
                            .header("satoken", owner)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "lockVersion", after.path("lockVersion").asLong(), "reason", "验证版本保护"))))
                    .andExpect(status().isOk());
            mockMvc.perform(post(root + "/upload-jobs/" + job + "/confirm")
                            .header("satoken", owner)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk());
        }
        var frozen = fileLifecycleForTest(owner, root, file);
        assertThat(frozen.path("archiveBlockers").toString()).contains("ASSET_VERSION");
        mockMvc.perform(post(root + "/files/" + file + "/archive")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("lockVersion", frozen.path("lockVersion").asLong(), "reason", "不可破坏快照"))))
                .andExpect(status().isConflict());
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM asset_version_file vf JOIN file_object fo ON fo.workspace_id=vf.workspace_id AND fo.id=vf.file_id WHERE vf.workspace_id=? AND fo.lifecycle_status!='ACTIVE'",
                        Long.class,
                        UUID.fromString(ws)))
                .isZero();
    }

    /** 管理身份只配置保留策略，不隐式获得文件正文或清理权限。 */
    @Test
    void fileRetentionPolicyEnforcesAdminVersionAndContentPermission() throws Exception {
        String admin = registerAndLogin("life-policy-admin");
        String ws = createAdministrativeWorkspace(admin, "保留配置");
        String root = "/api/v1/workspaces/" + ws;
        mockMvc.perform(get(root + "/file-retention-policy").header("satoken", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.minimumRetentionDays").value(30))
                .andExpect(jsonPath("$.data.physicalDeletionEnabled").value(false));
        mockMvc.perform(get(root + "/files").header("satoken", admin)).andExpect(status().isForbidden());
        mockMvc.perform(put(root + "/file-retention-policy")
                        .header("satoken", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minimumRetentionDays\":0,\"physicalDeletionEnabled\":true,\"lockVersion\":0}"))
                .andExpect(status().isBadRequest());
        setRetentionForTest(admin, root, 1, true, 0);
        mockMvc.perform(put(root + "/file-retention-policy")
                        .header("satoken", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minimumRetentionDays\":7,\"physicalDeletionEnabled\":false,\"lockVersion\":0}"))
                .andExpect(status().isConflict());
        var orphan = createLifecycleOrphan(
                ws, "admin-orphan", OffsetDateTime.now(clock).minusDays(40));
        mockMvc.perform(post(root + "/files/" + orphan.id() + "/purge")
                        .header("satoken", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion",
                                0,
                                "sha256",
                                orphan.sha256(),
                                "confirmation",
                                "DELETE " + orphan.id(),
                                "reason",
                                "管理员无正文权"))))
                .andExpect(status().isForbidden());
        assertThat(lifecycleStorage.exists(orphan.objectKey())).isTrue();
    }

    /** 物理清理保护审计与保留期，普通业务文件不会因任务取消而变成可删对象。 */
    @Test
    void physicalPurgeRejectsRetentionAndAuditReferences() throws Exception {
        String owner = registerAndLogin("life-purge-protected");
        String ws = createWorkspace(owner, "清理保护");
        String root = "/api/v1/workspaces/" + ws;
        var orphan = createLifecycleOrphan(ws, "young orphan", OffsetDateTime.now(clock));
        setRetentionForTest(owner, root, 1, true, 0);
        var young = fileLifecycleForTest(owner, root, orphan.id().toString());
        assertThat(young.path("deletionBlockers").toString()).contains("RETENTION_PERIOD");
        mockMvc.perform(post(root + "/files/" + orphan.id() + "/purge")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion",
                                0,
                                "sha256",
                                orphan.sha256(),
                                "confirmation",
                                "DELETE " + orphan.id(),
                                "reason",
                                "仍在保留期"))))
                .andExpect(status().isConflict());
        jdbcTemplate.update(
                "UPDATE file_object SET created_at=created_at-interval '40 days' WHERE workspace_id=? AND id=?",
                UUID.fromString(ws),
                orphan.id());
        var audited = fileLifecycleForTest(owner, root, orphan.id().toString());
        assertThat(audited.path("deletionBlockers").toString()).contains("AUDIT");
        assertThat(audited.path("canPurge").asBoolean()).isFalse();
        mockMvc.perform(post(root + "/files/" + orphan.id() + "/purge")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion",
                                0,
                                "sha256",
                                orphan.sha256(),
                                "confirmation",
                                "DELETE " + orphan.id(),
                                "reason",
                                "到期仍须保护审计"))))
                .andExpect(status().isConflict());
        assertThat(lifecycleStorage.exists(orphan.objectKey())).isTrue();
        assertThat(lifecycleFiles
                        .findById(UUID.fromString(ws), orphan.id())
                        .orElseThrow()
                        .lifecycleStatus()
                        .name())
                .isEqualTo("ACTIVE");
    }

    /** 无引用遗留文件须二次确认，回滚恢复字节，成功后保留墓碑且再次上传另建修订。 */
    @Test
    void unreferencedPurgeRollsBackBytesAndAllowsANewStorageRevision() throws Exception {
        String owner = registerAndLogin("life-purge-orphan");
        String ws = createWorkspace(owner, "孤立文件清理");
        String root = "/api/v1/workspaces/" + ws;
        var orphan = createLifecycleOrphan(
                ws, "old orphan source", OffsetDateTime.now(clock).minusDays(40));
        setRetentionForTest(owner, root, 1, true, 0);
        var snapshot = fileLifecycleForTest(owner, root, orphan.id().toString());
        assertThat(snapshot.path("canPurge").asBoolean()).isTrue();
        String actor = currentMembership(owner, ws).path("userId").asText();
        var tx = new org.springframework.transaction.support.TransactionTemplate(lifecycleTransactions);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    fileLifecycle.purge(
                            UUID.fromString(ws),
                            orphan.id(),
                            0,
                            "DELETE " + orphan.id(),
                            orphan.sha256(),
                            "回滚演练",
                            UUID.fromString(actor),
                            new com.contentaiops.platform.application.context.RequestMetadata(
                                    "purge-rollback", "purge-rollback"));
                    throw new IllegalStateException("回滚清理事务");
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("回滚清理事务");
        assertThat(lifecycleStorage.exists(orphan.objectKey())).isTrue();
        try (var restored = lifecycleStorage.open(orphan.objectKey())) {
            assertThat(restored.readAllBytes()).isEqualTo("old orphan source".getBytes(StandardCharsets.UTF_8));
        }

        assertThat(lifecycleFiles
                        .findById(UUID.fromString(ws), orphan.id())
                        .orElseThrow()
                        .lifecycleStatus()
                        .name())
                .isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE workspace_id=? AND object_id=? AND action='FILE_PURGE'",
                        Long.class,
                        UUID.fromString(ws),
                        orphan.id()))
                .isZero();
        mockMvc.perform(post(root + "/files/" + orphan.id() + "/purge")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion",
                                0,
                                "sha256",
                                orphan.sha256(),
                                "confirmation",
                                "DELETE wrong",
                                "reason",
                                "错误确认"))))
                .andExpect(status().isBadRequest());
        // 模拟提交后未执行清理回调的副本。
        Path interrupted = purgeJournal.stage(orphan, lifecycleStorage);
        mockMvc.perform(post(root + "/files/" + orphan.id() + "/purge")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion",
                                0,
                                "sha256",
                                orphan.sha256(),
                                "confirmation",
                                "DELETE " + orphan.id(),
                                "reason",
                                "核对后清理"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lifecycleStatus").value("DELETED"));
        assertThat(interrupted).exists();
        purgeJournal.recover(lifecycleStorage, lifecycleFiles, tx);
        purgeJournal.recover(lifecycleStorage, lifecycleFiles, tx);
        assertThat(interrupted).doesNotExist();
        assertThat(lifecycleStorage.exists(orphan.objectKey())).isFalse();
        assertThat(lifecycleFiles.sumStoredBytes(UUID.fromString(ws))).isZero();
        var tombstone = fileLifecycleForTest(owner, root, orphan.id().toString());
        mockMvc.perform(post(root + "/files/" + orphan.id() + "/restore")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion", tombstone.path("lockVersion").asLong(), "reason", "不可恢复"))))
                .andExpect(status().isConflict());
        String asset = createAsset(owner, ws, "新修订目标");
        var uploaded = dataNode(uploadFile(
                        owner,
                        ws,
                        asset,
                        "again.txt",
                        "text/plain",
                        "old orphan source".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isCreated())
                .andReturn());
        assertThat(uploaded.path("fileId").asText()).isNotEqualTo(orphan.id().toString());
        assertThat(uploaded.path("storageRevision").asInt()).isEqualTo(2);
        assertThat(lifecycleFiles
                        .findById(UUID.fromString(ws), orphan.id())
                        .orElseThrow()
                        .lifecycleStatus()
                        .name())
                .isEqualTo("DELETED");
    }

    /** 历史上传人降级为制作人后，不能更改归属他人的资产附件。 */
    @Test
    void lifecycleWritesFollowCurrentAssetOwnershipAfterRoleDowngrade() throws Exception {
        String owner = registerAndLogin("life-review-former-operator");
        String producer = registerAndLogin("life-review-asset-owner");
        String ws = createWorkspace(owner, "生命周期当前归属");
        addMember(owner, ws, producer, List.of("PRODUCER"));
        String root = "/api/v1/workspaces/" + ws;
        String otherAsset = createAsset(producer, ws, "他人的草稿");
        String ownAsset = createAsset(owner, ws, "运营本人的草稿");
        String active = dataValue(
                uploadFile(
                                owner,
                                ws,
                                otherAsset,
                                "active.txt",
                                "text/plain",
                                "other active source".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        String archived = dataValue(
                uploadFile(
                                owner,
                                ws,
                                otherAsset,
                                "archived.txt",
                                "text/plain",
                                "other archived source".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        var before = fileLifecycleForTest(owner, root, archived);
        mockMvc.perform(post(root + "/files/" + archived + "/archive")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("lockVersion", before.path("lockVersion").asLong(), "reason", "运营阶段归档"))))
                .andExpect(status().isOk());
        String own = dataValue(
                uploadFile(owner, ws, ownAsset, "mine.txt", "text/plain", "own source".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        var member = currentMembership(owner, ws);
        updateMember(
                        owner,
                        ws,
                        member.path("userId").asText(),
                        List.of("OWNER", "PRODUCER", "VIEWER"),
                        "ACTIVE",
                        member.path("lockVersion").asLong())
                .andExpect(status().isOk());
        for (String id : List.of(active, archived)) {
            var current = fileLifecycleForTest(owner, root, id);
            assertThat(current.path("canManage").asBoolean()).isFalse();
            String action = id.equals(active) ? "archive" : "restore";
            mockMvc.perform(post(root + "/files/" + id + "/" + action)
                            .header("satoken", owner)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "lockVersion", current.path("lockVersion").asLong(), "reason", "旧上传身份不能替代当前归属"))))
                    .andExpect(status().isNotFound());
        }
        assertThat(fileLifecycleForTest(owner, root, own).path("canManage").asBoolean())
                .isTrue();
        assertThat(fileLifecycleForTest(owner, root, active)
                        .path("lifecycleStatus")
                        .asText())
                .isEqualTo("ACTIVE");
        assertThat(fileLifecycleForTest(owner, root, archived)
                        .path("lifecycleStatus")
                        .asText())
                .isEqualTo("ARCHIVED");
    }

    /** 元数据分页与单项检查同样保护暂存文件，转派后旧制作人失去入口，独立合法复用仍可读。 */
    @Test
    void lifecycleMetadataPreservesStagingIsolationAndReassignment() throws Exception {
        String owner = registerAndLogin("life-review-stage-owner");
        String old = registerAndLogin("life-review-stage-old");
        String next = registerAndLogin("life-review-stage-next");
        String reader = registerAndLogin("life-review-stage-reader");
        String ws = createWorkspace(owner, "暂存元数据范围");
        String root = "/api/v1/workspaces/" + ws;
        String oldId = addMember(owner, ws, old, List.of("VIEWER", "PRODUCER"))
                .path("userId")
                .asText();
        String nextId =
                addMember(owner, ws, next, List.of("PRODUCER")).path("userId").asText();
        String readerId = addMember(owner, ws, reader, List.of("VIEWER", "REVIEWER", "PUBLISHER"))
                .path("userId")
                .asText();
        var order = createLifecycleOrderForTest(owner, root, oldId, readerId);
        String staging = order.path("stagingAssetId").asText();
        String privateFile = dataValue(
                uploadFile(
                                old,
                                ws,
                                staging,
                                "private.txt",
                                "text/plain",
                                "private draft bytes".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        byte[] sharedBytes = "independent shared bytes".getBytes(StandardCharsets.UTF_8);
        String shared = dataValue(
                uploadFile(old, ws, staging, "shared.txt", "text/plain", sharedBytes)
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        assertThat(fileLifecycleForTest(old, root, privateFile)
                        .path("canManage")
                        .asBoolean())
                .isTrue();
        mockMvc.perform(get(root + "/files").header("satoken", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        mockMvc.perform(get(root + "/files/" + privateFile + "/lifecycle").header("satoken", reader))
                .andExpect(status().isNotFound());
        assertThat(fileLifecycleForTest(owner, root, privateFile).path("fileId").asText())
                .isEqualTo(privateFile);
        String regular = createAsset(owner, ws, "独立合法复用");
        uploadFile(owner, ws, regular, "regular.txt", "text/plain", sharedBytes)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.fileId").value(shared));
        mockMvc.perform(get(root + "/files").header("satoken", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].fileId").value(shared));
        assertThat(fileLifecycleForTest(reader, root, shared).path("fileId").asText())
                .isEqualTo(shared);
        long oldVersion =
                fileLifecycleForTest(old, root, privateFile).path("lockVersion").asLong();
        mockMvc.perform(post(root + "/work-orders/" + order.path("id").asText() + "/assign")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion",
                                order.path("lockVersion").asLong(),
                                "assigneeId",
                                nextId,
                                "reviewerId",
                                readerId,
                                "dueAt",
                                OffsetDateTime.now(clock).plusDays(2)))))
                .andExpect(status().isOk());
        mockMvc.perform(get(root + "/files/" + privateFile + "/lifecycle").header("satoken", old))
                .andExpect(status().isNotFound());
        var oldList = dataNode(mockMvc.perform(get(root + "/files").header("satoken", old))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(oldList.path("items").findValuesAsText("fileId")).doesNotContain(privateFile);
        mockMvc.perform(post(root + "/files/" + privateFile + "/archive")
                        .header("satoken", old)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("lockVersion", oldVersion, "reason", "转派后不能再归档"))))
                .andExpect(status().isNotFound());
        assertThat(fileLifecycleForTest(owner, root, privateFile)
                        .path("lifecycleStatus")
                        .asText())
                .isEqualTo("ACTIVE");
    }

    /** 未勾选明细仍保存制作范围，排队期间转派即拒绝交付，恢复资格后原版可重试。 */
    @Test
    void reportRechecksAssignmentsAndRecoversExpiredLeases(
            @Autowired com.contentaiops.platform.application.report.ReportWorker worker,
            @Autowired com.contentaiops.platform.application.port.out.report.ReportRepository jobs)
            throws Exception {
        String owner = registerAndLogin("report-owner");
        String producer = registerAndLogin("report-worker");
        String next = registerAndLogin("report-next");
        String reviewer = registerAndLogin("report-review");
        String ws = createWorkspace(owner, "报告隔离");
        String root = "/api/v1/workspaces/" + ws;
        String first = addMember(owner, ws, producer, List.of("PRODUCER"))
                .path("userId")
                .asText();
        String second =
                addMember(owner, ws, next, List.of("PRODUCER")).path("userId").asText();
        String audit = addMember(owner, ws, reviewer, List.of("REVIEWER"))
                .path("userId")
                .asText();
        var order = createLifecycleOrderForTest(owner, root, first, audit);
        createLifecycleOrderForTest(owner, root, second, audit);
        var unit = createUnit(root + "/units", owner, "制作一组");
        changeUnit(root + "/units", unit, owner, 0, true, List.of(Map.of("userId", first, "lockVersion", 0)))
                .andExpect(status().isOk());
        String params =
                """
            {"parameters":{"template":"core.production","period":"ALL","details":false,"feedback":false}}
            """;
        String limited = params.replace("false,", "false,\"unitId\":\"" + unit + "\",");
        mockMvc.perform(post(root + "/reports/preview")
                        .header("satoken", producer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(limited))
                .andExpect(status().isForbidden());
        var expired = dataValue(
                mockMvc.perform(post(root + "/reports/preview")
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(limited))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.document.metrics[0].metric.denominator")
                                .value(1))
                        .andReturn(),
                "versionId");
        jdbcTemplate.update(
                "UPDATE report_snapshot SET expires_at=now()-interval '1 minute' WHERE workspace_id=? AND id=?",
                UUID.fromString(ws),
                UUID.fromString(expired));
        mockMvc.perform(post(root + "/reports")
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of("token", expired))))
                .andExpect(status().isConflict());
        worker.clean();
        assertThat(jobs.snapshot(UUID.fromString(ws), UUID.fromString(expired))).isEmpty();
        var preview = dataNode(mockMvc.perform(post(root + "/reports/preview")
                        .header("satoken", producer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(params))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.document.rows").isEmpty())
                .andExpect(jsonPath("$.data.document.metrics[0].metric.denominator")
                        .value(1))
                .andReturn());
        String token = preview.path("versionId").asText();
        String job = dataValue(
                mockMvc.perform(post(root + "/reports")
                                .header("satoken", producer)
                                .header("Idempotency-Key", UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsBytes(Map.of("token", token))))
                        .andExpect(status().isOk())
                        .andReturn(),
                "id");
        var path = root + "/report-versions/" + token;
        mockMvc.perform(get(path).header("satoken", producer)).andExpect(status().isConflict());
        // 排队后转派，只保留制作权限但不再可看原单。
        var assign = root + "/work-orders/" + order.path("id").asText() + "/assign";
        var changed = dataNode(mockMvc.perform(post(assign)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(
                                "lockVersion",
                                order.path("lockVersion").asLong(),
                                "assigneeId",
                                second,
                                "reviewerId",
                                audit,
                                "dueAt",
                                OffsetDateTime.now(clock).plusDays(2)))))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(worker.runOne()).isTrue();
        var state = root + "/jobs/" + job;
        mockMvc.perform(get(state).header("satoken", producer))
                .andExpect(jsonPath("$.data.status").value("FAILED"));
        mockMvc.perform(post(state + "/retry").header("satoken", producer)).andExpect(status().isForbidden());
        mockMvc.perform(post(assign)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(
                                "lockVersion",
                                changed.path("lockVersion").asLong(),
                                "assigneeId",
                                first,
                                "reviewerId",
                                audit,
                                "dueAt",
                                OffsetDateTime.now(clock).plusDays(2)))))
                .andExpect(status().isOk());
        mockMvc.perform(post(state + "/retry").header("satoken", producer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("QUEUED"));
        var now = OffsetDateTime.now(clock);
        var abandoned = jobs.take(now.minusMinutes(2), now.minusMinutes(1)).orElseThrow();
        assertThat(abandoned.id().toString()).isEqualTo(job);
        assertThat(worker.runOne()).isTrue();
        assertThat(jobs.finish(
                        abandoned.workspaceId(),
                        abandoned.id(),
                        abandoned.attempt(),
                        com.contentaiops.platform.domain.insights.ReportJob.Status.FAILED,
                        now,
                        null))
                .isZero();
        mockMvc.perform(get(state).header("satoken", producer))
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.attempt").value(3));
        var replay = dataNode(mockMvc.perform(get(path).header("satoken", producer))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(replay.path("document")).isEqualTo(preview.path("document"));
    }

    /** 看板列表真实执行分页 SQL，并保持状态、角色对象范围和空间隔离。 */
    @Test
    void workOrderBoardPaginationPreservesRoleScopeAndWorkspaceBoundary() throws Exception {
        String owner = registerAndLogin("board-list-owner");
        String producer = registerAndLogin("board-list-producer");
        String otherProducer = registerAndLogin("board-list-other-producer");
        String reviewer = registerAndLogin("board-list-reviewer");
        String publisher = registerAndLogin("board-list-publisher");
        String workspace = createWorkspace(owner, "看板列表范围");
        String root = "/api/v1/workspaces/" + workspace;
        String producerId = addMember(owner, workspace, producer, List.of("PRODUCER"))
                .path("userId")
                .asText();
        String otherProducerId = addMember(owner, workspace, otherProducer, List.of("PRODUCER"))
                .path("userId")
                .asText();
        String reviewerId = addMember(owner, workspace, reviewer, List.of("REVIEWER"))
                .path("userId")
                .asText();
        addMember(owner, workspace, publisher, List.of("PUBLISHER"));
        String first = createLifecycleOrderForTest(owner, root, producerId, reviewerId)
                .path("id")
                .asText();
        String second = createLifecycleOrderForTest(owner, root, otherProducerId, reviewerId)
                .path("id")
                .asText();
        mockMvc.perform(get(root + "/work-orders").header("satoken", owner).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(second))
                .andExpect(jsonPath("$.data.hasMore").value(true));
        mockMvc.perform(get(root + "/work-orders")
                        .header("satoken", owner)
                        .param("size", "1")
                        .param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(first))
                .andExpect(jsonPath("$.data.hasMore").value(false));
        mockMvc.perform(get(root + "/work-orders").header("satoken", producer).param("status", "ASSIGNED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(first));
        mockMvc.perform(get(root + "/work-orders").header("satoken", reviewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2));
        mockMvc.perform(get(root + "/work-orders").header("satoken", publisher))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        mockMvc.perform(get(root + "/work-orders").header("satoken", owner).param("status", "IN_PROGRESS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        String report = root + "/work-orders/report";
        jdbcTemplate.update(
                "UPDATE work_order SET due_at=now()-interval '1 hour' WHERE workspace_id=? AND id=?",
                UUID.fromString(workspace),
                UUID.fromString(first));
        mockMvc.perform(get(report + "?period=ALL&focus=OVERDUE&size=1").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.delivery.denominator").value(2))
                .andExpect(jsonPath("$.data.upcoming").value(1))
                .andExpect(jsonPath("$.data.overdue").value(1))
                .andExpect(jsonPath("$.data.evidence.items[0].id").value(first))
                .andExpect(jsonPath("$.data.firstPass.reason").value("NO_SAMPLE"))
                .andExpect(jsonPath("$.data.firstPass.value").doesNotExist());
        mockMvc.perform(get(report + "?period=ALL&size=1&page=1").header("satoken", reviewer))
                .andExpect(jsonPath("$.data.delivery.denominator").value(2))
                .andExpect(jsonPath("$.data.evidence.items[0].id").value(second));
        mockMvc.perform(get(report + "?period=ALL").header("satoken", producer))
                .andExpect(jsonPath("$.data.restricted").value(true))
                .andExpect(jsonPath("$.data.delivery.denominator").value(1))
                .andExpect(jsonPath("$.data.evidence.items[0].id").value(first))
                .andExpect(
                        jsonPath("$.data.assignees['" + otherProducerId + "']").doesNotExist());
        mockMvc.perform(get(report + "?period=ALL").header("satoken", publisher))
                .andExpect(jsonPath("$.data.delivery.reason").value("NO_SAMPLE"));
        mockMvc.perform(get(report + "?period=ALL&typeCode=unknown").header("satoken", owner))
                .andExpect(jsonPath("$.data.byType").isEmpty());
        mockMvc.perform(get(report + "?typeCode=bad%25").header("satoken", owner))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(report + "?period=tomorrow").header("satoken", owner))
                .andExpect(status().isBadRequest());
        jdbcTemplate.update(
                "UPDATE work_order SET status='CANCELLED' WHERE workspace_id=? AND id=?",
                UUID.fromString(workspace),
                UUID.fromString(first));
        mockMvc.perform(get(report + "?period=ALL").header("satoken", owner))
                .andExpect(jsonPath("$.data.delivery.denominator").value(1))
                .andExpect(jsonPath("$.data.overdue").value(0));
        String otherWorkspace = createWorkspace(owner, "空看板空间");
        mockMvc.perform(get("/api/v1/workspaces/" + otherWorkspace + "/work-orders/report")
                        .header("satoken", producer))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/workspaces/" + otherWorkspace + "/work-orders")
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    /** 用真实制作单作为模板扩充历史，校验授权范围、末页待办、终态过滤及同截止时间的稳定回退。 */
    @Test
    void overviewPrioritizesOneActionableOrderAcrossTenThousandRows() throws Exception {
        String owner = registerAndLogin("overview-owner");
        String producer = registerAndLogin("overview-producer");
        String other = registerAndLogin("overview-other");
        String reviewer = registerAndLogin("overview-reviewer");
        String workspace = createWorkspace(owner, "首页排序");
        String root = "/api/v1/workspaces/" + workspace;
        String me = addMember(owner, workspace, producer, List.of("PRODUCER", "VIEWER"))
                .path("userId")
                .asText();
        String colleague = addMember(owner, workspace, other, List.of("PRODUCER"))
                .path("userId")
                .asText();
        String audit = addMember(owner, workspace, reviewer, List.of("REVIEWER"))
                .path("userId")
                .asText();
        String mine =
                createLifecycleOrderForTest(owner, root, me, audit).path("id").asText();
        // 仅在隔离集成库造量，同事的任务创建更晚且截止更早。
        jdbcTemplate.update(
                """
            INSERT INTO work_order
            SELECT (jsonb_populate_record(NULL::work_order,to_jsonb(w) || jsonb_build_object(
                'id',gen_random_uuid(),'request_key',gen_random_uuid(),'assignee_id',CAST(? AS uuid),
                'created_at',w.created_at+interval '1 second','due_at',w.due_at-interval '1 hour',
                'status',CASE WHEN n=1 THEN 'CANCELLED' WHEN n=2 THEN 'PUBLISHED' ELSE 'ASSIGNED' END
            ))).* FROM work_order w CROSS JOIN generate_series(1,10000) n WHERE w.id=?
        """,
                UUID.fromString(colleague),
                UUID.fromString(mine));
        mockMvc.perform(get(root + "/work-orders")
                        .header("satoken", producer)
                        .param("page", "100")
                        .param("size", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(mine));
        mockMvc.perform(get(root + "/work-orders")
                        .header("satoken", producer)
                        .param("overview", "true")
                        .param("size", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(4))
                .andExpect(jsonPath("$.data.hasMore").value(true))
                .andExpect(jsonPath("$.data.items[0].id").value(mine));
        var first = jdbcTemplate.queryForObject(
                "SELECT id::text FROM work_order WHERE workspace_id=? AND status='ASSIGNED' ORDER BY due_at, created_at DESC, id DESC LIMIT 1",
                String.class,
                UUID.fromString(workspace));
        mockMvc.perform(get(root + "/work-orders")
                        .header("satoken", owner)
                        .param("overview", "true")
                        .param("size", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(first));
        mockMvc.perform(get(root + "/work-orders")
                        .header("satoken", other)
                        .param("overview", "true")
                        .param("size", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].assigneeId").value(colleague));
        for (String terminal : List.of("CANCELLED", "PUBLISHED")) {
            mockMvc.perform(get(root + "/work-orders")
                            .header("satoken", producer)
                            .param("overview", "true")
                            .param("status", terminal))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items").isEmpty());
        }
    }

    /** 通过计划、缺口和制作单真实用例建立暂存归属，避免直接修改安全范围表。 */
    private JsonNode createLifecycleOrderForTest(String owner, String root, String assignee, String reviewer)
            throws Exception {
        var now = OffsetDateTime.now(clock);
        String plan = dataNode(mockMvc.perform(post(root + "/plans")
                                .header("satoken", owner)
                                .header("Idempotency-Key", UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "title",
                                        "暂存隔离计划",
                                        "purpose",
                                        "EXTERNAL",
                                        "audience",
                                        "group",
                                        "channel",
                                        "LOCAL",
                                        "region",
                                        "CN",
                                        "timezone",
                                        "UTC",
                                        "useFrom",
                                        now.plusDays(5),
                                        "useUntil",
                                        now.plusDays(10),
                                        "preparationDeadline",
                                        now.plusDays(1)))))
                        .andExpect(status().isCreated())
                        .andReturn())
                .path("id")
                .asText();
        String planRoot = root + "/plans/" + plan;
        mockMvc.perform(post(planRoot + "/requirements")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "stableKey",
                                "draft",
                                "title",
                                "草稿需求",
                                "typeCode",
                                "guide",
                                "quantity",
                                1,
                                "required",
                                true,
                                "deadlineAt",
                                now.plusDays(3),
                                "acceptanceItems",
                                List.of("CONTENT_CORRECT"),
                                "changeReason",
                                "隔离回归"))))
                .andExpect(status().isCreated());
        long version = dataNode(mockMvc.perform(get(planRoot).header("satoken", owner))
                        .andExpect(status().isOk())
                        .andReturn())
                .path("lockVersion")
                .asLong();
        mockMvc.perform(post(planRoot + "/activate")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("lockVersion", version))))
                .andExpect(status().isOk());
        var coverage = dataNode(mockMvc.perform(post(planRoot + "/coverage/recalculate")
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID()))
                .andExpect(status().isOk())
                .andReturn());
        var gap = coverage.path("gaps").get(0);
        return dataNode(mockMvc.perform(post(root + "/work-orders")
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "gapId",
                                gap.path("id").asText(),
                                "requirementRevisionId",
                                gap.path("requirementRevisionId").asText(),
                                "path",
                                "CREATE",
                                "title",
                                "隔离稿件",
                                "formatSpec",
                                "文本",
                                "quantity",
                                1,
                                "assigneeId",
                                assignee,
                                "reviewerId",
                                reviewer,
                                "dueAt",
                                now.plusDays(2)))))
                .andExpect(status().isCreated())
                .andReturn());
    }

    /** 真实 API 读取当前生命周期与版本，避免测试依赖私有状态。 */
    private JsonNode fileLifecycleForTest(String token, String root, String file) throws Exception {
        return dataNode(
                mockMvc.perform(get(root + "/files/" + file + "/lifecycle").header("satoken", token))
                        .andExpect(status().isOk())
                        .andReturn());
    }
    /** 测试通过管理员接口配置策略，不修改业务部署默认值。 */
    private void setRetentionForTest(String token, String root, int days, boolean enabled, long version)
            throws Exception {
        mockMvc.perform(put(root + "/file-retention-policy")
                        .header("satoken", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "minimumRetentionDays",
                                days,
                                "physicalDeletionEnabled",
                                enabled,
                                "lockVersion",
                                version))))
                .andExpect(status().isOk());
    }
    /** 合成无业务引用的遗留对象，专门验证受保护清理；正常上传对象均有历史引用。 */
    private com.contentaiops.platform.domain.file.ContentFile createLifecycleOrphan(
            String ws, String text, OffsetDateTime createdAt) throws Exception {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        String sha = java.util.HexFormat.of()
                .formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        UUID id = UUID.randomUUID();
        String key = "workspaces/" + ws + "/objects/" + id + ".bin";
        Path staged = Files.createTempFile("lifecycle-orphan-", ".tmp");
        try {
            Files.write(staged, bytes);
            lifecycleStorage.put(key, staged);
        } finally {
            Files.deleteIfExists(staged);
        }
        return lifecycleFiles.createOrGet(com.contentaiops.platform.domain.file.ContentFile.create(
                id, UUID.fromString(ws), "orphan.txt", bytes.length, "text/plain", sha, key, createdAt));
    }

    /** 合成测试通过真实 HTTP 创建批次，避免复用业务空间。 */
    private String createUploadBatchForTest(String token, String root) throws Exception {
        return dataNode(mockMvc.perform(post(root + "/upload-batches").header("satoken", token))
                        .andExpect(status().isCreated())
                        .andReturn())
                .path("id")
                .asText();
    }

    /** 统一构造准备请求，保留幂等键及重试来源。 */
    private JsonNode prepareUploadForTest(
            String token, String root, String batch, String name, long size, String retryOf, UUID key)
            throws Exception {
        var body = new java.util.HashMap<String, Object>();
        body.put("batchId", batch);
        body.put("originalName", name);
        body.put("declaredMimeType", "text/plain");
        body.put("declaredSizeBytes", size);
        if (retryOf != null) body.put("retryOfJobId", retryOf);
        return dataNode(mockMvc.perform(post(root + "/upload-jobs/prepare")
                        .header("satoken", token)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn());
    }

    private JsonNode dataNode(MvcResult result) throws Exception {
        return objectMapper
                .readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
    }

    /** 创建回执按空间、主体和操作隔离，当前权限收回后原键也不能继续读取结果。 */
    @Test
    void commandReceiptsBindParametersAndCurrentAuthorization() throws Exception {
        String owner = registerAndLogin("command-owner");
        String producer = registerAndLogin("command-producer");
        String ws = createWorkspace(owner, "命令回执");
        String root = "/api/v1/workspaces/" + ws;
        addMember(owner, ws, producer, List.of("PRODUCER"));
        UUID key = UUID.randomUUID();
        String id = commandAssetForTest(owner, root, key, "原草稿");
        assertThat(commandAssetForTest(owner, root, key, " 原草稿 ")).isEqualTo(id);
        mockMvc.perform(post(root + "/assets")
                        .header("satoken", owner)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"异参\"}"))
                .andExpect(status().isConflict());
        assertThat(commandAssetForTest(producer, root, key, "原草稿")).isNotEqualTo(id);
        String otherWs = createWorkspace(owner, "另一个命令空间");
        assertThat(commandAssetForTest(owner, "/api/v1/workspaces/" + otherWs, key, "原草稿"))
                .isNotEqualTo(id);
        String batch = dataNode(mockMvc.perform(post(root + "/upload-batches")
                                .header("satoken", owner)
                                .header("Idempotency-Key", key))
                        .andExpect(status().isCreated())
                        .andReturn())
                .path("id")
                .asText();
        assertThat(dataNode(mockMvc.perform(post(root + "/upload-batches")
                                        .header("satoken", owner)
                                        .header("Idempotency-Key", key))
                                .andExpect(status().isCreated())
                                .andReturn())
                        .path("id")
                        .asText())
                .isEqualTo(batch);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE workspace_id=? AND action='ASSET_CREATE' AND object_id=?",
                        Integer.class,
                        UUID.fromString(ws),
                        UUID.fromString(id)))
                .isEqualTo(1);
        var member = currentMembership(owner, ws);
        updateMember(
                        owner,
                        ws,
                        member.path("userId").asText(),
                        List.of("OWNER"),
                        "ACTIVE",
                        member.path("lockVersion").asLong())
                .andExpect(status().isOk());
        mockMvc.perform(post(root + "/assets")
                        .header("satoken", owner)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"原草稿\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(root + "/upload-batches").header("satoken", owner).header("Idempotency-Key", key))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(root + "/upload-batches").header("satoken", owner).header("Idempotency-Key", "invalid"))
                .andExpect(status().isBadRequest());
    }

    /** 成员停用尚未提交时，普通和幂等创建都须等待本空间变更，并在获得锁后重新读取权限。 */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void assetCreationObservesRevocationAfterWaiting(boolean withKey) throws Exception {
        String owner = registerAndLogin("lock-owner");
        String writer = registerAndLogin("lock-writer");
        String ws = createWorkspace(owner, "等待撤权");
        var roles = List.of("OPERATOR");
        var member = addMember(owner, ws, writer, roles);
        var request = post("/api/v1/workspaces/{workspaceId}/assets", ws)
                .header("satoken", writer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"等待中草稿\"}");
        if (withKey) request.header("Idempotency-Key", UUID.randomUUID());
        assertRevokedWhileWaiting(
                owner, ws, member.path("userId").asText(), roles, "DISABLED", () -> mockMvc.perform(request)
                        .andReturn());
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM asset WHERE workspace_id=?", Integer.class, UUID.fromString(ws)))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM command_receipt WHERE workspace_id=?",
                        Integer.class,
                        UUID.fromString(ws)))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE workspace_id=? AND action='ASSET_CREATE' AND outcome='SUCCESS'",
                        Integer.class,
                        UUID.fromString(ws)))
                .isZero();
    }

    /** 管理员降为查看者后，等待成员锁的停用操作必须按新角色拒绝。 */
    @Test
    void memberChangeObservesRoleDowngradeAfterWaiting() throws Exception {
        String owner = registerAndLogin("role-owner");
        String admin = registerAndLogin("role-admin");
        String target = registerAndLogin("role-target");
        String ws = createWorkspace(owner, "管理权限变更");
        String adminId =
                addMember(owner, ws, admin, List.of("ADMIN")).path("userId").asText();
        String targetId =
                addMember(owner, ws, target, List.of("VIEWER")).path("userId").asText();
        assertRevokedWhileWaiting(owner, ws, adminId, List.of("VIEWER"), "ACTIVE", () -> updateMember(
                        admin, ws, targetId, List.of("VIEWER"), "DISABLED", 0)
                .andReturn());
        var unchanged = currentMembership(target, ws);
        assertThat(unchanged.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(unchanged.path("lockVersion").asLong(-1)).isZero();
    }

    /** 通过独立连接检查跨空间写入可完成，再提交本空间的权限变更并验证等待请求返回拒绝。 */
    private void assertRevokedWhileWaiting(
            String owner,
            String ws,
            String memberId,
            List<String> roles,
            String status,
            java.util.concurrent.Callable<MvcResult> pendingRequest)
            throws Exception {
        String other = createWorkspace(owner, "独立空间");
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var transaction = lifecycleTransactions.getTransaction(null);
            java.util.concurrent.Future<MvcResult> pending;
            try {
                updateMember(owner, ws, memberId, roles, status, 0).andExpect(status().isOk());
                pending = pool.submit(pendingRequest);
                // 在持锁连接上观察真实等待关系，避免按线程启动时间猜测竞争顺序。
                org.awaitility.Awaitility.await()
                        .pollInSameThread()
                        .atMost(java.time.Duration.ofSeconds(10))
                        .until(() -> pending.isDone()
                                || Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                                        """
                                SELECT EXISTS (SELECT 1 FROM pg_locks
                                  WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))
                                """,
                                        Boolean.class)));
                assertThat(pending.isDone()).as("撤权提交前不得完成本空间写入").isFalse();
                var independent = pool.submit(() -> createAsset(owner, other, "其他空间草稿"));
                assertThat(independent.get(10, java.util.concurrent.TimeUnit.SECONDS))
                        .isNotBlank();
                lifecycleTransactions.commit(transaction);
            } finally {
                if (!transaction.isCompleted()) lifecycleTransactions.rollback(transaction);
            }
            assertThat(pending.get(10, java.util.concurrent.TimeUnit.SECONDS)
                            .getResponse()
                            .getStatus())
                    .isEqualTo(403);
        }
    }

    /** 同键并发只产生一个资产和一次成功审计，不能靠应用层先查后写碰运气。 */
    @Test
    void concurrentCommandsCreateOneBusinessResult() throws Exception {
        String token = registerAndLogin("command-concurrent");
        String ws = createWorkspace(token, "并发命令");
        String root = "/api/v1/workspaces/" + ws;
        UUID key = UUID.randomUUID();
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> {
                start.await();
                return commandAssetForTest(token, root, key, "并发草稿");
            });
            var second = pool.submit(() -> {
                start.await();
                return commandAssetForTest(token, root, key, "并发草稿");
            });
            start.countDown();
            assertThat(first.get(15, java.util.concurrent.TimeUnit.SECONDS))
                    .isEqualTo(second.get(15, java.util.concurrent.TimeUnit.SECONDS));
        }
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM asset WHERE workspace_id=?", Integer.class, UUID.fromString(ws)))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM command_receipt WHERE workspace_id=?",
                        Integer.class,
                        UUID.fromString(ws)))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE workspace_id=? AND action='ASSET_CREATE'",
                        Integer.class,
                        UUID.fromString(ws)))
                .isEqualTo(1);
    }

    /** 外层业务回滚同时撤销对象、审计和回执，原键下一次仍能真正执行。 */
    @Test
    void rolledBackCommandsDoNotConsumeKeys(
            @Autowired com.contentaiops.platform.application.asset.AssetApplicationService commands) throws Exception {
        String token = registerAndLogin("command-rollback");
        String ws = createWorkspace(token, "命令回滚");
        UUID actor = UUID.fromString(currentMembership(token, ws).path("userId").asText());
        UUID key = UUID.randomUUID();
        var tx = new org.springframework.transaction.support.TransactionTemplate(lifecycleTransactions);
        tx.executeWithoutResult(state -> {
            commands.create(
                    UUID.fromString(ws),
                    "回滚草稿",
                    key,
                    actor,
                    new com.contentaiops.platform.application.context.RequestMetadata(
                            "rollback-command", "rollback-trace"));
            state.setRollbackOnly();
        });
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM command_receipt WHERE workspace_id=?",
                        Integer.class,
                        UUID.fromString(ws)))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM asset WHERE workspace_id=?", Integer.class, UUID.fromString(ws)))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE workspace_id=? AND action='ASSET_CREATE'",
                        Integer.class,
                        UUID.fromString(ws)))
                .isZero();
        commandAssetForTest(token, "/api/v1/workspaces/" + ws, key, "回滚草稿");
    }

    /** CSV 的原字节、批次和规范化映射共同绑定命令，已确认重放不新增预览或重新确认。 */
    @Test
    void csvPreviewCommandsKeepOriginalIdentityAndWriteScope() throws Exception {
        String owner = registerAndLogin("command-csv-owner");
        String reader = registerAndLogin("command-csv-reader");
        String ws = createWorkspace(owner, "CSV 命令");
        String root = "/api/v1/workspaces/" + ws;
        addMember(owner, ws, reader, List.of("VIEWER", "PRODUCER"));
        String batch = createUploadBatchForTest(owner, root);
        UUID key = UUID.randomUUID();
        String csv = "title,type_code,file_key\n预览,guide,missing.txt\n";
        var first = dataNode(mockMvc.perform(multipart(root + "/import-jobs")
                        .file(new MockMultipartFile(
                                "file", "data.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                        .param("batchId", batch)
                        .param("mapping", "{\"title\":\"title\",\"type_code\":\"type_code\"}")
                        .header("satoken", owner)
                        .header("Idempotency-Key", key))
                .andExpect(status().isCreated())
                .andReturn());
        String id = first.path("id").asText();
        var replay = dataNode(mockMvc.perform(multipart(root + "/import-jobs")
                        .file(new MockMultipartFile(
                                "file", "data.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                        .param("batchId", batch)
                        .param("mapping", "{\"type_code\":\"type_code\",\"title\":\"title\"}")
                        .header("satoken", owner)
                        .header("Idempotency-Key", key))
                .andExpect(status().isCreated())
                .andReturn());
        assertThat(replay.path("id").asText()).isEqualTo(id);
        mockMvc.perform(multipart(root + "/import-jobs")
                        .file(new MockMultipartFile(
                                "file",
                                "data.csv",
                                "text/csv",
                                (csv + "另行,guide,other.txt\n").getBytes(StandardCharsets.UTF_8)))
                        .param("batchId", batch)
                        .header("satoken", owner)
                        .header("Idempotency-Key", key))
                .andExpect(status().isConflict());
        mockMvc.perform(post(root + "/import-jobs/" + id + "/confirm").header("satoken", reader))
                .andExpect(status().isNotFound());
        for (boolean keyed : List.of(false, true)) {
            var request = multipart(root + "/import-jobs")
                    .file(new MockMultipartFile("file", "data.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                    .param("batchId", batch)
                    .header("satoken", reader);
            if (keyed) request.header("Idempotency-Key", UUID.randomUUID());
            mockMvc.perform(request).andExpect(status().isNotFound());
        }
        mockMvc.perform(post(root + "/import-jobs/" + id + "/confirm").header("satoken", owner))
                .andExpect(status().isOk());
        var confirmed = dataNode(mockMvc.perform(multipart(root + "/import-jobs")
                        .file(new MockMultipartFile(
                                "file", "data.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                        .param("batchId", batch)
                        .param("mapping", "{\"title\":\"title\",\"type_code\":\"type_code\"}")
                        .header("satoken", owner)
                        .header("Idempotency-Key", key))
                .andExpect(status().isCreated())
                .andReturn());
        assertThat(confirmed.path("id").asText()).isEqualTo(id);
        assertThat(confirmed.path("status").asText()).isEqualTo("CONFIRMED");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM import_job WHERE workspace_id=?", Integer.class, UUID.fromString(ws)))
                .isEqualTo(1);
    }

    /** 当前审计权限与空间隔离优先于按标识筛选，统计只包含本空间并且不产生成功审计噪声。 */
    @Test
    void metricsRespectScopeAndExposeOnlyOperationalMetadata() throws Exception {
        var owner = registerAndLogin("metrics-owner");
        var viewer = registerAndLogin("metrics-viewer");
        var ws = createWorkspace(owner, "观测空间");
        var other = createWorkspace(viewer, "另一空间");
        addMember(owner, ws, viewer, List.of("VIEWER"));
        var url = "/api/v1/workspaces/" + ws + "/operations/metrics";
        mockMvc.perform(get(url)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(url).header("satoken", viewer)).andExpect(status().isForbidden());
        mockMvc.perform(get(url).header("satoken", owner).param("correlation", "%"))
                .andExpect(status().isBadRequest());
        var wsId = UUID.fromString(ws);
        jdbcTemplate.update(
                """
            INSERT INTO outbox_event(id,workspace_id,aggregate_type,aggregate_id,event_type,payload,status,attempts,
              available_at,created_at,request_id,trace_id,last_error)
            SELECT gen_random_uuid(),?, 'Unsupported',gen_random_uuid(),'UNKNOWN','{"private":"private-payload"}'::jsonb,
            'FAILED',3,now(),now(),'local-request','shared-trace','private-error' FROM generate_series(1,21)
            """,
                wsId);
        jdbcTemplate.update(
                """
            INSERT INTO outbox_event(id,workspace_id,aggregate_type,aggregate_id,event_type,payload,status,attempts,
              available_at,created_at,request_id,trace_id)
            VALUES (gen_random_uuid(),?,'Unsupported',gen_random_uuid(),'UNKNOWN','{}'::jsonb,
              'FAILED',1,now(),now(),'foreign-request','shared-trace')
            """,
                UUID.fromString(other));
        var response = mockMvc.perform(get(url).header("satoken", owner).param("correlation", "shared-trace"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.tasks.length()").value(20))
                .andExpect(jsonPath("$.data.truncated").value(true))
                .andExpect(jsonPath("$.data.queues[0].failed").value(21))
                .andExpect(jsonPath("$.data.queues[0].retries").value(42))
                .andExpect(jsonPath("$.data.queues[1].completed").value(0))
                .andExpect(jsonPath("$.data.activity.auditDenied").value(1))
                .andExpect(jsonPath("$.data.usedBytes").value(0))
                .andReturn();
        assertThat(response.getResponse().getContentAsString())
                .doesNotContain("private-error", "private-payload", "foreign-request", "lastError", "objectKey");
        mockMvc.perform(get(url).header("satoken", owner).param("correlation", "foreign-request"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tasks.length()").value(0))
                .andExpect(jsonPath("$.data.activity.auditSuccess")
                        .value(dataNode(response)
                                .path("activity")
                                .path("auditSuccess")
                                .asInt()));
    }

    /** 文件请求、Outbox、任务与系统审计跨线程保持同一显式追踪，不读取工作线程中的旧 HTTP 上下文。 */
    @Test
    void uploadTraceFlowsThroughOutboxTaskAndAudit() throws Exception {
        String owner = registerAndLogin("trace-owner");
        String ws = createWorkspace(owner, "上传链路");
        String asset = createAsset(owner, ws, "追踪资产");
        String root = "/api/v1/workspaces/" + ws;
        String id = dataValue(
                mockMvc.perform(multipart(root + "/assets/" + asset + "/files")
                                .file(new MockMultipartFile(
                                        "file",
                                        "trace.txt",
                                        "text/plain",
                                        "traceable original bytes".getBytes(StandardCharsets.UTF_8)))
                                .header("satoken", owner)
                                .header("X-Request-Id", "upload-origin")
                                .header("X-Trace-Id", "trace-origin"))
                        .andExpect(status().isCreated())
                        .andExpect(header().string("X-Trace-Id", "trace-origin"))
                        .andReturn(),
                "fileId");
        var event = jdbcTemplate.queryForMap(
                "SELECT request_id,trace_id FROM outbox_event WHERE workspace_id=? AND aggregate_id=?",
                UUID.fromString(ws),
                UUID.fromString(id));
        assertThat(event).containsEntry("request_id", "upload-origin").containsEntry("trace_id", "trace-origin");
        processing.runBatch(100);
        mockMvc.perform(get(root + "/operations/metrics")
                        .header("satoken", owner)
                        .param("correlation", "upload-origin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tasks.length()").value(2))
                .andExpect(jsonPath("$.data.tasks[0].traceId").value("trace-origin"))
                .andExpect(jsonPath("$.data.queues[0].completed").value(1))
                .andExpect(jsonPath("$.data.queues[1].completed").value(1))
                .andExpect(jsonPath("$.data.activity.lastScanAt").isNotEmpty())
                .andExpect(jsonPath("$.data.usedBytes").value("traceable original bytes".length()));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM file_scan_record s JOIN file_object f ON f.workspace_id=s.workspace_id AND f.id=s.file_object_id WHERE s.workspace_id=? AND f.id=? AND s.engine='integration-test' AND s.outcome='CLEAN' AND s.recorded_at=f.scanned_at",
                        Integer.class,
                        UUID.fromString(ws),
                        UUID.fromString(id)))
                .isOne();
        var task = jdbcTemplate.queryForMap(
                "SELECT request_id,trace_id,status FROM file_processing_task WHERE workspace_id=? AND file_object_id=?",
                UUID.fromString(ws),
                UUID.fromString(id));
        assertThat(task)
                .containsEntry("request_id", "upload-origin")
                .containsEntry("trace_id", "trace-origin")
                .containsEntry("status", "COMPLETED");
        assertThat(jdbcTemplate.queryForMap(
                        "SELECT request_id,trace_id FROM audit_event WHERE workspace_id=? AND object_id=? AND action='FILE_SECURITY_SCAN'",
                        UUID.fromString(ws),
                        UUID.fromString(id)))
                .containsEntry("request_id", "upload-origin")
                .containsEntry("trace_id", "trace-origin");
    }

    /** 暂停本地原件写入，验证同空间写锁、跨空间进度和恢复后原件的完整性。 */
    @Test
    void slowWriteSerializesOnlyItsWorkspace(@Autowired com.zaxxer.hikari.HikariDataSource dataSource)
            throws Exception {
        String owner = registerAndLogin("disk-upload");
        String ws = createWorkspace(owner, "慢盘写入");
        String other = createWorkspace(owner, "并行写入");
        String target = createAsset(owner, ws, "原件目标");
        int sizeMiB = Integer.parseInt(System.getProperty("upload.sizeMiB", "1"));
        assertThat(sizeMiB).isBetween(1, 25);
        byte[] bytes = "b".repeat(sizeMiB * 1024 * 1024).getBytes(StandardCharsets.UTF_8);
        var holder = new java.util.concurrent.CompletableFuture<Integer>();
        var release = new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
                    holder.complete(jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    if (!release.await(12, java.util.concurrent.TimeUnit.SECONDS)) throw new IOException("等待写入恢复超时");
                    return call.callRealMethod();
                })
                .when(lifecycleStorage)
                .put(
                        org.mockito.ArgumentMatchers.startsWith("workspaces/" + ws + "/"),
                        org.mockito.ArgumentMatchers.any(Path.class));
        String fileId;
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(3)) {
            var upload = pool.submit(() -> uploadFile(owner, ws, target, "large.txt", "text/plain", bytes)
                    .andExpect(status().isCreated())
                    .andReturn());
            java.util.concurrent.Future<String> blocked;
            try {
                int pid = holder.get(10, java.util.concurrent.TimeUnit.SECONDS);
                blocked = pool.submit(() -> createAsset(owner, ws, "等待写入"));
                // 将等待关系绑定到本次原件写入的会话，避免把线程调度延迟算作锁竞争。
                org.awaitility.Awaitility.await()
                        .atMost(java.time.Duration.ofSeconds(5))
                        .until(() -> Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                                "SELECT EXISTS (SELECT 1 FROM pg_locks WHERE NOT granted AND ? = ANY(pg_blocking_pids(pid)))",
                                Boolean.class,
                                pid)));
                var concurrent = pool.submit(() -> createAsset(owner, other, "独立写入"));
                assertThat(concurrent.get(3, java.util.concurrent.TimeUnit.SECONDS))
                        .isNotBlank();
                assertThat(blocked.isDone()).isFalse();
                var connections = dataSource.getHikariPoolMXBean();
                System.out.printf(
                        "slow-write sizeMiB=%d active=%d waiting=%d%n",
                        sizeMiB, connections.getActiveConnections(), connections.getThreadsAwaitingConnection());
            } finally {
                release.countDown();
            }
            fileId = dataValue(upload.get(15, java.util.concurrent.TimeUnit.SECONDS), "fileId");
            assertThat(blocked.get(10, java.util.concurrent.TimeUnit.SECONDS)).isNotBlank();
        }
        var stored = lifecycleFiles
                .findById(UUID.fromString(ws), UUID.fromString(fileId))
                .orElseThrow();
        assertThat(stored.sizeBytes()).isEqualTo(bytes.length);
        try (var stream = lifecycleStorage.open(stored.objectKey())) {
            assertThat(stream.readAllBytes()).isEqualTo(bytes);
        }
        processing.runBatch(100);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM file_scan_record WHERE workspace_id=? AND file_object_id=? AND outcome='CLEAN'",
                        Integer.class,
                        UUID.fromString(ws),
                        UUID.fromString(fileId)))
                .isOne();
    }

    /** 在真实文件打开前暂停请求，让主线程完成权限或状态变更，再检查响应未交付文件。 */
    private void revokeDuringOpen(
            String workspaceId,
            String fileId,
            String path,
            String token,
            int expectedStatus,
            java.util.concurrent.Callable<?> revoke)
            throws Exception {
        String key = lifecycleFiles
                .findById(UUID.fromString(workspaceId), UUID.fromString(fileId))
                .orElseThrow()
                .objectKey();
        var opened = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
                    opened.countDown();
                    if (!release.await(15, java.util.concurrent.TimeUnit.SECONDS)) throw new IOException("等待撤权超时");
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                                    .isActualTransactionActive())
                            .as("等待原件时不能持有事务")
                            .isFalse();
                    return call.callRealMethod();
                })
                .doCallRealMethod()
                .when(lifecycleStorage)
                .open(key);
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var response = executor.submit(
                    () -> mockMvc.perform(get(path).header("satoken", token)).andReturn());
            try {
                assertThat(opened.await(10, java.util.concurrent.TimeUnit.SECONDS))
                        .as(path)
                        .isTrue();
                revoke.call();
            } finally {
                release.countDown();
            }
            assertThat(response.get(15, java.util.concurrent.TimeUnit.SECONDS)
                            .getResponse()
                            .getStatus())
                    .as(path)
                    .isEqualTo(expectedStatus);
        }
    }

    /** 模拟磁盘打开阻塞，期间允许同空间写入和停用成员，返回字节前须重新核验资格。 */
    @Test
    void slowDownloadReleasesConnectionsAndRechecksAccess(@Autowired com.zaxxer.hikari.HikariDataSource dataSource)
            throws Exception {
        String owner = registerAndLogin("disk-owner");
        String reader = registerAndLogin("disk-reader");
        String ws = createWorkspace(owner, "慢盘下载");
        String member =
                addMember(owner, ws, reader, List.of("OPERATOR")).path("userId").asText();
        String asset = createAsset(owner, ws, "读写并发");
        byte[] bytes = "a".repeat(1024 * 1024).getBytes(StandardCharsets.UTF_8);
        var uploaded = uploadFile(owner, ws, asset, "manual.txt", "text/plain", bytes)
                .andExpect(status().isCreated())
                .andReturn();
        String id = dataValue(uploaded, "fileId");
        processing.runBatch(100);
        String key = lifecycleFiles
                .findById(UUID.fromString(ws), UUID.fromString(id))
                .orElseThrow()
                .objectKey();
        int readers = Integer.parseInt(System.getProperty("download.readers", "2"));
        assertThat(readers).isBetween(2, dataSource.getMaximumPoolSize() - 1);
        var entered = new java.util.concurrent.CountDownLatch(readers);
        var release = new java.util.concurrent.CountDownLatch(1);
        var inTransaction = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(call -> {
                    if (org.springframework.transaction.support.TransactionSynchronizationManager
                            .isActualTransactionActive()) inTransaction.incrementAndGet();
                    entered.countDown();
                    if (!release.await(15, java.util.concurrent.TimeUnit.SECONDS)) throw new IOException("等待读取超时");
                    return call.callRealMethod();
                })
                .when(lifecycleStorage)
                .open(key);
        String url = "/api/v1/workspaces/" + ws + "/files/" + id + "/content";
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(readers)) {
            var requests = new java.util.ArrayList<java.util.concurrent.Future<MvcResult>>();
            try {
                for (int i = 0; i < readers; i++) {
                    String token = i == 0 ? reader : owner;
                    requests.add(pool.submit(() ->
                            mockMvc.perform(get(url).header("satoken", token)).andReturn()));
                }
                assertThat(entered.await(10, java.util.concurrent.TimeUnit.SECONDS))
                        .isTrue();
                var connections = dataSource.getHikariPoolMXBean();
                System.out.printf(
                        "slow-download readers=%d transactions=%d active=%d waiting=%d%n",
                        readers,
                        inTransaction.get(),
                        connections.getActiveConnections(),
                        connections.getThreadsAwaitingConnection());
                assertThat(createAsset(owner, ws, "等待期间写入")).isNotBlank();
                updateMember(owner, ws, member, List.of("OPERATOR"), "DISABLED", 0)
                        .andExpect(status().isOk());
            } finally {
                release.countDown();
            }
            for (int i = 0; i < readers; i++) {
                var response = requests.get(i)
                        .get(15, java.util.concurrent.TimeUnit.SECONDS)
                        .getResponse();
                assertThat(response.getStatus()).isEqualTo(i == 0 ? 403 : 200);
                if (i != 0) assertThat(response.getContentAsByteArray()).isEqualTo(bytes);
            }
        }
        assertThat(inTransaction.get()).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE workspace_id=? AND object_id=? AND action='FILE_DOWNLOAD' AND outcome='SUCCESS'",
                        Integer.class,
                        UUID.fromString(ws),
                        UUID.fromString(id)))
                .isEqualTo(readers - 1);
    }

    /** 扫描失败和普通重试保持源链路，终态失败后的新上传启动新链路而不复用旧请求。 */
    @Test
    void scanRetryKeepsTraceAndNewAttemptRebindsTrace() throws Exception {
        String owner = registerAndLogin("trace-retry-owner");
        String ws = createWorkspace(owner, "扫描重试链路");
        String asset = createAsset(owner, ws, "失败来源");
        String root = "/api/v1/workspaces/" + ws;
        byte[] bytes = "SIMULATED_SCAN_FAILURE".getBytes(StandardCharsets.UTF_8);
        String id = dataValue(
                mockMvc.perform(multipart(root + "/assets/" + asset + "/files")
                                .file(new MockMultipartFile("file", "failure.txt", "text/plain", bytes))
                                .header("satoken", owner)
                                .header("X-Request-Id", "retry-request")
                                .header("X-Trace-Id", "retry-trace"))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        processing.runBatch(100);
        // 领取服务使用应用时钟。沿用该时钟写入的创建时间，避免数据库容器时钟漂移使重试仍未到期。
        assertThat(jdbcTemplate.update(
                        """
                        UPDATE file_processing_task SET available_at=created_at
                        WHERE workspace_id=? AND file_object_id=? AND status='PENDING'
                          AND attempts=1 AND available_at>created_at
                        """,
                        UUID.fromString(ws),
                        UUID.fromString(id)))
                .isOne();
        processing.runBatch(100);
        mockMvc.perform(get(root + "/operations/metrics")
                        .header("satoken", owner)
                        .param("correlation", "retry-trace"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.queues[1].retrying").value(1))
                .andExpect(jsonPath("$.data.queues[1].retries").value(1))
                .andExpect(jsonPath("$.data.tasks[0].attempts").value(2))
                .andExpect(jsonPath("$.data.tasks[0].availableAt").exists());
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM file_scan_record s JOIN file_object f ON f.workspace_id=s.workspace_id AND f.id=s.file_object_id WHERE s.workspace_id=? AND f.id=? AND s.outcome='SCAN_FAILED' AND f.scanned_at IS NULL",
                        Integer.class,
                        UUID.fromString(ws),
                        UUID.fromString(id)))
                .isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE workspace_id=? AND object_id=? AND action='FILE_SECURITY_SCAN_FAILED' AND trace_id='retry-trace'",
                        Integer.class,
                        UUID.fromString(ws),
                        UUID.fromString(id)))
                .isEqualTo(2);
        jdbcTemplate.update(
                "UPDATE file_processing_task SET status='FAILED',attempts=max_attempts WHERE workspace_id=? AND file_object_id=?",
                UUID.fromString(ws),
                UUID.fromString(id));
        mockMvc.perform(multipart(root + "/assets/" + asset + "/files")
                        .file(new MockMultipartFile("file", "failure.txt", "text/plain", bytes))
                        .header("satoken", owner)
                        .header("X-Request-Id", "new-request")
                        .header("X-Trace-Id", "new-trace"))
                .andExpect(status().isCreated());
        processing.runBatch(100);
        assertThat(jdbcTemplate.queryForMap(
                        "SELECT request_id,trace_id FROM file_processing_task WHERE workspace_id=? AND file_object_id=?",
                        UUID.fromString(ws),
                        UUID.fromString(id)))
                .containsEntry("request_id", "new-request")
                .containsEntry("trace_id", "new-trace");
        // 同一测试类共用真实队列。让这个合成故障样本耗尽重试，避免后续协议测试误领到它。
        for (int attempt = 1; attempt < 3; attempt++) {
            assertThat(jdbcTemplate.update(
                            "UPDATE file_processing_task SET available_at=created_at WHERE workspace_id=? AND file_object_id=? AND status='PENDING' AND attempts=? AND trace_id='new-trace'",
                            UUID.fromString(ws),
                            UUID.fromString(id),
                            attempt))
                    .isOne();
            processing.runBatch(100);
        }
        assertThat(jdbcTemplate.queryForMap(
                        "SELECT status,attempts,trace_id FROM file_processing_task WHERE workspace_id=? AND file_object_id=?",
                        UUID.fromString(ws),
                        UUID.fromString(id)))
                .containsEntry("status", "FAILED")
                .containsEntry("attempts", 3)
                .containsEntry("trace_id", "new-trace");
    }

    /** 统一通过真实 HTTP 提交带键资产创建，供重放和并发测试复用。 */
    private String commandAssetForTest(String token, String root, UUID key, String title) throws Exception {
        return dataNode(mockMvc.perform(post(root + "/assets")
                                .header("satoken", token)
                                .header("Idempotency-Key", key)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("title", title))))
                        .andExpect(status().isCreated())
                        .andReturn())
                .path("id")
                .asText();
    }

    /** 旧事件再次发布不得复活终态失败的扫描任务，也不能把新来源改回旧来源。 */
    @Test
    void duplicateOutboxPublicationDoesNotResetFailedTask(
            @Autowired com.contentaiops.platform.application.processing.OutboxEventDispatchService dispatch)
            throws Exception {
        String token = registerAndLogin("review-outbox-replay");
        String ws = createWorkspace(token, "事件重复保护");
        String asset = createAsset(token, ws, "事件来源");
        String id = dataValue(
                uploadFile(
                                token,
                                ws,
                                asset,
                                "event.txt",
                                "text/plain",
                                "outbox replay unique source".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        processing.runBatch(100);
        UUID space = UUID.fromString(ws), file = UUID.fromString(id);
        UUID eventId = jdbcTemplate.queryForObject(
                "SELECT id FROM outbox_event WHERE workspace_id=? AND aggregate_id=?", UUID.class, space, file);
        int attempts = jdbcTemplate.queryForObject(
                "SELECT attempts FROM outbox_event WHERE workspace_id=? AND id=?", Integer.class, space, eventId);
        jdbcTemplate.update(
                "UPDATE file_processing_task SET status='FAILED',attempts=max_attempts,request_id='new-request-owner',trace_id='new-trace-owner' WHERE workspace_id=? AND file_object_id=?",
                space,
                file);
        var now = OffsetDateTime.now(clock);
        var old = com.contentaiops.platform.domain.processing.OutboxEvent.reconstitute(
                        eventId,
                        space,
                        "FileObject",
                        file,
                        "FILE_UPLOADED",
                        "{}",
                        com.contentaiops.platform.domain.processing.OutboxStatus.PROCESSING,
                        attempts,
                        now,
                        now)
                .withTrace("old-request", "old-trace");
        dispatch.publish(old);
        dispatch.recordFailure(old, "迟到失败");
        assertThat(jdbcTemplate.queryForMap(
                        "SELECT status,trace_id,request_id FROM file_processing_task WHERE workspace_id=? AND file_object_id=?",
                        space,
                        file))
                .containsEntry("status", "FAILED")
                .containsEntry("request_id", "new-request-owner")
                .containsEntry("trace_id", "new-trace-owner");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT status FROM outbox_event WHERE workspace_id=? AND id=?", String.class, space, eventId))
                .isEqualTo("PUBLISHED");
    }

    /** 领取次数是现有租约身份，旧成功与旧失败均不能覆盖新领取；发布和任务创建同事务回滚。 */
    @Test
    void staleOutboxClaimsCannotOverwriteCurrentLeaseAndPublicationRollsBackAtomically(
            @Autowired com.contentaiops.platform.application.processing.OutboxEventDispatchService dispatch)
            throws Exception {
        String token = registerAndLogin("review-outbox-lease");
        String ws = createWorkspace(token, "事件租约隔离");
        String asset = createAsset(token, ws, "租约来源");
        String id = dataValue(
                uploadFile(
                                token,
                                ws,
                                asset,
                                "lease.txt",
                                "text/plain",
                                "outbox lease unique source".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        UUID space = UUID.fromString(ws), file = UUID.fromString(id);
        UUID eventId = jdbcTemplate.queryForObject(
                "SELECT id FROM outbox_event WHERE workspace_id=? AND aggregate_id=?", UUID.class, space, file);
        // 合成两次领取之间的停顿，旧 DTO 只代表第一轮已过期的租约。
        jdbcTemplate.update(
                "UPDATE outbox_event SET status='PROCESSING',attempts=2,locked_at=now(),locked_by='current-worker' WHERE workspace_id=? AND id=?",
                space,
                eventId);
        var now = OffsetDateTime.now(clock);
        var old = com.contentaiops.platform.domain.processing.OutboxEvent.reconstitute(
                        eventId,
                        space,
                        "FileObject",
                        file,
                        "FILE_UPLOADED",
                        "{}",
                        com.contentaiops.platform.domain.processing.OutboxStatus.PROCESSING,
                        1,
                        now,
                        now)
                .withTrace("old-request", "old-trace");
        dispatch.recordFailure(old, "旧失败迟到");
        dispatch.publish(old);
        assertThat(jdbcTemplate.queryForMap(
                        "SELECT status,attempts,locked_by FROM outbox_event WHERE workspace_id=? AND id=?",
                        space,
                        eventId))
                .containsEntry("status", "PROCESSING")
                .containsEntry("attempts", 2)
                .containsEntry("locked_by", "current-worker");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM file_processing_task WHERE workspace_id=? AND file_object_id=?",
                        Integer.class,
                        space,
                        file))
                .isZero();
        var current = com.contentaiops.platform.domain.processing.OutboxEvent.reconstitute(
                        eventId,
                        space,
                        "FileObject",
                        file,
                        "FILE_UPLOADED",
                        "{}",
                        com.contentaiops.platform.domain.processing.OutboxStatus.PROCESSING,
                        2,
                        now,
                        now)
                .withTrace("current-request", "current-trace");
        var tx = new org.springframework.transaction.support.TransactionTemplate(lifecycleTransactions);
        tx.executeWithoutResult(state -> {
            dispatch.publish(current);
            state.setRollbackOnly();
        });
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT status FROM outbox_event WHERE workspace_id=? AND id=?", String.class, space, eventId))
                .isEqualTo("PROCESSING");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM file_processing_task WHERE workspace_id=? AND file_object_id=?",
                        Integer.class,
                        space,
                        file))
                .isZero();
        dispatch.publish(current);
        assertThat(jdbcTemplate.queryForMap(
                        "SELECT status,request_id,trace_id FROM file_processing_task WHERE workspace_id=? AND file_object_id=?",
                        space,
                        file))
                .containsEntry("status", "PENDING")
                .containsEntry("request_id", "current-request")
                .containsEntry("trace_id", "current-trace");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT status FROM outbox_event WHERE workspace_id=? AND id=?", String.class, space, eventId))
                .isEqualTo("PUBLISHED");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ScannerConfig {
        /** 集成测试使用无害标记模拟感染内容，避免宿主杀毒软件锁定 EICAR 临时文件。 */
        @Bean
        @Primary
        MalwareScanner integrationMalwareScanner() {
            return input -> {
                String content = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                if (content.contains("SIMULATED_SCAN_FAILURE")) throw new IOException("模拟扫描故障");
                if (content.contains("SIMULATED_MALWARE_PAYLOAD")) {
                    return new MalwareScanResult(MalwareVerdict.INFECTED, "integration-test", "模拟感染内容");
                }
                return new MalwareScanResult(MalwareVerdict.CLEAN, "integration-test", "未发现模拟感染内容");
            };
        }
    }

    private static Path createStorageRoot() {
        try {
            return Files.createTempDirectory("content-ai-ops-it-storage-");
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    @Test
    void ownerNeedsExplicitBusinessRoleAndStaleRoleUpdatesCannotRestoreAccess() throws Exception {
        String token = registerAndLogin("owner-scope");
        String workspaceId = createAdministrativeWorkspace(token, "Admin only");
        JsonNode membership = currentMembership(token, workspaceId);
        String userId = membership.path("userId").asText();
        assertThat(membership.path("permissions").toString()).doesNotContain("FILE_READ", "ASSET_READ");
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets", workspaceId)
                        .header("satoken", token))
                .andExpect(status().isForbidden());
        updateMember(token, workspaceId, userId, List.of("OWNER", "OPERATOR"), "ACTIVE", 0)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lockVersion").value(1));
        String assetId = createAsset(token, workspaceId, "Explicit access");
        updateMember(token, workspaceId, userId, List.of("OWNER"), "ACTIVE", 1).andExpect(status().isOk());
        updateMember(token, workspaceId, userId, List.of("OWNER", "OPERATOR"), "ACTIVE", 0)
                .andExpect(status().isConflict());
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets/{assetId}", workspaceId, assetId)
                        .header("satoken", token))
                .andExpect(status().isForbidden());
    }

    @Test
    void producerCannotPublishAndLegacyPublicationDoesNotApproveDrafts() throws Exception {
        String owner = registerAndLogin("publisher-owner");
        String producer = registerAndLogin("producer");
        String workspaceId = createWorkspace(owner, "Publication boundary");
        addMember(owner, workspaceId, producer, List.of("PRODUCER"));
        String assetId = createAsset(producer, workspaceId, "Unreviewed draft");
        mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/assets/{assetId}/publish", workspaceId, assetId)
                        .header("satoken", producer))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/assets/{assetId}/publish", workspaceId, assetId)
                        .header("satoken", owner))
                .andExpect(status().isConflict());
        assertThat(assets.findById(UUID.fromString(workspaceId), UUID.fromString(assetId))
                        .orElseThrow()
                        .status())
                .isEqualTo(com.contentaiops.platform.domain.asset.AssetStatus.DRAFT);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE workspace_id = ? AND action = 'ASSET_PUBLISH' AND outcome = 'DENIED'",
                        Integer.class,
                        UUID.fromString(workspaceId)))
                .isEqualTo(1);
    }

    @Test
    void disabledMembershipRejectsExistingSessionAndCanBeReenabled() throws Exception {
        String owner = registerAndLogin("disable-owner");
        String operator = registerAndLogin("disabled-operator");
        String workspaceId = createWorkspace(owner, "Disabled membership");
        JsonNode member = addMember(owner, workspaceId, operator, List.of("OPERATOR"));
        String userId = member.path("userId").asText();
        updateMember(owner, workspaceId, userId, List.of("OPERATOR"), "DISABLED", 0)
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets", workspaceId)
                        .header("satoken", operator))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/members/me", workspaceId)
                        .header("satoken", operator))
                .andExpect(status().isForbidden());
        updateMember(owner, workspaceId, userId, List.of("OPERATOR"), "ACTIVE", 1)
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets", workspaceId)
                        .header("satoken", operator))
                .andExpect(status().isOk());
    }

    @Test
    void concurrentSelfDisablingAdministratorsAlwaysLeaveOneActiveAdministrator() throws Exception {
        String owner = registerAndLogin("last-owner");
        String admin = registerAndLogin("last-admin");
        String workspaceId = createAdministrativeWorkspace(owner, "Last administrator");
        String ownerId = currentMembership(owner, workspaceId).path("userId").asText();
        String adminId = addMember(owner, workspaceId, admin, List.of("ADMIN"))
                .path("userId")
                .asText();
        var ready = new java.util.concurrent.CountDownLatch(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                ready.countDown();
                start.await();
                return updateMember(owner, workspaceId, ownerId, List.of("OWNER"), "DISABLED", 0)
                        .andReturn()
                        .getResponse()
                        .getStatus();
            });
            var second = executor.submit(() -> {
                ready.countDown();
                start.await();
                return updateMember(admin, workspaceId, adminId, List.of("ADMIN"), "DISABLED", 0)
                        .andReturn()
                        .getResponse()
                        .getStatus();
            });
            assertThat(ready.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(List.of(
                            first.get(15, java.util.concurrent.TimeUnit.SECONDS),
                            second.get(15, java.util.concurrent.TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM membership WHERE workspace_id = ? AND status = 'ACTIVE'",
                        Integer.class,
                        UUID.fromString(workspaceId)))
                .isEqualTo(1);
    }

    @Test
    void withdrawalBlocksOldFileAccessWithoutRevokingIndependentSharedAsset() throws Exception {
        String token = registerAndLogin("withdraw-files");
        String workspaceId = createWorkspace(token, "Withdrawal");
        String firstAsset = createAsset(token, workspaceId, "First asset");
        String secondAsset = createAsset(token, workspaceId, "Independent asset");
        byte[] content = "shared withdrawal content".getBytes(StandardCharsets.UTF_8);
        String fileId = dataValue(
                uploadFile(token, workspaceId, firstAsset, "a.txt", "text/plain", content)
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        uploadFile(token, workspaceId, secondAsset, "b.txt", "text/plain", content)
                .andExpect(status().isCreated());
        processing.runBatch(100);
        for (String assetId : List.of(firstAsset, secondAsset)) {
            Asset asset = assets.findById(UUID.fromString(workspaceId), UUID.fromString(assetId))
                    .orElseThrow();
            asset.publish(OffsetDateTime.now(clock));
            assets.update(asset);
        }
        uploadFile(token, workspaceId, firstAsset, "changed.txt", "text/plain", new byte[] {1})
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/assets/{assetId}/withdraw", workspaceId, firstAsset)
                        .header("satoken", token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets/{assetId}/files", workspaceId, firstAsset)
                        .header("satoken", token))
                .andExpect(status().isForbidden());
        // 同一个物理文件仍挂在独立资产上，按文件名和扩展名筛选都只能命中未撤回的关联。
        String library = "/api/v1/workspaces/" + workspaceId + "/assets";
        mockMvc.perform(get(library).header("satoken", token).param("keyword", ".txt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(secondAsset));
        mockMvc.perform(get(library).header("satoken", token).param("extension", "txt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(secondAsset));
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/files/{fileId}/content", workspaceId, fileId)
                        .header("satoken", token))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/assets/{assetId}/withdraw", workspaceId, secondAsset)
                        .header("satoken", token))
                .andExpect(status().isOk());
        mockMvc.perform(get(library).header("satoken", token).param("keyword", ".txt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        mockMvc.perform(get(library).header("satoken", token).param("keyword", "First asset"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(firstAsset));
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/files/{fileId}/content", workspaceId, fileId)
                        .header("satoken", token))
                .andExpect(status().isForbidden());
    }

    /** 仅拦截测试需要暂停的单次调用，其余场景仍使用真实本地规则。 */
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private com.contentaiops.platform.infrastructure.ai.LocalMetadataGenerator adviceGenerator;

    /** 模型在事务外执行，出错及等待期间许可撤销都不得返回或保存建议正文。 */
    @Test
    void adviceFailureAndRevocationNeverDeliverStaleText(
            @Autowired com.contentaiops.platform.application.processing.DocumentIndexService worker) throws Exception {
        String owner = registerAndLogin("advice-race"),
                ws = createWorkspace(owner, "整理中撤权"),
                asset = createAsset(owner, ws, "检修");
        String file = dataValue(
                uploadFile(owner, ws, asset, "work.txt", "text/plain", "待保护的登记文字".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        processing.runBatch(100);
        var now = OffsetDateTime.now(clock);
        var source = new com.contentaiops.platform.domain.asset.SourceLicense(
                "自制",
                "资料",
                "团队",
                "自制",
                now,
                "内部",
                "证据",
                Set.of("AI_METADATA"),
                Set.of("团队"),
                Set.of("LOCAL"),
                Set.of("CN"),
                now.minusDays(1),
                now.plusDays(1));
        var root = "/api/v1/workspaces/" + ws + "/assets/" + asset + "/versions";
        var body = Map.of(
                "content",
                Map.of("title", "检修", "typeCode", "document", "fileIds", List.of(file), "sourceLicense", source));
        String version = dataValue(
                mockMvc.perform(post(root)
                                .header("satoken", owner)
                                .header("Idempotency-Key", UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsBytes(body)))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        var license = root + "/" + version + "/license";
        var url = root + "/" + version + "/files/" + file + "/metadata-suggestions";
        mockMvc.perform(post(license)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                Map.of("lockVersion", 0, "decision", "VERIFIED", "reason", "已核验"))))
                .andExpect(status().isOk());
        worker.runBatch(1000);
        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.doThrow(new IllegalStateException("私有模型错误"))
                .doAnswer(call -> {
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                                    .isActualTransactionActive())
                            .isFalse();
                    started.countDown();
                    if (!release.await(15, java.util.concurrent.TimeUnit.SECONDS))
                        throw new IllegalStateException("等待撤权超时");
                    return call.callRealMethod();
                })
                .when(adviceGenerator)
                .generate(org.mockito.ArgumentMatchers.any());
        mockMvc.perform(post(url).header("satoken", owner))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("私有模型错误"))));
        try (var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var response = pool.submit(
                    () -> mockMvc.perform(post(url).header("satoken", owner)).andReturn());
            try {
                assertThat(started.await(10, java.util.concurrent.TimeUnit.SECONDS))
                        .isTrue();
                mockMvc.perform(post(license)
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsBytes(
                                        Map.of("lockVersion", 1, "decision", "REVOKED", "reason", "撤销许可"))))
                        .andExpect(status().isOk());
            } finally {
                release.countDown();
            }
            var result = response.get(12, java.util.concurrent.TimeUnit.SECONDS).getResponse();
            assertThat(result.getStatus()).isEqualTo(409);
            assertThat(result.getContentAsString(StandardCharsets.UTF_8)).doesNotContain("待保护的登记文字");
        }
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM metadata_suggestion WHERE workspace_id=? AND status='FAILED' AND evidence IS NULL",
                        Integer.class,
                        UUID.fromString(ws)))
                .isEqualTo(2);
    }

    /** 整理必须绑定当前来源、许可与上传人范围，核对采纳时的重放和撤权回滚。 */
    @Test
    void suggestionsNeedVerifiedPurposeReadyTextAndSameAuthor(
            @Autowired com.contentaiops.platform.application.processing.DocumentIndexService worker) throws Exception {
        String owner = registerAndLogin("advice-author"),
                other = registerAndLogin("advice-peer"),
                viewer = registerAndLogin("advice-view");
        String ws = createWorkspace(owner, "辅助整理"), asset = createAsset(owner, ws, "设备保养");
        addMember(owner, ws, other, List.of("OPERATOR"));
        addMember(owner, ws, viewer, List.of("VIEWER"));
        String file = dataValue(
                uploadFile(
                                owner,
                                ws,
                                asset,
                                "training.txt",
                                "text/plain",
                                "培训资料。检修设备之前请断开电源。".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        String root = "/api/v1/workspaces/" + ws + "/assets/" + asset + "/versions";
        String url = "";
        String parent = "";
        for (boolean allowed : List.of(false, true)) {
            var now = OffsetDateTime.now(clock);
            var source = new com.contentaiops.platform.domain.asset.SourceLicense(
                    "自制",
                    "手册",
                    "团队",
                    "自制",
                    now,
                    "内部",
                    "测试凭证",
                    allowed ? Set.of("AI_METADATA", "INTERNAL") : Set.of("INTERNAL"),
                    Set.of("所有"),
                    Set.of("LOCAL"),
                    Set.of("CN"),
                    now.minusDays(1),
                    now.plusDays(2));
            var body = Map.of(
                    "content",
                    Map.of("title", "记录", "typeCode", "document", "fileIds", List.of(file), "sourceLicense", source));
            parent = dataValue(
                    mockMvc.perform(post(root)
                                    .header("satoken", owner)
                                    .header("Idempotency-Key", UUID.randomUUID())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsBytes(body)))
                            .andExpect(status().isCreated())
                            .andReturn(),
                    "id");
            url = root + "/" + parent + "/files/" + file + "/metadata-suggestions";
            mockMvc.perform(post(url).header("satoken", owner)).andExpect(status().isConflict());
            mockMvc.perform(post(root + "/" + parent + "/license")
                            .header("satoken", owner)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsBytes(
                                    Map.of("lockVersion", 0, "decision", "VERIFIED", "reason", "已核验"))))
                    .andExpect(status().isOk());
            if (!allowed) mockMvc.perform(post(url).header("satoken", owner)).andExpect(status().isConflict());
        }
        processing.runBatch(100);
        mockMvc.perform(post(url).header("satoken", owner)).andExpect(status().isConflict());
        worker.runBatch(1000);
        mockMvc.perform(post(url).header("satoken", viewer)).andExpect(status().isForbidden());
        mockMvc.perform(post(url.replace(ws, createWorkspace(owner, "独立空间"))).header("satoken", owner))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(url.replace(file, UUID.randomUUID().toString())).header("satoken", owner))
                .andExpect(status().isNotFound());
        String suggestion = dataValue(
                mockMvc.perform(post(url).header("satoken", owner))
                        .andExpect(status().isOk())
                        .andExpect(header().string("Cache-Control", "no-store"))
                        .andExpect(jsonPath("$.data.engine").value("RULES"))
                        .andExpect(jsonPath("$.data.advice.summary").value("检修设备之前请断开电源。"))
                        .andExpect(jsonPath("$.data.advice.typeCode").value("training"))
                        .andExpect(jsonPath("$.data.advice.evidence[0].start").value(6))
                        .andExpect(
                                jsonPath("$.data.advice.evidence[0].confidence").doesNotExist())
                        .andReturn(),
                "id");
        var content = new java.util.HashMap<String, Object>(Map.of(
                "title",
                "手工填写",
                "typeCode",
                "training",
                "fileIds",
                List.of(file),
                "sourceLicense",
                Map.of(),
                "summary",
                "人工改写的摘要",
                "suggestionId",
                suggestion));
        var draft = Map.of("previousVersionId", parent, "content", content);
        UUID key = UUID.randomUUID();
        mockMvc.perform(post(root)
                        .header("satoken", other)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(draft)))
                .andExpect(status().isConflict());
        for (int i = 0; i < 2; i++)
            mockMvc.perform(post(root)
                            .header("satoken", owner)
                            .header("Idempotency-Key", key)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsBytes(draft)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.status").value("DRAFT"))
                    .andExpect(jsonPath("$.data.licenseStatus").value("UNKNOWN"))
                    .andExpect(jsonPath("$.data.content.summary").value("人工改写的摘要"))
                    .andExpect(jsonPath("$.data.content.suggestionId").value(suggestion));
        content.put("summary", "不同摘要");
        mockMvc.perform(post(root)
                        .header("satoken", owner)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(draft)))
                .andExpect(status().isConflict());
        mockMvc.perform(post(root)
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(draft)))
                .andExpect(status().isConflict());
        content.put(
                "suggestionId",
                dataValue(
                        mockMvc.perform(post(url).header("satoken", owner))
                                .andExpect(status().isOk())
                                .andReturn(),
                        "id"));
        mockMvc.perform(post(url).header("satoken", owner)).andExpect(status().isTooManyRequests());
        mockMvc.perform(post(root + "/" + parent + "/license")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                Map.of("lockVersion", 1, "decision", "REVOKED", "reason", "不再许可"))))
                .andExpect(status().isOk());
        mockMvc.perform(post(root)
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(draft)))
                .andExpect(status().isConflict());
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM asset_version WHERE workspace_id=?", Integer.class, UUID.fromString(ws)))
                .isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM metadata_suggestion WHERE workspace_id=? AND adopted_version_id IS NOT NULL AND evidence::text NOT LIKE '%电源%'",
                        Integer.class, UUID.fromString(ws)))
                .isOne();
    }

    /** 仅在请求体传入用户原始问题，使用真实身份和工作空间。 */
    private org.springframework.test.web.servlet.ResultActions ask(
            String ws, String token, String question, boolean model) throws Exception {
        return mockMvc.perform(post("/api/v1/workspaces/" + ws + "/library/answers")
                .header("satoken", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(Map.of("question", question, "useModel", model))));
    }

    /** 追问只携带原件坐标和新问题，旧答案不能作为新证据。 */
    private org.springframework.test.web.servlet.ResultActions followUp(
            String ws, String actor, Map<String, Object> source) throws Exception {
        return mockMvc.perform(post("/api/v1/workspaces/" + ws + "/library/answers")
                .header("satoken", actor)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(Map.of("question", "source", "source", source))));
    }

    /** 用固定向量模拟模型中断、重建和等待中许可变化，所有资格与排名均使用真实 PostgreSQL。 */
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private com.contentaiops.platform.infrastructure.ai.LocalEmbeddings embeddingModel;
    /** 索引调度关闭，按批显式推进，避免并发调度改变断言时序。 */
    @Autowired
    private com.contentaiops.platform.application.processing.SemanticIndexService semanticWorker;
    /** 每次都提交新的问题并明确启用混合检索。 */
    private org.springframework.test.web.servlet.ResultActions hybrid(UUID ws, String token, String text)
            throws Exception {
        return mockMvc.perform(post("/api/v1/workspaces/" + ws + "/library/answers")
                .header("satoken", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(Map.of("question", text, "hybrid", true))));
    }
    /** 用合成许可与新代次复核限流、断点、受限用户和迟到的向量。 */
    private void verifySemanticIndex(UUID ws, String owner, String peer, String version) throws Exception {
        var first = new com.contentaiops.platform.application.port.out.file.EmbeddingModel.Settings(
                true, "fixture-1", 0.55, 3);
        var second = new com.contentaiops.platform.application.port.out.file.EmbeddingModel.Settings(
                true, "fixture-2", 0.55, 10);
        var id = UUID.fromString(version);
        hybrid(ws, owner, "version source")
                .andExpect(jsonPath("$.data.retrieval").value("UNAVAILABLE"));
        org.mockito.Mockito.doReturn(first).when(embeddingModel).settings();
        semanticWorker.runBatch();
        hybrid(ws, owner, "version source")
                .andExpect(jsonPath("$.data.retrieval").value("NOT_READY"));
        org.mockito.Mockito.verify(embeddingModel, org.mockito.Mockito.never())
                .encode(org.mockito.ArgumentMatchers.anyList());
        jdbcTemplate.update(
                "UPDATE asset_version SET content=jsonb_set(content,'{sourceLicense,purposes}', '[\"EXTERNAL\",\"AI_EMBEDDING\"]'::jsonb) WHERE workspace_id=? AND id=?",
                ws,
                id);
        org.mockito.Mockito.doThrow(new IllegalStateException("断线"))
                .doReturn(List.of(new float[] {1, 0}))
                .when(embeddingModel)
                .encode(List.of("version source"));
        semanticWorker.runBatch();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM semantic_index WHERE workspace_id=? AND NOT ready AND failures=1 AND retry_at>now()",
                        Integer.class,
                        ws))
                .isOne();
        semanticWorker.runBatch();
        jdbcTemplate.update("UPDATE semantic_index SET retry_at=now() WHERE workspace_id=?", ws);
        semanticWorker.runBatch();
        semanticWorker.runBatch();
        org.mockito.Mockito.verify(embeddingModel, org.mockito.Mockito.times(2)).encode(List.of("version source"));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM semantic_chunk WHERE workspace_id=?", Integer.class, ws))
                .isOne();
        hybrid(ws, peer, "同义问题")
                .andExpect(jsonPath("$.data.retrieval").value("NOT_READY"))
                .andExpect(jsonPath("$.data.citations").isEmpty());
        org.mockito.Mockito.doReturn(new float[] {1, 0})
                .doThrow(new IllegalStateException("推理失败"))
                .doReturn(new float[] {1, 0})
                .when(embeddingModel)
                .question(org.mockito.ArgumentMatchers.anyString());
        hybrid(ws, owner, "同义问题")
                .andExpect(jsonPath("$.data.retrieval").value("HYBRID"))
                .andExpect(jsonPath("$.data.citations[0].versionId").value(version))
                .andExpect(jsonPath("$.data.citations[0].modelAllowed").value(false));
        hybrid(ws, owner, "version source")
                .andExpect(jsonPath("$.data.retrieval").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.data.citations[0].quote").value("version source"));
        hybrid(ws, owner, "version source")
                .andExpect(jsonPath("$.data.citations.length()").value(1));
        hybrid(ws, owner, "version source")
                .andExpect(jsonPath("$.data.retrieval").value("LIMIT"))
                .andExpect(jsonPath("$.data.citations.length()").value(1));
        org.mockito.Mockito.doReturn(second).when(embeddingModel).settings();
        hybrid(ws, owner, "同义问题")
                .andExpect(jsonPath("$.data.retrieval").value("NOT_READY"))
                .andExpect(jsonPath("$.data.citations").isEmpty());
        semanticWorker.runBatch();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT profile FROM semantic_index WHERE workspace_id=? AND ready", String.class, ws))
                .isEqualTo("fixture-2");
        org.mockito.Mockito.doAnswer(call -> {
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                                    .isActualTransactionActive())
                            .isFalse();
                    jdbcTemplate.update(
                            "UPDATE asset_version SET license_status='REVOKED' WHERE workspace_id=? AND id=?", ws, id);
                    return new float[] {1, 0};
                })
                .when(embeddingModel)
                .question("同义问题");
        hybrid(ws, owner, "同义问题").andExpect(jsonPath("$.data.citations").isEmpty());
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM semantic_chunk WHERE workspace_id=?", Integer.class, ws))
                .isZero();
        jdbcTemplate.update("UPDATE asset_version SET license_status='VERIFIED' WHERE workspace_id=? AND id=?", ws, id);
        org.mockito.Mockito.doAnswer(call -> {
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                                    .isActualTransactionActive())
                            .isFalse();
                    jdbcTemplate.update(
                            "UPDATE asset_version SET content=jsonb_set(content,'{sourceLicense,purposes}','[\"EXTERNAL\"]'::jsonb) WHERE workspace_id=? AND id=?",
                            ws,
                            id);
                    return List.of(new float[] {1, 0});
                })
                .when(embeddingModel)
                .encode(List.of("version source"));
        semanticWorker.runBatch();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM semantic_index WHERE workspace_id=?", Integer.class, ws))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM semantic_chunk WHERE workspace_id=?", Integer.class, ws))
                .isZero();
    }

    /** 使用真实运行表验证模型等待中许可截止、失败回退与主动拒答。 */
    private void checkAnswerRevocation(UUID ws, String owner, String versionId) throws Exception {
        var model = new com.contentaiops.platform.application.port.out.asset.MetadataGenerator.Settings(
                "MODEL", "local", "http://127.0.0.1:8801/v1/chat/completions", 5, 256);
        org.mockito.Mockito.doReturn(model).when(adviceGenerator).settings();
        var question = "version source";
        ask(ws.toString(), owner, question, true)
                .andExpect(jsonPath("$.data.mode").value("NO_PERMISSION"));
        jdbcTemplate.update(
                "UPDATE asset_version SET content=jsonb_set(content,'{sourceLicense,purposes}', '[\"EXTERNAL\",\"AI_QA\"]'::jsonb) WHERE workspace_id=? AND id=?",
                ws,
                UUID.fromString(versionId));
        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.doThrow(new IllegalStateException("私有模型错误"))
                .doReturn(0)
                .doAnswer(call -> {
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                                    .isActualTransactionActive())
                            .isFalse();
                    started.countDown();
                    if (!release.await(15, java.util.concurrent.TimeUnit.SECONDS))
                        throw new IllegalStateException("等待撤权超时");
                    return 1;
                })
                .when(adviceGenerator)
                .selectQuote(question, List.of(question));
        ask(ws.toString(), owner, question, true)
                .andExpect(jsonPath("$.data.mode").value("FALLBACK"))
                .andExpect(jsonPath("$.data.citations[0].quote").value(question));
        ask(ws.toString(), owner, question, true)
                .andExpect(jsonPath("$.data.mode").value("NO_ANSWER"))
                .andExpect(jsonPath("$.data.citations").isEmpty());
        try (var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var response = pool.submit(() -> ask(ws.toString(), owner, question, true));
            try {
                assertThat(started.await(10, java.util.concurrent.TimeUnit.SECONDS))
                        .isTrue();
                jdbcTemplate.update(
                        "UPDATE asset_version SET content=jsonb_set(content,'{sourceLicense,validUntil}',to_jsonb(now())) WHERE workspace_id=? AND id=?",
                        ws,
                        UUID.fromString(versionId));
            } finally {
                release.countDown();
            }
            response.get(12, java.util.concurrent.TimeUnit.SECONDS)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.mode").value("NO_ANSWER"))
                    .andExpect(jsonPath("$.data.citations").isEmpty());
        }
        assertThat(jdbcTemplate.queryForList(
                        "SELECT status FROM knowledge_answer WHERE workspace_id=? AND sources::text NOT LIKE '%version source%' AND sources #>> '{0,length}'='14'",
                        String.class, ws))
                .containsExactlyInAnyOrder("FAILED", "NO_ANSWER", "INVALIDATED");
    }

    /** 用真实授权、持久化和固定时钟验证同一版本的提醒阶段切换。 */
    @Test
    void versionReviewPublicationAndWithdrawalPreserveOldSnapshotAndCurrentPointer(
            @Autowired com.contentaiops.platform.application.workspace.WorkspaceAccessService inboxAccess,
            @Autowired com.contentaiops.platform.application.port.out.inbox.InboxRepository inboxRepository,
            @Autowired com.contentaiops.platform.application.audit.AuditService inboxAudit,
            @Autowired com.contentaiops.platform.application.processing.DocumentIndexService indexer)
            throws Exception {
        String owner = registerAndLogin("version-owner");
        String reviewer = registerAndLogin("version-reviewer");
        String workspaceId = createWorkspace(owner, "Version workflow");
        String reviewerId = addMember(owner, workspaceId, reviewer, List.of("REVIEWER"))
                .path("userId")
                .asText();
        String assetId = createAsset(owner, workspaceId, "Versioned guide");
        String fileId = dataValue(
                uploadFile(
                                owner,
                                workspaceId,
                                assetId,
                                "guide.txt",
                                "text/plain",
                                "version source".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        processing.runBatch(100);
        var now = OffsetDateTime.now(clock);
        var source = new com.contentaiops.platform.domain.asset.SourceLicense(
                "SELF_AUTHORED",
                "Synthetic source",
                "Example team",
                "Created",
                now,
                "Internal source",
                "Synthetic evidence",
                java.util.Set.of("EXTERNAL"),
                java.util.Set.of("advisors"),
                java.util.Set.of("LOCAL"),
                java.util.Set.of("CN"),
                now.minusDays(1),
                now.plusDays(30));
        var content = new com.contentaiops.platform.domain.asset.VersionContent(
                "Guide v1", "guide", java.util.Set.of(), List.of(UUID.fromString(fileId)), source, null);
        String root = "/api/v1/workspaces/" + workspaceId + "/assets/" + assetId + "/versions";
        MvcResult first = mockMvc.perform(post(root)
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("content", content))))
                .andExpect(status().isCreated())
                .andReturn();
        String versionId = dataValue(first, "id");
        mockMvc.perform(post(root + "/" + versionId + "/submit")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("lockVersion", 0, "reviewerId", reviewerId))))
                .andExpect(status().isOk());
        String inbox = "/api/v1/workspaces/" + workspaceId + "/inbox";
        String otherReviewer = registerAndLogin("inbox-other");
        addMember(owner, workspaceId, otherReviewer, List.of("REVIEWER"));
        mockMvc.perform(get(inbox).header("satoken", otherReviewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        mockMvc.perform(get(root + "/" + versionId).header("satoken", otherReviewer))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(root + "/" + versionId).header("satoken", reviewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(versionId));
        mockMvc.perform(get(inbox).header("satoken", reviewer))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.items[0].kind").value("VERSION_REVIEW"))
                .andExpect(jsonPath("$.data.items[0].detailId").value(versionId));
        var passed = Map.of("CONTENT_CORRECT", true, "FORMAT_READABLE", true, "PURPOSE_MATCH", true);
        mockMvc.perform(post(root + "/" + versionId + "/review")
                        .header("satoken", reviewer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("lockVersion", 1, "approved", true, "reason", "Reviewed", "checks", passed))))
                .andExpect(status().isOk());
        mockMvc.perform(post(root + "/" + versionId + "/license")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("lockVersion", 2, "decision", "VERIFIED", "reason", "Evidence checked"))))
                .andExpect(status().isOk());
        mockMvc.perform(get(inbox + "/unread").header("satoken", reviewer))
                .andExpect(jsonPath("$.data").value(0));
        mockMvc.perform(get(inbox).header("satoken", owner))
                .andExpect(jsonPath("$.data.items[0].kind").value("VERSION_PUBLISH"));
        var scope = new com.contentaiops.platform.domain.asset.PublicationScope(
                "EXTERNAL", "advisors", "LOCAL", "CN", now, now.plusDays(10));
        mockMvc.perform(post(root + "/" + versionId + "/publish")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("lockVersion", 3, "scope", scope))))
                .andExpect(status().isOk());
        // 使用 PostgreSQL 读回的时间边界，避免 Java 纳秒精度和数据库微秒精度差异。
        UUID ws = UUID.fromString(workspaceId);
        UUID recipient = UUID.fromString(
                currentMembership(owner, workspaceId).path("userId").asText());
        indexer.runBatch(1000);
        bodySearch(reviewer, workspaceId, "version source", 0)
                .andExpect(jsonPath("$.data.hits.items[0].file.fileId").value(fileId))
                .andExpect(jsonPath("$.data.hits.items[0].currentVersion").value(1));
        mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/library/text-search")
                        .header("satoken", reviewer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of("keyword", "source", "currentOnly", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hits.items[0].currentVersion").value(1))
                .andExpect(jsonPath("$.data.coverage.searchable").value(1));
        ask(workspaceId, reviewer, "version source", false)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.mode").value("MATCH"))
                .andExpect(jsonPath("$.data.citations[0].versionId").value(versionId))
                .andExpect(jsonPath("$.data.citations[0].fileId").value(fileId))
                .andExpect(jsonPath("$.data.citations[0].versionNumber").value(1))
                .andExpect(jsonPath("$.data.citations[0].quote").value("version source"))
                .andExpect(jsonPath("$.data.citations[0].modelAllowed").value(false))
                .andExpect(jsonPath("$.data.citations[0].objectKey").doesNotExist());
        Map<String, Object> reference =
                Map.of("assetId", assetId, "versionId", versionId, "fileId", fileId, "revision", 1);
        followUp(workspaceId, reviewer, reference)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.citations.length()").value(1))
                .andExpect(jsonPath("$.data.citations[0].quote").value("version source"));
        followUp(workspaceId, otherReviewer, reference)
                .andExpect(jsonPath("$.data.mode").value("NO_ANSWER"));
        for (String field : reference.keySet()) {
            var changed = new java.util.HashMap<>(reference);
            changed.remove(field);
            followUp(workspaceId, owner, changed).andExpect(status().isBadRequest());
            changed.put(field, field.equals("revision") ? 2 : UUID.randomUUID());
            followUp(workspaceId, owner, changed)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.mode").value("NO_ANSWER"))
                    .andExpect(jsonPath("$.data.citations").isEmpty());
        }
        ask(workspaceId, owner, "version source", true)
                .andExpect(jsonPath("$.data.mode").value("FALLBACK"));
        ask(workspaceId, otherReviewer, "version source", false)
                .andExpect(jsonPath("$.data.citations").isEmpty());
        ask(workspaceId, owner, "无关的操作手册", false)
                .andExpect(jsonPath("$.data.mode").value("NO_ANSWER"));
        ask(workspaceId, owner, " ", false).andExpect(status().isBadRequest());
        ask(workspaceId, owner, "字".repeat(129), false).andExpect(status().isBadRequest());
        bodySearch(otherReviewer, workspaceId, "version source", 0)
                .andExpect(jsonPath("$.data.hits.items").isEmpty());
        // 模拟时钟跨过原始声明的右端，使用相同正文索引比对检索、预览和下载三条路径。
        var original = jdbcTemplate.queryForObject(
                "SELECT content::text FROM asset_version WHERE workspace_id=? AND id=?",
                String.class,
                ws,
                UUID.fromString(versionId));
        verifySemanticIndex(ws, owner, otherReviewer, versionId);
        checkAnswerRevocation(ws, owner, versionId);
        followUp(workspaceId, owner, reference)
                .andExpect(jsonPath("$.data.citations").isEmpty());
        ask(workspaceId, owner, "version source", false)
                .andExpect(jsonPath("$.data.citations").isEmpty());
        bodySearch(owner, workspaceId, "version source", 0)
                .andExpect(jsonPath("$.data.hits.items").isEmpty())
                .andExpect(jsonPath("$.data.coverage.searchable").value(0));
        mockMvc.perform(get("/api/v1/workspaces/" + workspaceId + "/assets/" + assetId + "/files/" + fileId
                                + "/preview")
                        .header("satoken", owner))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/workspaces/" + workspaceId + "/files/" + fileId + "/content")
                        .header("satoken", owner))
                .andExpect(status().isForbidden());
        jdbcTemplate.update(
                "UPDATE asset_version SET content=CAST(? AS jsonb) WHERE workspace_id=? AND id=?",
                original,
                ws,
                UUID.fromString(versionId));
        bodySearch(owner, workspaceId, "version source", 0)
                .andExpect(jsonPath("$.data.hits.items[0].file.fileId").value(fileId));
        var expiry = jdbcTemplate.queryForObject(
                "SELECT CAST(publication->>'until' AS timestamptz) FROM asset_version WHERE workspace_id=? AND id=?",
                OffsetDateTime.class,
                ws,
                UUID.fromString(versionId));
        var metadata = new com.contentaiops.platform.application.context.RequestMetadata("expiry", "expiry");
        var all = com.contentaiops.platform.application.port.out.inbox.InboxRepository.Filter.ALL;
        var urgent = com.contentaiops.platform.application.port.out.inbox.InboxRepository.Filter.URGENT;
        var page = new com.contentaiops.platform.application.pagination.PageRequest(0, 10);
        java.util.function.Function<OffsetDateTime, com.contentaiops.platform.application.inbox.InboxService> asOf =
                point -> new com.contentaiops.platform.application.inbox.InboxService(
                        inboxAccess,
                        inboxRepository,
                        inboxAudit,
                        Clock.fixed(point.toInstant(), java.time.ZoneOffset.UTC));
        assertThat(asOf.apply(expiry.minusDays(7).minusSeconds(1)).unread(ws, recipient, metadata))
                .isZero();
        var early = asOf.apply(expiry.minusDays(7));
        var normal = early.list(ws, recipient, all, page, metadata).items().getFirst();
        assertThat(normal.kind().name()).isEqualTo("VERSION_EXPIRY");
        assertThat(normal.urgency().name()).isEqualTo("NORMAL");
        assertThat(early.list(ws, recipient, urgent, page, metadata).items()).isEmpty();
        early.markRead(ws, recipient, List.of(normal.key()), metadata);
        assertThat(early.unread(ws, recipient, metadata)).isZero();
        var soon = asOf.apply(expiry.minusHours(48));
        var imminent = soon.list(ws, recipient, urgent, page, metadata).items().getFirst();
        assertThat(imminent.urgency().name()).isEqualTo("SOON");
        assertThat(imminent.read()).isFalse();
        soon.markRead(ws, recipient, List.of(imminent.key()), metadata);
        assertThat(soon.unread(ws, recipient, metadata)).isZero();
        var expired = asOf.apply(expiry)
                .list(ws, recipient, urgent, page, metadata)
                .items()
                .getFirst();
        var expiring = com.contentaiops.platform.application.port.out.inbox.InboxRepository.Filter.EXPIRING;
        var ended = com.contentaiops.platform.application.port.out.inbox.InboxRepository.Filter.EXPIRED;
        var within48h = com.contentaiops.platform.application.port.out.inbox.InboxRepository.Filter.EXPIRING_SOON;
        assertThat(asOf.apply(expiry.minusHours(48).minusSeconds(1))
                        .list(ws, recipient, within48h, page, metadata)
                        .items())
                .isEmpty();
        assertThat(soon.list(ws, recipient, within48h, page, metadata).items())
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.read()).isTrue();
                    assertThat(row.detailId()).isEqualTo(UUID.fromString(versionId));
                });
        assertThat(asOf.apply(expiry)
                        .list(ws, recipient, within48h, page, metadata)
                        .items())
                .isEmpty();
        assertThat(early.list(ws, recipient, expiring, page, metadata).items()).hasSize(1);
        assertThat(early.list(ws, recipient, ended, page, metadata).items()).isEmpty();
        assertThat(asOf.apply(expiry)
                        .list(ws, recipient, expiring, page, metadata)
                        .items())
                .isEmpty();
        assertThat(asOf.apply(expiry).list(ws, recipient, ended, page, metadata).items())
                .hasSize(1);
        assertThat(expired.urgency().name()).isEqualTo("LATE");
        assertThat(expired.read()).isFalse();
        UUID secondKey = UUID.randomUUID();
        MvcResult second = mockMvc.perform(post(root)
                        .header("satoken", owner)
                        .header("Idempotency-Key", secondKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("content", content, "previousVersionId", versionId))))
                .andExpect(status().isCreated())
                .andReturn();
        String secondId = dataValue(second, "id");
        mockMvc.perform(post(root)
                        .header("satoken", owner)
                        .header("Idempotency-Key", secondKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("content", content, "previousVersionId", versionId))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(secondId));
        mockMvc.perform(post(root + "/" + secondId + "/submit")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("lockVersion", 0, "reviewerId", reviewerId))))
                .andExpect(status().isOk());
        mockMvc.perform(post(root + "/" + secondId + "/review")
                        .header("satoken", reviewer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion", 1, "approved", false, "reason", "Needs revision", "checks", passed))))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets/{assetId}", workspaceId, assetId)
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersionId").value(versionId));
        mockMvc.perform(get(root + "/" + secondId + "/decisions").header("satoken", reviewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].reason").value("Needs revision"));
        revokeDuringOpen(
                workspaceId,
                fileId,
                root + "/" + versionId + "/files/" + fileId + "/content",
                owner,
                403,
                () -> mockMvc.perform(post(root + "/" + versionId + "/withdraw")
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(
                                        Map.of("lockVersion", 4, "reason", "Outdated"))))
                        .andExpect(status().isOk()));
        ask(workspaceId, owner, "version source", false)
                .andExpect(jsonPath("$.data.citations").isEmpty());
        mockMvc.perform(get(root + "/" + versionId + "/files/" + fileId + "/content")
                        .header("satoken", owner))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets/{assetId}", workspaceId, assetId)
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersionId").doesNotExist());
    }

    /** 单位管理不能替换其他空间或已被调动的成员，失败必须保留整批原配置。 */
    @Test
    void unitAssignmentsRequireFreshMemberAndUnitVersionsInThisWorkspace() throws Exception {
        String admin = registerAndLogin("unit-admin");
        String ws = createAdministrativeWorkspace(admin, "单位管理");
        String other = createAdministrativeWorkspace(admin, "其他单位空间");
        String first = registerAndLogin("unit-first");
        String second = registerAndLogin("unit-second");
        String one =
                addMember(admin, ws, first, List.of("CONSUMER")).path("userId").asText();
        String two =
                addMember(admin, ws, second, List.of("VIEWER")).path("userId").asText();
        String root = "/api/v1/workspaces/" + ws + "/units";
        String otherRoot = "/api/v1/workspaces/" + other + "/units";
        mockMvc.perform(get(root).header("satoken", first)).andExpect(status().isForbidden());
        mockMvc.perform(post(root)
                        .header("satoken", second)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"校区\"}"))
                .andExpect(status().isForbidden());
        String id = createUnit(root, admin, "  校区 A  ");
        String next = createUnit(root, admin, "校区 B");
        mockMvc.perform(post(root)
                        .header("satoken", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of("name", "校区 a"))))
                .andExpect(status().isConflict());
        mockMvc.perform(get(root + "?size=1").header("satoken", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasMore").value(true));
        mockMvc.perform(get(otherRoot).header("satoken", admin))
                .andExpect(jsonPath("$.data.items").isEmpty());
        var a = Map.<String, Object>of("userId", one, "lockVersion", 0);
        var b = Map.<String, Object>of("userId", two, "lockVersion", 0);
        changeUnit(otherRoot, id, admin, 0, true, List.of(a)).andExpect(status().isNotFound());
        changeUnit(root, id, first, 0, true, List.of(a)).andExpect(status().isForbidden());
        changeUnit(root, id, admin, 0, true, List.of(a, a)).andExpect(status().isBadRequest());
        changeUnit(root, id, admin, 0, true, List.of(a, Map.of("userId", two, "lockVersion", 1)))
                .andExpect(status().isConflict());
        assertThat(currentMembership(first, ws).path("lockVersion").asLong()).isZero();
        changeUnit(root, id, admin, 0, true, List.of(a, b)).andExpect(status().isOk());
        var assigned = currentMembership(first, ws);
        assertThat(assigned.path("unitId").asText()).isEqualTo(id);
        assertThat(assigned.path("audienceGroups").size()).isZero();
        assertThat(assigned.path("lockVersion").asLong()).isEqualTo(1);
        var fresh = Map.<String, Object>of("userId", one, "lockVersion", 1);
        changeUnit(root, next, admin, 0, true, List.of(fresh)).andExpect(status().isConflict());
        changeUnit(root, next, admin, 0, false, List.of(fresh)).andExpect(status().isConflict());
        editUnit(root, id, admin, 0, "旧校区", false).andExpect(status().isConflict());
        editUnit(root, id, admin, 0, "东校区", true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lockVersion").value(1));
        changeUnit(root, id, admin, 0, false, List.of(fresh)).andExpect(status().isConflict());
        changeUnit(root, id, admin, 1, false, List.of(fresh, Map.of("userId", two, "lockVersion", 1)))
                .andExpect(status().isOk());
        editUnit(root, id, admin, 1, "东校区", false).andExpect(status().isOk());
        changeUnit(root, id, admin, 2, true, List.of(Map.of("userId", one, "lockVersion", 2)))
                .andExpect(status().isConflict());
        editUnit(root, id, admin, 2, "东校区", true).andExpect(status().isOk());
        assertThat(currentMembership(first, ws).path("unitId").asText("")).isEmpty();
        assertThat(currentMembership(first, ws).path("lockVersion").asLong()).isEqualTo(2);
    }

    /** 通过管理员入口新建单位，返回由服务端生成的标识。 */
    private String createUnit(String root, String actor, String name) throws Exception {
        return dataValue(
                mockMvc.perform(post(root)
                                .header("satoken", actor)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsBytes(Map.of("name", name))))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
    }
    /** 用显式版本修改配置。 */
    private org.springframework.test.web.servlet.ResultActions editUnit(
            String root, String id, String actor, long version, String name, boolean enabled) throws Exception {
        return mockMvc.perform(put(root + "/" + id)
                .header("satoken", actor)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(
                        Map.of("name", name, "enabled", enabled, "lockVersion", version))));
    }
    /** 批量成员操作不复用响应中的最新版本。 */
    private org.springframework.test.web.servlet.ResultActions changeUnit(
            String root, String id, String actor, long version, boolean assign, List<Map<String, Object>> members)
            throws Exception {
        return mockMvc.perform(post(root + "/" + id + "/members")
                .header("satoken", actor)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(
                        Map.of("members", members, "assign", assign, "lockVersion", version))));
    }

    @Test
    void planCoverageWorkOrderReturnResubmitAndPublishFormOneTraceableFlow() throws Exception {
        String owner = registerAndLogin("planning-owner");
        String producer = registerAndLogin("planning-producer");
        String reviewer = registerAndLogin("planning-reviewer");
        String workspaceId = createWorkspace(owner, "Planning workflow");
        String producerId = addMember(owner, workspaceId, producer, List.of("PRODUCER"))
                .path("userId")
                .asText();
        String reviewerId = addMember(owner, workspaceId, reviewer, List.of("REVIEWER"))
                .path("userId")
                .asText();
        var now = OffsetDateTime.now(clock);
        String plansRoot = "/api/v1/workspaces/" + workspaceId + "/plans";
        MvcResult planCreated = mockMvc.perform(post(plansRoot)
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title",
                                "期中复习资料准备",
                                "purpose",
                                "EXTERNAL",
                                "audience",
                                "consultants",
                                "channel",
                                "LOCAL",
                                "region",
                                "CN",
                                "timezone",
                                "UTC",
                                "useFrom",
                                now.plusDays(5),
                                "useUntil",
                                now.plusDays(10),
                                "preparationDeadline",
                                now.plusDays(1)))))
                .andExpect(status().isCreated())
                .andReturn();
        String planId = dataValue(planCreated, "id");
        String typesRoot = "/api/v1/workspaces/" + workspaceId + "/content-types";
        String rule =
                """
            {"code":"case","name":"课程案例","revision":0,"enabled":true,
            "fields":[{"name":"教材版次","kind":"TEXT","required":true,"options":[]}],
            "checks":[{"code":"BOOK","label":"核对教材"}]}
            """;
        mockMvc.perform(post(typesRoot)
                        .header("satoken", producer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rule))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(typesRoot)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rule))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revision").value(1));
        mockMvc.perform(post(typesRoot)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rule))
                .andExpect(status().isConflict());
        mockMvc.perform(get(typesRoot).header("satoken", producer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].checks[0].label").value("核对教材"));
        String other = createAdministrativeWorkspace(owner, "独立的资料类型");
        mockMvc.perform(get("/api/v1/workspaces/" + other + "/content-types").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        mockMvc.perform(get("/api/v1/workspaces/" + other + "/content-types").header("satoken", producer))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(plansRoot + "/" + planId + "/requirements")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "stableKey",
                                "case",
                                "title",
                                "期中案例",
                                "typeCode",
                                "case",
                                "matchFields",
                                Map.of("教材版次", "2026-A"),
                                "exclusive",
                                true,
                                "quantity",
                                1,
                                "required",
                                true,
                                "deadlineAt",
                                now.plusDays(3),
                                "acceptanceItems",
                                List.of("CONTENT_CORRECT", "FORMAT_READABLE"),
                                "changeReason",
                                "首次创建"))))
                .andExpect(status().isCreated());
        // 改名后原有需求、后续派单、返工、入库必须保留登记时的审核模板。
        mockMvc.perform(post(typesRoot)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                rule.replace("\"revision\":0", "\"revision\":1").replace("核对教材", "核对新版教材")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revision").value(2));
        mockMvc.perform(get(plansRoot + "/" + planId + "/requirements").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].typeRule.revision").value(1))
                .andExpect(jsonPath("$.data.items[0].acceptanceItems[2]").value("BOOK"));
        MvcResult planAfterRequirement = mockMvc.perform(
                        get(plansRoot + "/" + planId).header("satoken", owner))
                .andExpect(status().isOk())
                .andReturn();
        long planLock = objectMapper
                .readTree(planAfterRequirement.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data")
                .path("lockVersion")
                .asLong();
        mockMvc.perform(post(plansRoot + "/" + planId + "/activate")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("lockVersion", planLock))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        MvcResult coverageResult = mockMvc.perform(post(plansRoot + "/" + planId + "/coverage/recalculate")
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.run.summary.missingQuantity").value(1))
                .andReturn();
        JsonNode gap = objectMapper
                .readTree(coverageResult.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data")
                .path("gaps")
                .get(0);
        String gapId = gap.path("id").asText();
        String requirementRevisionId = gap.path("requirementRevisionId").asText();
        String workOrdersRoot = "/api/v1/workspaces/" + workspaceId + "/work-orders";
        MvcResult orderCreated = mockMvc.perform(post(workOrdersRoot)
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "gapId",
                                gapId,
                                "requirementRevisionId",
                                requirementRevisionId,
                                "path",
                                "CREATE",
                                "title",
                                "补充期中案例",
                                "formatSpec",
                                "PDF，版式清晰",
                                "quantity",
                                1,
                                "assigneeId",
                                producerId,
                                "reviewerId",
                                reviewerId,
                                "dueAt",
                                now.plusDays(2)))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("ASSIGNED"))
                .andReturn();
        JsonNode createdOrder = objectMapper
                .readTree(orderCreated.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
        assertThat(createdOrder.path("businessFields").path("教材版次").asText()).isEqualTo("2026-A");
        assertThat(createdOrder.path("typeRule").path("revision").asInt()).isEqualTo(1);
        String orderId = createdOrder.path("id").asText();
        String stagingAssetId = createdOrder.path("stagingAssetId").asText();
        String inbox = "/api/v1/workspaces/" + workspaceId + "/inbox";
        var pending = mockMvc.perform(get(inbox + "?filter=URGENT&size=1").header("satoken", producer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].kind").value("ORDER_ACCEPT"))
                .andExpect(jsonPath("$.data.items[0].urgency").value("SOON"))
                .andExpect(jsonPath("$.data.items[0].targetId").value(orderId))
                .andReturn();
        String notice = objectMapper
                .readTree(pending.getResponse().getContentAsByteArray())
                .at("/data/items/0/key")
                .asText();
        var receipt = objectMapper.writeValueAsBytes(Map.of("keys", List.of(notice, "unavailable")));
        mockMvc.perform(get("/api/v1/workspaces/" + other + "/inbox").header("satoken", producer))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(inbox + "/read")
                        .header("satoken", reviewer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(receipt))
                .andExpect(status().isOk());
        mockMvc.perform(get(inbox + "/unread").header("satoken", producer))
                .andExpect(jsonPath("$.data").value(1));
        for (int i = 0; i < 2; i++)
            mockMvc.perform(post(inbox + "/read")
                            .header("satoken", producer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(receipt))
                    .andExpect(status().isOk());
        mockMvc.perform(get(inbox + "?filter=UNREAD").header("satoken", producer))
                .andExpect(jsonPath("$.data.items").isEmpty());
        mockMvc.perform(get(inbox).header("satoken", producer))
                .andExpect(jsonPath("$.data.items[0].read").value(true));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM inbox_read WHERE workspace_id=?",
                        Integer.class,
                        UUID.fromString(workspaceId)))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE workspace_id=? AND action='INBOX_READ'",
                        Integer.class,
                        UUID.fromString(workspaceId)))
                .isEqualTo(1);
        mockMvc.perform(post(inbox + "/read")
                        .header("satoken", producer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"keys\":[]}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(workOrdersRoot + "/" + orderId + "/accept")
                        .header("satoken", producer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("lockVersion", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"));
        String fileId = dataValue(
                uploadFile(
                                producer,
                                workspaceId,
                                stagingAssetId,
                                "case-v1.txt",
                                "text/plain",
                                "case v1".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "fileId");
        processing.runBatch(100);
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/exports/business", workspaceId)
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.counts.contentFiles").value(0))
                .andExpect(jsonPath("$.data.fileManifest.length()").value(0))
                .andExpect(jsonPath("$.data.fileManifestComplete").value(true));
        var sourceLicense = new com.contentaiops.platform.domain.asset.SourceLicense(
                "SELF_AUTHORED",
                "Synthetic source",
                "Example team",
                "Created",
                now,
                "Internal source",
                "Synthetic evidence",
                java.util.Set.of("EXTERNAL"),
                java.util.Set.of("consultants"),
                java.util.Set.of("LOCAL"),
                java.util.Set.of("CN"),
                now.minusDays(1),
                now.plusDays(30));
        Map<String, String> evidence = Map.of("CONTENT_CORRECT", "内容已核对", "FORMAT_READABLE", "版式已核对", "BOOK", "符合教材版次");
        MvcResult firstDeliverable = mockMvc.perform(post(workOrdersRoot + "/" + orderId + "/deliverables")
                        .header("satoken", producer)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion",
                                1,
                                "title",
                                "补充期中案例 v1",
                                "fileIds",
                                List.of(fileId),
                                "sourceLicense",
                                sourceLicense,
                                "evidence",
                                evidence,
                                "notes",
                                "初稿"))))
                .andExpect(status().isCreated())
                .andReturn();
        String firstDeliverableId = dataValue(firstDeliverable, "id");
        mockMvc.perform(get(inbox).header("satoken", reviewer))
                .andExpect(jsonPath("$.data.items[0].kind").value("ORDER_REVIEW"));
        mockMvc.perform(get(inbox).header("satoken", producer))
                .andExpect(jsonPath("$.data.items").isEmpty());
        String download = workOrdersRoot + "/" + orderId + "/deliverables/" + firstDeliverableId + "/files/" + fileId
                + "/content";
        mockMvc.perform(get(download).header("satoken", producer))
                .andExpect(status().isOk())
                .andExpect(content().bytes("case v1".getBytes(StandardCharsets.UTF_8)));
        revokeDuringOpen(
                workspaceId,
                fileId,
                download,
                producer,
                409,
                () -> jdbcTemplate.update(
                        "UPDATE file_object SET security_status='SCANNING' WHERE workspace_id=? AND id=?",
                        UUID.fromString(workspaceId),
                        UUID.fromString(fileId)));
        jdbcTemplate.update(
                "UPDATE file_object SET security_status='CLEAN' WHERE workspace_id=? AND id=?",
                UUID.fromString(workspaceId),
                UUID.fromString(fileId));
        mockMvc.perform(post(workOrdersRoot + "/" + orderId + "/deliverables/" + firstDeliverableId + "/review")
                        .header("satoken", reviewer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion",
                                2,
                                "approved",
                                false,
                                "reason",
                                "案例依据不足",
                                "checks",
                                Map.of("CONTENT_CORRECT", "ISSUE", "FORMAT_READABLE", "PASS", "BOOK", "PASS")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approved").value(false));
        mockMvc.perform(get(inbox + "?filter=UNREAD").header("satoken", producer))
                .andExpect(jsonPath("$.data.items[0].kind").value("ORDER_REVISE"));
        mockMvc.perform(get(workOrdersRoot + "/report?period=ALL&focus=REWORK").header("satoken", producer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.firstPass.value").value(0.0))
                .andExpect(jsonPath("$.data.inProgress").value(1))
                .andExpect(jsonPath("$.data.rework.value").value(1.0));
        MvcResult secondDeliverable = mockMvc.perform(post(workOrdersRoot + "/" + orderId + "/deliverables")
                        .header("satoken", producer)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion",
                                3,
                                "title",
                                "补充期中案例 v2",
                                "fileIds",
                                List.of(fileId),
                                "sourceLicense",
                                sourceLicense,
                                "evidence",
                                Map.of("CONTENT_CORRECT", "已补充案例依据", "FORMAT_READABLE", "版式已核对", "BOOK", "符合教材版次"),
                                "notes",
                                "按退回意见修订"))))
                .andExpect(status().isCreated())
                .andReturn();
        String secondDeliverableId = dataValue(secondDeliverable, "id");
        mockMvc.perform(post(workOrdersRoot + "/" + orderId + "/deliverables/" + secondDeliverableId + "/review")
                        .header("satoken", reviewer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion",
                                4,
                                "approved",
                                true,
                                "reason",
                                "逐项复核通过",
                                "checks",
                                Map.of("CONTENT_CORRECT", "PASS", "FORMAT_READABLE", "PASS", "BOOK", "PASS")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approved").value(true));
        MvcResult published = mockMvc.perform(post(workOrdersRoot + "/" + orderId + "/publish")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("lockVersion", 5))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"))
                .andReturn();
        String publishedVersionId = dataValue(published, "publishedVersionId");
        mockMvc.perform(get(workOrdersRoot + "/report?period=ALL&focus=FIRST_REVIEW")
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.firstPass.denominator").value(1))
                .andExpect(jsonPath("$.data.firstPass.numerator").value(0))
                .andExpect(jsonPath("$.data.rework.numerator").value(1))
                .andExpect(jsonPath("$.data.inProgress").value(0))
                .andExpect(jsonPath("$.data.delivery.value").value(100.0))
                .andExpect(jsonPath("$.data.evidence.items[0].firstPassed").value(false));
        // 仅在隔离事务调整合成时间，精确覆盖截止同刻、跨周复审和审核后取消。
        var metricsTx = lifecycleTransactions.getTransaction(null);
        try {
            var wsId = UUID.fromString(workspaceId);
            var orderKey = UUID.fromString(orderId);
            jdbcTemplate.update(
                    "UPDATE work_order SET due_at=(SELECT submitted_at FROM deliverable_version WHERE workspace_id=? AND id=?) WHERE workspace_id=? AND id=?",
                    wsId,
                    UUID.fromString(secondDeliverableId),
                    wsId,
                    orderKey);
            mockMvc.perform(get(workOrdersRoot + "/report?period=ALL&focus=LATE")
                            .header("satoken", owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.delivery.value").value(0.0))
                    .andExpect(jsonPath("$.data.late").value(1))
                    .andExpect(jsonPath("$.data.overdue").value(0))
                    .andExpect(jsonPath("$.data.evidence.items[0].id").value(orderId));
            jdbcTemplate.update(
                    "UPDATE deliverable_review SET created_at=date_trunc('week',now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC' - interval '3 days' WHERE workspace_id=? AND deliverable_id=?",
                    wsId,
                    UUID.fromString(firstDeliverableId));
            mockMvc.perform(get(workOrdersRoot + "/report?period=THIS_WEEK&focus=FIRST_REVIEW")
                            .header("satoken", owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.firstPass.reason").value("NO_SAMPLE"))
                    .andExpect(jsonPath("$.data.evidence.items").isEmpty());
            jdbcTemplate.update(
                    "UPDATE work_order SET status='CANCELLED' WHERE workspace_id=? AND id=?", wsId, orderKey);
            mockMvc.perform(get(workOrdersRoot + "/report?period=LAST_WEEK&focus=REWORK")
                            .header("satoken", owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.firstPass.denominator").value(1))
                    .andExpect(jsonPath("$.data.rework.numerator").value(1))
                    .andExpect(jsonPath("$.data.evidence.items[0].id").value(orderId));
        } finally {
            lifecycleTransactions.rollback(metricsTx);
        }
        mockMvc.perform(get(workOrdersRoot + "/" + orderId).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deliverables.length()").value(2))
                .andExpect(jsonPath("$.data.reviews[0].reason").value("案例依据不足"))
                .andExpect(jsonPath("$.data.order.businessFields['教材版次']").value("2026-A"))
                .andExpect(jsonPath("$.data.order.publishedVersionId").value(publishedVersionId));
        mockMvc.perform(get("/api/v1/workspaces/" + workspaceId + "/assets/" + stagingAssetId + "/versions")
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].content.typeRule.checks[0].label")
                        .value("核对教材"))
                .andExpect(jsonPath("$.data.items[0].content.businessFields['教材版次']")
                        .value("2026-A"));
        mockMvc.perform(get("/api/v1/workspaces/" + workspaceId + "/assets")
                        .param("keyword", "2026-a")
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(stagingAssetId));
        // 已修改的当前类型不能覆盖导出中的版本、需求或制作单快照。
        mockMvc.perform(get("/api/v1/workspaces/" + workspaceId + "/exports/business/details")
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assetVersions[0].type_rule.revision").value(1))
                .andExpect(jsonPath("$.requirements[0].type_rule.revision").value(1))
                .andExpect(jsonPath("$.workOrders[0].type_rule.revision").value(1));
        mockMvc.perform(get(plansRoot + "/" + planId + "/coverage").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.gaps[0].reservedQuantity").value(0))
                .andExpect(jsonPath("$.data.gaps[0].fulfilledQuantity").value(1));

        String consumer = registerAndLogin("distribution-consumer");
        JsonNode consumerMembership = addMember(owner, workspaceId, consumer, List.of("CONSUMER"));
        String consumerId = consumerMembership.path("userId").asText();
        updateMemberAudiences(owner, workspaceId, consumerId, List.of("consultants"), 0)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.audienceGroups[0]").value("consultants"));
        String unitsRoot = "/api/v1/workspaces/" + workspaceId + "/units";
        String campus = createUnit(unitsRoot, owner, "东校区");
        changeUnit(unitsRoot, campus, owner, 0, true, List.of(Map.of("userId", consumerId, "lockVersion", 1)))
                .andExpect(status().isOk());
        String releasesRoot = "/api/v1/workspaces/" + workspaceId + "/releases";
        MvcResult releaseCreated = mockMvc.perform(post(releasesRoot)
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "planId",
                                planId,
                                "title",
                                "期中案例受控发布",
                                "items",
                                List.of(Map.of("assetId", stagingAssetId, "versionId", publishedVersionId)),
                                "openFrom",
                                now.minusMinutes(1),
                                "openUntil",
                                now.plusDays(7),
                                "timezone",
                                "UTC",
                                "note",
                                "发布已审核案例"))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode release = objectMapper
                .readTree(releaseCreated.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
        String releaseId = release.path("id").asText();
        String releaseItemId = release.path("items").get(0).path("id").asText();
        mockMvc.perform(post(releasesRoot + "/" + releaseId + "/lock")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("lockVersion", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("LOCKED"));
        mockMvc.perform(post(releasesRoot + "/" + releaseId + "/receipts")
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "releaseItemId", releaseItemId,
                                "targetIdentity", "consultants-entry",
                                "entryUrl", "https://channel.example/consultants",
                                "evidence", "渠道页面核验截图",
                                "status", "VERIFIED",
                                "note", "人工核验通过"))))
                .andExpect(status().isCreated());
        String unitUrl = "/api/v1/workspaces/" + workspaceId + "/claims/unit-targets?releaseId=" + releaseId;
        mockMvc.perform(get(unitUrl).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.counts").doesNotExist());
        mockMvc.perform(post(releasesRoot + "/" + releaseId + "/open")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("lockVersion", 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OPEN"));
        mockMvc.perform(post(plansRoot + "/" + planId + "/coverage/recalculate")
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.run.summary.readyQuantity").value(1))
                .andExpect(jsonPath("$.data.run.summary.pendingListingQuantity").value(0))
                .andExpect(jsonPath("$.data.run.summary.fullyCovered").value(true));
        MvcResult claimed = mockMvc.perform(post(
                                "/api/v1/workspaces/{workspaceId}/releases/{releaseId}/items/{itemId}/claims",
                                workspaceId,
                                releaseId,
                                releaseItemId)
                        .header("satoken", consumer)
                        .header("Idempotency-Key", UUID.randomUUID()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.downloadable").value(true))
                .andReturn();
        String claimId = dataValue(claimed, "id");
        mockMvc.perform(get(inbox).header("satoken", consumer))
                .andExpect(jsonPath("$.data.items[0].kind").value("CLAIM_CONFIRM"));
        String claimsRoot = "/api/v1/workspaces/" + workspaceId + "/claims";
        String reportUrl = claimsRoot + "/report?releaseId=" + releaseId;
        String targetsUrl = claimsRoot + "/targets?releaseId=" + releaseId;
        String usageUrl = claimsRoot + "/usage?releaseId=" + releaseId;
        mockMvc.perform(get(usageUrl).header("satoken", consumer)).andExpect(status().isForbidden());
        mockMvc.perform(get(usageUrl).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.claimRate.value").value(100.0))
                .andExpect(jsonPath("$.data.useRate.value").value(0.0))
                .andExpect(jsonPath("$.data.downloaded").value(0));
        editUnit(unitsRoot, campus, owner, 0, "新区", true).andExpect(status().isOk());
        changeUnit(unitsRoot, campus, owner, 1, false, List.of(Map.of("userId", consumerId, "lockVersion", 2)))
                .andExpect(status().isOk());
        mockMvc.perform(get(unitUrl).header("satoken", consumer)).andExpect(status().isForbidden());
        for (String filter : List.of("NO_CONFIRMATION", "NOT_ALL_CONFIRMED")) {
            mockMvc.perform(get(unitUrl + "&filter=" + filter).header("satoken", owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.counts.complete").value(1))
                    .andExpect(jsonPath("$.data.units.items[0].name").value("东校区"))
                    .andExpect(jsonPath("$.data.units.items[0].confirmed").value(0));
        }
        for (String filter : List.of("NO_RECIPIENT", "INCOMPLETE")) {
            mockMvc.perform(get(unitUrl + "&filter=" + filter).header("satoken", owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.counts.expected").value(1))
                    .andExpect(jsonPath("$.data.units.items").isEmpty());
        }
        mockMvc.perform(get(unitUrl).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.counts.expected").value(1))
                .andExpect(jsonPath("$.data.counts.unassigned").value(0))
                .andExpect(jsonPath("$.data.counts.complete").value(1))
                .andExpect(jsonPath("$.data.counts.confirmed").value(0))
                .andExpect(jsonPath("$.data.units.items[0].name").value("东校区"));
        mockMvc.perform(get(targetsUrl).header("satoken", consumer)).andExpect(status().isForbidden());
        mockMvc.perform(get(targetsUrl).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expected").value(1))
                .andExpect(jsonPath("$.data.complete").value(1))
                .andExpect(jsonPath("$.data.confirmed").value(0))
                .andExpect(jsonPath("$.data.missing.items").isEmpty());
        mockMvc.perform(get("/api/v1/workspaces/" + workspaceId + "/claim-catalog")
                        .header("satoken", consumer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].myClaims['" + releaseItemId + "']")
                        .value(claimId));
        mockMvc.perform(get(reportUrl).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].claimed").value(1))
                .andExpect(jsonPath("$.data[0].confirmed").value(0));
        mockMvc.perform(get(claimsRoot + "?mine=true").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(0));
        mockMvc.perform(get(claimsRoot + "?confirmed=true").header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(0));
        mockMvc.perform(get(
                                "/api/v1/workspaces/{workspaceId}/claims/{claimId}/files/{fileId}/content",
                                workspaceId,
                                claimId,
                                fileId)
                        .header("satoken", consumer))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/claims/{claimId}/view", workspaceId, claimId)
                        .header("satoken", consumer))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/claims/{claimId}/confirm-use", workspaceId, claimId)
                        .header("satoken", consumer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("note", "已用于顾问培训"))))
                .andExpect(status().isOk());
        // 同一条领取重复确认使用时，名单和统计仍按领取去重。
        mockMvc.perform(post(claimsRoot + "/" + claimId + "/confirm-use")
                        .header("satoken", consumer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("note", "再次用于培训"))))
                .andExpect(status().isOk());
        mockMvc.perform(get(reportUrl).header("satoken", consumer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].releaseItemId").value(releaseItemId))
                .andExpect(jsonPath("$.data[0].claimed").value(1))
                .andExpect(jsonPath("$.data[0].confirmed").value(1))
                .andExpect(jsonPath("$.data[0].invalidated").value(0));
        mockMvc.perform(get(targetsUrl).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.confirmed").value(1));
        mockMvc.perform(get(unitUrl).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.counts.allConfirmed").value(1));
        for (String filter : List.of("NO_CONFIRMATION", "NOT_ALL_CONFIRMED")) {
            mockMvc.perform(get(unitUrl + "&filter=" + filter).header("satoken", owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.counts.allConfirmed").value(1))
                    .andExpect(jsonPath("$.data.units.items").isEmpty());
        }
        mockMvc.perform(get(claimsRoot + "?confirmed=true&mine=true&size=1")
                        .param("keyword", "期中案例")
                        .header("satoken", consumer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(claimId))
                .andExpect(jsonPath("$.data.hasMore").value(false));
        mockMvc.perform(get(usageUrl).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.downloaded").value(1))
                .andExpect(jsonPath("$.data.useRate.value").value(100.0))
                .andExpect(jsonPath("$.data.items[0].confirmed").value(1))
                .andExpect(jsonPath("$.data.items[0].downloaded").value(1));
        MvcResult feedback = mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/feedback")
                        .header("satoken", consumer)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "assetId", stagingAssetId,
                                "versionId", publishedVersionId,
                                "releaseId", releaseId,
                                "claimId", claimId,
                                "scenario", "顾问培训使用",
                                "content", "下一轮需要补充英文版"))))
                .andExpect(status().isCreated())
                .andReturn();
        String feedbackId = objectMapper
                .readTree(feedback.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data")
                .path("feedback")
                .path("id")
                .asText();
        var ownerId = currentMembership(owner, workspaceId).path("userId").asText();
        verifyFeedbackReport(workspaceId, owner, ownerId, consumer, feedbackId);
        MvcResult nextPlan = mockMvc.perform(post(plansRoot)
                        .header("satoken", owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "下一轮补充计划",
                                "purpose", "EXTERNAL",
                                "audience", "consultants",
                                "channel", "LOCAL",
                                "region", "CN",
                                "timezone", "UTC",
                                "useFrom", now.plusDays(20),
                                "useUntil", now.plusDays(30),
                                "preparationDeadline", now.plusDays(15),
                                "ownerId", ownerId))))
                .andExpect(status().isCreated())
                .andReturn();
        String nextPlanId = dataValue(nextPlan, "id");
        mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/feedback/{feedbackId}/actions", workspaceId, feedbackId)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "lockVersion",
                                0,
                                "actionType",
                                "NEXT_ROUND",
                                "summary",
                                "下一轮补充英文版",
                                "planId",
                                nextPlanId,
                                "requirementTitle",
                                "英文案例",
                                "requirementType",
                                "case",
                                "matchFields",
                                Map.of("教材版次", "2027-A"),
                                "quantity",
                                1,
                                "deadlineAt",
                                now.plusDays(18)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.feedback.status").value("ACTIONED"))
                .andExpect(jsonPath("$.data.actions[0].requirementId").isNotEmpty());
        revokeDuringOpen(
                workspaceId,
                fileId,
                claimsRoot + "/" + claimId + "/files/" + fileId + "/content",
                consumer,
                403,
                () -> mockMvc.perform(post(releasesRoot + "/" + releaseId + "/invalidate")
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(
                                        Map.of("lockVersion", 2, "reason", "内容发现需补充授权"))))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.status").value("INVALIDATED"))
                        .andExpect(jsonPath("$.data.dispositions[0].status").value("PENDING_DISPOSITION")));
        mockMvc.perform(get(inbox + "?filter=URGENT").header("satoken", consumer))
                .andExpect(jsonPath("$.data.items[0].kind").value("CLAIM_WITHDRAWN"));
        // 失效前的一次下载是唯一有效证据，被中断的取用不能再登记。
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM claim_access_event WHERE workspace_id=? AND claim_id=? AND event_type='DOWNLOADED'",
                        Integer.class,
                        UUID.fromString(workspaceId),
                        UUID.fromString(claimId)))
                .isOne();
        mockMvc.perform(get(reportUrl).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].confirmed").value(1))
                .andExpect(jsonPath("$.data[0].invalidated").value(1));
        mockMvc.perform(get(claimsRoot + "?confirmed=true&invalidated=true&releaseId=" + releaseId)
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(claimId))
                .andExpect(jsonPath("$.data.items[0].invalidationReason").value("内容发现需补充授权"));
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/claims/{claimId}", workspaceId, claimId)
                        .header("satoken", consumer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INVALIDATED"))
                .andExpect(jsonPath("$.data.downloadable").value(false));
        mockMvc.perform(get(
                                "/api/v1/workspaces/{workspaceId}/claims/{claimId}/files/{fileId}/content",
                                workspaceId,
                                claimId,
                                fileId)
                        .header("satoken", consumer))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/exports/business", workspaceId)
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.counts.releases").value(1))
                .andExpect(jsonPath("$.data.fileManifest[0].sha256").isNotEmpty());
        String second = registerAndLogin("report-second-consumer");
        String secondId = addMember(owner, workspaceId, second, List.of("CONSUMER"))
                .path("userId")
                .asText();
        mockMvc.perform(get(reportUrl).header("satoken", second))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        updateMember(owner, workspaceId, secondId, List.of("CONSUMER"), "DISABLED", 0)
                .andExpect(status().isOk());
        mockMvc.perform(get(reportUrl).header("satoken", second)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/workspaces/" + workspaceId + "/feedback/report")
                        .header("satoken", second))
                .andExpect(status().isForbidden());
    }

    /** 用真实领取反馈与另一提交人的直接反馈对账，覆盖夏令时短日、来源、待办和跨页筛选。 */
    private void verifyFeedbackReport(
            String workspaceId, String owner, String ownerId, String consumer, String feedbackId) throws Exception {
        String root = "/api/v1/workspaces/" + workspaceId + "/feedback";
        mockMvc.perform(get(root + "/report?period=7&source=linked").header("satoken", consumer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.counts.OPEN").value(1))
                .andExpect(jsonPath("$.data.counts.REJECTED").value(0))
                .andExpect(jsonPath("$.data.timezone").value("UTC"));
        var transaction = lifecycleTransactions.getTransaction(null);
        try {
            jdbcTemplate.update(
                    "UPDATE workspace SET timezone = 'America/New_York' WHERE id = ?", UUID.fromString(workspaceId));
            jdbcTemplate.update(
                    "UPDATE feedback SET created_at = '2026-03-08 05:00:00Z' WHERE id = ?",
                    UUID.fromString(feedbackId));
            jdbcTemplate.update(
                    """
                    INSERT INTO feedback (id, workspace_id, asset_id, asset_version_id, scenario, content,
                       reporter_id, status, resolution, request_key, created_at, updated_by, updated_at)
                    SELECT gen_random_uuid(), workspace_id, asset_id, asset_version_id,
                       CASE WHEN n = 1 THEN scenario ELSE scenario || '新版' END, '反馈%_' || n,
                       ?, CASE WHEN n = 2 THEN 'CLOSED' ELSE 'ACTIONED' END, '', gen_random_uuid(),
                       '2026-03-09 03:59:57Z'::timestamptz + n * interval '1 second', updated_by, updated_at
                    FROM feedback CROSS JOIN generate_series(1,3) AS n WHERE id = ?
                    """,
                    UUID.fromString(ownerId), UUID.fromString(feedbackId));
            mockMvc.perform(get(root + "/report?period=0").header("satoken", consumer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.counts.OPEN").value(1))
                    .andExpect(jsonPath("$.data.counts.ACTIONED").value(0))
                    .andExpect(jsonPath("$.data.end").value("2026-03-08"))
                    .andExpect(jsonPath("$.data.scenarios[0].count").value(1));
            mockMvc.perform(get(root + "/report?period=0").header("satoken", owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.days['2026-03-08']").value(3))
                    .andExpect(jsonPath("$.data.days['2026-03-09']").value(1))
                    .andExpect(jsonPath("$.data.counts.ACTIONED").value(2))
                    .andExpect(jsonPath("$.data.closedRate.value").value(25.0))
                    .andExpect(jsonPath("$.data.personal").value(false))
                    .andExpect(jsonPath("$.data.counts.CLOSED").value(1))
                    .andExpect(jsonPath("$.data.scenarios.length()").value(2))
                    .andExpect(jsonPath("$.data.scenarios[0].count").value(2));
            mockMvc.perform(get(root + "/report?period=0&source=direct").header("satoken", owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.counts.OPEN").value(0))
                    .andExpect(jsonPath("$.data.days['2026-03-08']").value(2))
                    .andExpect(jsonPath("$.data.scenarios[0].scenario").value("顾问培训使用新版"));
            String range = "?start=2026-03-08&end=2026-03-08";
            mockMvc.perform(get(root + range).header("satoken", owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items.length()").value(3));
            mockMvc.perform(get(root + range + "&pending=true&size=1").header("satoken", owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.hasMore").value(true));
            mockMvc.perform(get(root + range + "&pending=true&size=1&page=1").header("satoken", owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items.length()").value(1))
                    .andExpect(jsonPath("$.data.hasMore").value(false));
            mockMvc.perform(get(root + range)
                            .param("scenario", "顾问培训使用")
                            .param("keyword", "%_")
                            .header("satoken", owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items.length()").value(1))
                    .andExpect(jsonPath("$.data.items[0].content").value("反馈%_1"));
            mockMvc.perform(get(root + range + "&source=linked").header("satoken", owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items.length()").value(1))
                    .andExpect(jsonPath("$.data.items[0].id").value(feedbackId));
            mockMvc.perform(get(root + range + "&source=direct").header("satoken", consumer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items.length()").value(0));
        } finally {
            lifecycleTransactions.rollback(transaction);
        }
        mockMvc.perform(get(root + "?start=2026-03-09&end=2026-03-08").header("satoken", owner))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(root + "/report?period=2").header("satoken", owner)).andExpect(status().isBadRequest());
        mockMvc.perform(get(root + "/report?source=other").header("satoken", owner))
                .andExpect(status().isBadRequest());
    }

    @Test
    void uploadJobsPrecheckDuplicateConfirmAndAppendVersion() throws Exception {
        String owner = registerAndLogin("upload-owner");
        String workspaceId = createWorkspace(owner, "Upload workflow");
        String batchId = dataValue(
                mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/upload-batches", workspaceId)
                                .header("satoken", owner))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        byte[] guideContent = "复习指南正文".getBytes(StandardCharsets.UTF_8);
        MvcResult uploaded = uploadJob(owner, workspaceId, batchId, "guide.txt", "text/plain", guideContent)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("READY_FOR_CONFIRM"))
                .andExpect(jsonPath("$.data.batchId").value(batchId))
                .andExpect(jsonPath("$.data.mimeType").value("text/plain"))
                .andExpect(jsonPath("$.data.detectedMimeType").value("text/plain"))
                .andExpect(jsonPath("$.data.sha256").isNotEmpty())
                .andExpect(jsonPath("$.data.fileId").isNotEmpty())
                .andReturn();
        String jobId = dataValue(uploaded, "id");
        String fileId = dataValue(uploaded, "fileId");
        processing.runBatch(100);

        MvcResult duplicate = uploadJob(owner, workspaceId, batchId, "guide-copy.txt", "text/plain", guideContent)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("READY_FOR_CONFIRM"))
                .andExpect(jsonPath("$.data.fileId").value(fileId))
                .andExpect(jsonPath("$.data.duplicateFileId").value(fileId))
                .andReturn();
        String duplicateJobId = dataValue(duplicate, "id");

        String confirmUrl = "/api/v1/workspaces/" + workspaceId + "/upload-jobs/" + jobId + "/confirm";
        MvcResult confirmed = mockMvc.perform(post(confirmUrl)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("action", "CREATE_ASSET", "title", "上传复习指南"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IMPORTED"))
                .andExpect(jsonPath("$.data.confirmAction").value("CREATE_ASSET"))
                .andExpect(jsonPath("$.data.resultAssetId").isNotEmpty())
                .andReturn();
        String assetId = dataValue(confirmed, "resultAssetId");
        mockMvc.perform(post(confirmUrl)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("action", "CREATE_ASSET", "title", "上传复习指南"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.resultAssetId").value(assetId));
        mockMvc.perform(post(confirmUrl)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("action", "SKIP"))))
                .andExpect(status().isConflict());

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/upload-jobs/{jobId}", workspaceId, duplicateJobId)
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.duplicateAssets[0].assetId").value(assetId))
                .andExpect(jsonPath("$.data.duplicateAssets[0].title").value("上传复习指南"));
        mockMvc.perform(post(
                                "/api/v1/workspaces/{workspaceId}/upload-jobs/{jobId}/confirm",
                                workspaceId,
                                duplicateJobId)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("action", "SKIP"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));

        byte[] revisedContent = "复习指南第二版".getBytes(StandardCharsets.UTF_8);
        MvcResult revised = uploadJob(owner, workspaceId, "", "guide-v2.txt", "text/plain", revisedContent)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("READY_FOR_CONFIRM"))
                .andReturn();
        String revisedJobId = dataValue(revised, "id");
        String revisedFileId = dataValue(revised, "fileId");
        processing.runBatch(100);
        var now = OffsetDateTime.now(clock);
        var source = new com.contentaiops.platform.domain.asset.SourceLicense(
                "SELF_AUTHORED",
                "Synthetic source",
                "Example team",
                "Created",
                now,
                "Internal source",
                "Synthetic evidence",
                java.util.Set.of("EXTERNAL"),
                java.util.Set.of("advisors"),
                java.util.Set.of("LOCAL"),
                java.util.Set.of("CN"),
                now.minusDays(1),
                now.plusDays(30));
        var content = new com.contentaiops.platform.domain.asset.VersionContent(
                "上传复习指南 v1", "guide", java.util.Set.of(), List.of(UUID.fromString(revisedFileId)), source, null);
        mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/upload-jobs/{jobId}/confirm", workspaceId, revisedJobId)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("action", "APPEND_VERSION", "assetId", assetId, "content", content))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IMPORTED"))
                .andExpect(jsonPath("$.data.confirmAction").value("APPEND_VERSION"))
                .andExpect(jsonPath("$.data.resultVersionId").isNotEmpty());
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets/{assetId}/versions", workspaceId, assetId)
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].content.title").value("上传复习指南 v1"))
                .andExpect(jsonPath("$.data.items[0].status").value("DRAFT"));

        uploadJob(owner, workspaceId, "", "tool.exe", "application/octet-stream", new byte[] {0x4D, 0x5A})
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failureCode").value("UNSUPPORTED_EXTENSION"))
                .andExpect(jsonPath("$.data.failureReason").isNotEmpty());
        MvcResult quarantined = uploadJob(
                        owner,
                        workspaceId,
                        "",
                        "fake.pdf",
                        "application/pdf",
                        "not a pdf".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("QUARANTINED"))
                .andExpect(jsonPath("$.data.failureCode").value("MIME_MISMATCH"))
                .andReturn();
        String quarantinedJobId = dataValue(quarantined, "id");
        mockMvc.perform(post(
                                "/api/v1/workspaces/{workspaceId}/upload-jobs/{jobId}/confirm",
                                workspaceId,
                                quarantinedJobId)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("action", "SKIP"))))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/upload-jobs", workspaceId)
                        .header("satoken", owner)
                        .param("status", "IMPORTED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].status").value("IMPORTED"));
    }

    @Test
    void uploadRetryBatchCancelDetailAndFiltersWork() throws Exception {
        String owner = registerAndLogin("upload-management-owner");
        String workspaceId = createWorkspace(owner, "Upload management workflow");
        String batchId = dataValue(
                mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/upload-batches", workspaceId)
                                .header("satoken", owner))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        MvcResult goodResult = uploadJob(
                        owner,
                        workspaceId,
                        batchId,
                        "good.txt",
                        "text/plain",
                        "good upload content".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode goodJob = dataNode(goodResult);
        String goodJobId = goodJob.path("id").asText();
        String ownerId = goodJob.path("createdBy").asText();
        String badJobId = dataValue(
                uploadJob(owner, workspaceId, batchId, "bad.txt", "text/plain", new byte[0])
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        assertThat(uploadJobStatus(workspaceId, badJobId)).isEqualTo("FAILED");

        MvcResult retriedResult = mockMvc.perform(
                        multipart("/api/v1/workspaces/{workspaceId}/upload-jobs/{jobId}/retry", workspaceId, badJobId)
                                .file(new MockMultipartFile(
                                        "file",
                                        "renamed.txt",
                                        "text/plain",
                                        "fixed retry content".getBytes(StandardCharsets.UTF_8)))
                                .header("satoken", owner))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("READY_FOR_CONFIRM"))
                .andExpect(jsonPath("$.data.originalName").value("renamed.txt"))
                .andExpect(jsonPath("$.data.retryOfJobId").value(badJobId))
                .andReturn();
        String retryJobId = dataValue(retriedResult, "id");
        assertThat(retryJobId).isNotEqualTo(badJobId);
        assertThat(uploadJobStatus(workspaceId, badJobId)).isEqualTo("FAILED");
        mockMvc.perform(multipart("/api/v1/workspaces/{workspaceId}/upload-jobs/{jobId}/retry", workspaceId, badJobId)
                        .file(new MockMultipartFile(
                                "file", "again.txt", "text/plain", "another retry".getBytes(StandardCharsets.UTF_8)))
                        .header("satoken", owner))
                .andExpect(status().isConflict());

        String goodAssetId = dataValue(
                mockMvc.perform(post(
                                        "/api/v1/workspaces/{workspaceId}/upload-jobs/{jobId}/confirm",
                                        workspaceId,
                                        goodJobId)
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(
                                        Map.of("action", "CREATE_ASSET", "title", "Good asset"))))
                        .andExpect(status().isOk())
                        .andReturn(),
                "resultAssetId");
        assertThat(uploadJobStatus(workspaceId, goodJobId)).isEqualTo("IMPORTED");

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/upload-batches/{batchId}", workspaceId, batchId)
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(batchId))
                .andExpect(jsonPath("$.data.totalJobs").value(3))
                .andExpect(jsonPath("$.data.readyCount").value(1))
                .andExpect(jsonPath("$.data.importedCount").value(1))
                .andExpect(jsonPath("$.data.failedCount").value(1))
                .andExpect(jsonPath("$.data.quarantinedCount").value(0))
                .andExpect(jsonPath("$.data.cancelledCount").value(0));

        mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/upload-batches/{batchId}/cancel", workspaceId, batchId)
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalJobs").value(3))
                .andExpect(jsonPath("$.data.cancelledCount").value(2))
                .andExpect(jsonPath("$.data.importedKeptCount").value(1))
                .andExpect(jsonPath("$.data.alreadyCancelledCount").value(0));
        assertThat(uploadJobStatus(workspaceId, goodJobId)).isEqualTo("IMPORTED");
        assertThat(uploadJobStatus(workspaceId, badJobId)).isEqualTo("CANCELLED");
        assertThat(uploadJobStatus(workspaceId, retryJobId)).isEqualTo("CANCELLED");
        assertThat(countRows("asset", workspaceId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM asset WHERE workspace_id = ? AND id = ?",
                        Integer.class,
                        UUID.fromString(workspaceId),
                        UUID.fromString(goodAssetId)))
                .isEqualTo(1);

        mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/upload-batches/{batchId}/cancel", workspaceId, batchId)
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cancelledCount").value(0))
                .andExpect(jsonPath("$.data.importedKeptCount").value(1))
                .andExpect(jsonPath("$.data.alreadyCancelledCount").value(2));
        mockMvc.perform(multipart("/api/v1/workspaces/{workspaceId}/upload-jobs/{jobId}/retry", workspaceId, badJobId)
                        .file(new MockMultipartFile(
                                "file",
                                "again.txt",
                                "text/plain",
                                "cancelled cannot retry".getBytes(StandardCharsets.UTF_8)))
                        .header("satoken", owner))
                .andExpect(status().isConflict());

        MvcResult filtered = mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/upload-jobs", workspaceId)
                        .param("batchId", batchId)
                        .param("status", "CANCELLED")
                        .param("extension", "txt")
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode filteredItems = dataNode(filtered).path("items");
        assertThat(filteredItems.size()).isEqualTo(2);
        assertThat(filteredItems.toString()).contains(badJobId, retryJobId);
        MvcResult failureFiltered = mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/upload-jobs", workspaceId)
                        .param("failureCode", "empty_file")
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode failureItems = dataNode(failureFiltered).path("items");
        assertThat(failureItems.size()).isEqualTo(1);
        assertThat(failureItems.get(0).path("id").asText()).isEqualTo(badJobId);
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/upload-jobs", workspaceId)
                        .param("createdBy", ownerId)
                        .param("createdFrom", "2020-01-01T00:00:00Z")
                        .param("createdTo", "2030-01-01T00:00:00Z")
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(3));
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/upload-jobs", workspaceId)
                        .param("createdFrom", "2030-01-01T00:00:00Z")
                        .param("createdTo", "2020-01-01T00:00:00Z")
                        .header("satoken", owner))
                .andExpect(status().isBadRequest());
    }

    /** 全有效批次从实际上传走到版本建档，默认小样本回归，可按需扩大至千行。 */
    @Test
    void validImportPreservesEachFileAndVersionOnReplay() throws Exception {
        int size = Integer.parseInt(System.getProperty("import.validRows", "5"));
        assertThat(size).isBetween(1, 1000);
        String owner = registerAndLogin("csv-valid");
        String ws = createWorkspace(owner, "全有效批次");
        String root = "/api/v1/workspaces/" + ws;
        String batch = createUploadBatchForTest(owner, root);
        var files = new java.util.ArrayList<String>();
        var csv = new StringBuilder(
                "external_key,title,type_code,file_key,scenario_code,tags,source_label,license_ref,valid_from,valid_to\n");
        for (int i = 0; i < size; i++) {
            String name = "input-" + i + ".txt";
            var uploaded = uploadJob(
                            owner, ws, batch, name, "text/plain", ("独立材料正文" + i).getBytes(StandardCharsets.UTF_8))
                    .andExpect(status().isCreated())
                    .andReturn();
            files.add(dataValue(uploaded, "fileId"));
            csv.append("ITEM-")
                    .append(i)
                    .append(",材料")
                    .append(i)
                    .append(",guide,")
                    .append(name)
                    .append(",internal,培训,自制,LIC-01,2027-04-01,2027-04-30\n");
        }
        assertThat(files).doesNotHaveDuplicates().doesNotContainNull();
        processing.runBatch(size * 2 + 100);
        String url = root + "/import-jobs";
        var file = new MockMultipartFile(
                "file", "valid.csv", "text/csv", csv.toString().getBytes(StandardCharsets.UTF_8));
        var preview = dataNode(mockMvc.perform(
                        multipart(url).file(file).param("batchId", batch).header("satoken", owner))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.totalRows").value(size))
                .andReturn());
        for (int i = 0; i < size; i++) {
            var row = preview.path("rows").path(i);
            assertThat(row.path("fileId").asText()).isEqualTo(files.get(i));
            assertThat(row.path("suggestedResult").asText()).isEqualTo("CREATE_ASSET");
        }
        String confirm = url + "/" + preview.path("id").asText() + "/confirm";
        var assetIds = new java.util.HashSet<UUID>();
        var versionIds = new java.util.HashSet<UUID>();
        JsonNode first = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            var rows = dataNode(mockMvc.perform(post(confirm)
                                    .header("satoken", owner)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"decisions\":[]}"))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.data.createdCount").value(size))
                            .andExpect(jsonPath("$.data.failedCount").value(0))
                            .andExpect(jsonPath("$.data.rows.length()").value(size))
                            .andReturn())
                    .path("rows");
            for (int i = 0; i < size; i++) {
                var row = rows.get(i);
                if (first != null) assertThat(row).as("重放第 %d 行", i + 2).isEqualTo(first.get(i));
                assertThat(row.path("createdAt"))
                        .isEqualTo(preview.path("rows").get(i).path("createdAt"));
                assertThat(row.path("rowNo").asInt()).isEqualTo(i + 2);
                assertThat(row.path("resultFileId").asText()).isEqualTo(files.get(i));
                assertThat(row.path("resultStatus").asText()).isEqualTo("CREATED");
                assetIds.add(UUID.fromString(row.path("resultAssetId").asText()));
                versionIds.add(UUID.fromString(row.path("resultVersionId").asText()));
            }
            first = rows;
        }
        assertThat(assetIds).hasSize(size);
        assertThat(versionIds).hasSize(size);
        // 每份文件只有首次上传事件，关联与重放不再占用中继队列，证据与关联审计仍须逐份保留。
        assertThat(jdbcTemplate.queryForObject(
                        """
                        SELECT count(*) FROM file_object f
                        WHERE f.workspace_id=? AND f.security_status='CLEAN'
                          AND (SELECT count(*) FROM outbox_event e
                            WHERE e.workspace_id=f.workspace_id AND e.aggregate_id=f.id AND e.event_type='FILE_UPLOADED')=1
                          AND (SELECT count(*) FROM file_scan_record s
                            WHERE s.workspace_id=f.workspace_id AND s.file_object_id=f.id AND s.outcome='CLEAN')=1
                          AND (SELECT count(*) FROM audit_event a
                            WHERE a.workspace_id=f.workspace_id AND a.object_id=f.id
                              AND a.action='FILE_UPLOAD' AND a.outcome='SUCCESS')=1
                        """,
                        Integer.class,
                        UUID.fromString(ws)))
                .isEqualTo(size);
        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM asset WHERE workspace_id=?", UUID.class, UUID.fromString(ws)))
                .containsExactlyInAnyOrderElementsOf(assetIds);
        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM asset_version WHERE workspace_id=?", UUID.class, UUID.fromString(ws)))
                .containsExactlyInAnyOrderElementsOf(versionIds);
    }

    /** 覆盖默认千行边界、批次末行、部分失败和重放，所有输入均为容器内合成数据。 */
    @Test
    void thousandRowImportReconcilesLastRowAndRejectsOverflow() throws Exception {
        int samples = Integer.parseInt(System.getProperty("import.samples", "1"));
        assertThat(samples).isBetween(1, 10);
        for (int i = 0; i < samples; i++) verifyThousandRowImport();
    }

    /** 每轮使用独立成员与工作空间，避免上一轮建档影响重复内容判定。 */
    private void verifyThousandRowImport() throws Exception {
        String owner = registerAndLogin("csv-scale-owner");
        String ws = createWorkspace(owner, "导入行数对账");
        String root = "/api/v1/workspaces/" + ws;
        String batch = dataValue(
                mockMvc.perform(post(root + "/upload-batches").header("satoken", owner))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        uploadJob(owner, ws, batch, "ready.txt", "text/plain", "可登记的讲义".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isCreated());
        processing.runBatch(100);
        var csv = new StringBuilder(
                "external_key,title,type_code,file_key,scenario_code,tags,source_label,license_ref,valid_from,valid_to\n");
        for (int n = 1; n <= 1000; n++) {
            csv.append("ROW-")
                    .append(n)
                    .append(",材料")
                    .append(n)
                    .append(",guide,")
                    .append(n == 1000 ? "ready.txt" : "missing-" + n + ".txt")
                    .append(",internal,培训,自制,LIC-01,2027-04-01,2027-04-30\n");
        }
        String url = root + "/import-jobs";
        var overflow = new MockMultipartFile(
                "file",
                "overflow.csv",
                "text/csv",
                (csv + "ROW-1001,多余行,guide,extra.txt,internal,,,,,\n").getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart(url).file(overflow).param("batchId", batch).header("satoken", owner))
                .andExpect(status().isBadRequest());
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM import_job WHERE workspace_id=?", Integer.class, UUID.fromString(ws)))
                .isZero();
        var file = new MockMultipartFile(
                "file", "bulk.csv", "text/csv", csv.toString().getBytes(StandardCharsets.UTF_8));
        MvcResult preview = mockMvc.perform(
                        multipart(url).file(file).param("batchId", batch).header("satoken", owner))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.totalRows").value(1000))
                .andExpect(jsonPath("$.data.rows.length()").value(1000))
                .andExpect(jsonPath("$.data.rows[999].rowNo").value(1001))
                .andExpect(jsonPath("$.data.rows[999].suggestedResult").value("CREATE_ASSET"))
                .andReturn();
        String job = dataValue(preview, "id");
        String confirm = url + "/" + job + "/confirm";
        for (int attempt = 0; attempt < 2; attempt++) {
            MvcResult result = mockMvc.perform(post(confirm)
                            .header("satoken", owner)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"decisions\":[]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.createdCount").value(1))
                    .andExpect(jsonPath("$.data.failedCount").value(999))
                    .andExpect(jsonPath("$.data.rows.length()").value(1000))
                    .andReturn();
            var rows = objectMapper
                    .readTree(result.getResponse().getContentAsByteArray())
                    .path("data")
                    .path("rows");
            for (int i = 0; i < 1000; i++) {
                var row = rows.get(i);
                assertThat(row.path("rowNo").asInt()).isEqualTo(i + 2);
                assertThat(row.path("resultStatus").asText()).isEqualTo(i == 999 ? "CREATED" : "FAILED");
                if (i < 999) assertThat(row.path("resultCode").asText()).isEqualTo("FILE_NOT_FOUND");
            }
        }
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM asset WHERE workspace_id=?", Integer.class, UUID.fromString(ws)))
                .isOne();
    }

    @Test
    void csvImportPreviewsRowsConfirmsReconcilesAndIsIdempotent() throws Exception {
        String owner = registerAndLogin("csv-import-owner");
        String workspaceId = createWorkspace(owner, "CSV import workflow");
        String batchId = dataValue(
                mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/upload-batches", workspaceId)
                                .header("satoken", owner))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        byte[] manualContent = "复习手册第一版正文".getBytes(StandardCharsets.UTF_8);
        MvcResult manualUpload = uploadJob(owner, workspaceId, batchId, "manual.txt", "text/plain", manualContent)
                .andExpect(status().isCreated())
                .andReturn();
        String manualJobId = dataValue(manualUpload, "id");
        processing.runBatch(100);
        MvcResult manualConfirmed = mockMvc.perform(
                        post("/api/v1/workspaces/{workspaceId}/upload-jobs/{jobId}/confirm", workspaceId, manualJobId)
                                .header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(
                                        Map.of("action", "CREATE_ASSET", "title", "已有手册"))))
                .andExpect(status().isOk())
                .andReturn();
        String existingAssetId = dataValue(manualConfirmed, "resultAssetId");
        String duplicateJobId = dataValue(
                uploadJob(owner, workspaceId, batchId, "dup.txt", "text/plain", manualContent)
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        String newJobId = dataValue(
                uploadJob(
                                owner,
                                workspaceId,
                                batchId,
                                "new.txt",
                                "text/plain",
                                "新文件正文".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        String appendJobId = dataValue(
                uploadJob(
                                owner,
                                workspaceId,
                                batchId,
                                "variant.txt",
                                "text/plain",
                                "复习手册第二版正文".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        String pendingJobId = dataValue(
                uploadJob(
                                owner,
                                workspaceId,
                                batchId,
                                "draft.txt",
                                "text/plain",
                                "待补证据草稿正文".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        String skipJobId = dataValue(
                uploadJob(
                                owner,
                                workspaceId,
                                batchId,
                                "skip.txt",
                                "text/plain",
                                "跳过文件正文".getBytes(StandardCharsets.UTF_8))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        processing.runBatch(100);

        String pendingRow =
                String.join(",", "IMP-PENDING", "待补证据草稿", "guide", "draft.txt", "internal", "", "", "", "", "");
        String csv = String.join(
                "\n",
                "external_key,title,type_code,file_key,scenario_code,tags,source_label,license_ref,valid_from,valid_to",
                "IMP-CREATE,CSV新资产,guide,new.txt,internal,\"topic.a;topic.b\",自制,LIC-001,2027-04-01,2027-04-30",
                "IMP-LINK,重复内容,guide,dup.txt,internal,topic.c,自制,LIC-001,2027-04-01,2027-04-30",
                "IMP-APPEND,已有手册,guide,variant.txt,internal,topic.c,自制,LIC-001,2027-04-01,2027-04-30",
                pendingRow,
                "IMP-SKIP,跳过文件,guide,skip.txt,internal,topic.c,自制,LIC-001,2027-04-01,2027-04-30",
                "IMP-404,缺失文件,guide,ghost.txt,internal,topic.c,自制,LIC-001,2027-04-01,2027-04-30");
        MockMultipartFile csvFile =
                new MockMultipartFile("file", "import.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        MvcResult previewResult = mockMvc.perform(multipart("/api/v1/workspaces/{workspaceId}/import-jobs", workspaceId)
                        .file(csvFile)
                        .param("batchId", batchId)
                        .header("satoken", owner))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PREVIEW"))
                .andExpect(jsonPath("$.data.totalRows").value(6))
                .andExpect(jsonPath("$.data.rows.length()").value(6))
                .andReturn();
        JsonNode previewData = objectMapper
                .readTree(previewResult.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
        String importJobId = previewData.path("id").asText();
        String errorsPath = "/api/v1/workspaces/" + workspaceId + "/import-jobs/" + importJobId + "/errors.csv";
        String errorCsv = mockMvc.perform(get(errorsPath).header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(errorCsv)
                .startsWith("\uFEFF原始行号")
                .contains("\"7\",\"IMP-404\"", "FILE_NOT_FOUND", "IMP-PENDING", "PENDING_EVIDENCE")
                .doesNotContain("IMP-CREATE", "IMP-LINK", "IMP-SKIP");
        assertThat(errorCsv.lines().count()).isEqualTo(3);
        String restricted = registerAndLogin("errors-producer");
        addMember(owner, workspaceId, restricted, List.of("PRODUCER"));
        mockMvc.perform(get(errorsPath).header("satoken", restricted)).andExpect(status().isNotFound());
        mockMvc.perform(get(errorsPath.replace(workspaceId, createWorkspace(owner, "另一导入空间")))
                        .header("satoken", owner))
                .andExpect(status().isNotFound());
        JsonNode previewRows = previewData.path("rows");
        assertThat(importRow(previewRows, 2).path("suggestedResult").asText()).isEqualTo("CREATE_ASSET");
        assertThat(importRow(previewRows, 2).path("fileMatched").asBoolean()).isTrue();
        assertThat(importRow(previewRows, 2).path("plannedWrites").toString()).contains("ASSET", "ASSET_VERSION");
        assertThat(importRow(previewRows, 3).path("suggestedResult").asText()).isEqualTo("LINK_EXISTING");
        assertThat(importRow(previewRows, 3).path("suggestedAssetId").asText()).isEqualTo(existingAssetId);
        assertThat(importRow(previewRows, 4).path("suggestedResult").asText()).isEqualTo("APPEND_VERSION");
        assertThat(importRow(previewRows, 4).path("suggestedAssetId").asText()).isEqualTo(existingAssetId);
        assertThat(importRow(previewRows, 5).path("suggestedResult").asText()).isEqualTo("PENDING_EVIDENCE");
        assertThat(importRow(previewRows, 5).path("missingEvidence").toString())
                .contains("source_label", "license_ref", "valid_from", "valid_to");
        assertThat(importRow(previewRows, 6).path("suggestedResult").asText()).isEqualTo("CREATE_ASSET");
        assertThat(importRow(previewRows, 7).path("suggestedResult").asText()).isEqualTo("FAILED");
        assertThat(importRow(previewRows, 7).path("validationCode").asText()).isEqualTo("FILE_NOT_FOUND");
        assertThat(importRow(previewRows, 7).path("rowNo").asInt()).isEqualTo(7);

        String confirmBody =
                objectMapper.writeValueAsString(Map.of("decisions", List.of(Map.of("rowNo", 6, "action", "SKIP"))));
        String confirmUrl = "/api/v1/workspaces/" + workspaceId + "/import-jobs/" + importJobId + "/confirm";
        MvcResult confirmed = mockMvc.perform(post(confirmUrl)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(confirmBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.createdCount").value(1))
                .andExpect(jsonPath("$.data.appendedCount").value(1))
                .andExpect(jsonPath("$.data.linkedCount").value(1))
                .andExpect(jsonPath("$.data.skippedCount").value(1))
                .andExpect(jsonPath("$.data.pendingEvidenceCount").value(1))
                .andExpect(jsonPath("$.data.failedCount").value(1))
                .andReturn();
        JsonNode confirmedData = objectMapper
                .readTree(confirmed.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
        JsonNode confirmedRows = confirmedData.path("rows");
        assertThat(importRow(confirmedRows, 2).path("resultStatus").asText()).isEqualTo("CREATED");
        String createdAssetId =
                importRow(confirmedRows, 2).path("resultAssetId").asText();
        assertThat(createdAssetId).isNotBlank();
        assertThat(importRow(confirmedRows, 2).path("resultVersionId").asText()).isNotBlank();
        assertThat(importRow(confirmedRows, 3).path("resultStatus").asText()).isEqualTo("LINKED");
        assertThat(importRow(confirmedRows, 3).path("resultAssetId").asText()).isEqualTo(existingAssetId);
        assertThat(importRow(confirmedRows, 4).path("resultStatus").asText()).isEqualTo("APPENDED");
        assertThat(importRow(confirmedRows, 4).path("resultAssetId").asText()).isEqualTo(existingAssetId);
        assertThat(importRow(confirmedRows, 4).path("resultVersionId").asText()).isNotBlank();
        assertThat(importRow(confirmedRows, 5).path("resultStatus").asText()).isEqualTo("PENDING_EVIDENCE");
        assertThat(importRow(confirmedRows, 5).path("resultAssetId").asText()).isNotBlank();
        assertThat(importRow(confirmedRows, 6).path("resultStatus").asText()).isEqualTo("SKIPPED");
        assertThat(importRow(confirmedRows, 7).path("resultStatus").asText()).isEqualTo("FAILED");
        assertThat(importRow(confirmedRows, 7).path("resultCode").asText()).isEqualTo("FILE_NOT_FOUND");

        String completedCsv = mockMvc.perform(get(errorsPath).header("satoken", owner))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(completedCsv)
                .contains(importRow(confirmedRows, 5).path("resultAssetId").asText(), "FILE_NOT_FOUND")
                .doesNotContain("IMP-SKIP", "IMP-CREATE");
        assertThat(completedCsv.lines().count()).isEqualTo(3);
        assertThat(uploadJobStatus(workspaceId, manualJobId)).isEqualTo("IMPORTED");
        assertThat(uploadJobStatus(workspaceId, duplicateJobId)).isEqualTo("IMPORTED");
        assertThat(uploadJobStatus(workspaceId, newJobId)).isEqualTo("IMPORTED");
        assertThat(uploadJobStatus(workspaceId, appendJobId)).isEqualTo("IMPORTED");
        assertThat(uploadJobStatus(workspaceId, pendingJobId)).isEqualTo("IMPORTED");
        assertThat(uploadJobStatus(workspaceId, skipJobId)).isEqualTo("CANCELLED");
        assertThat(countRows("asset", workspaceId)).isEqualTo(3);
        assertThat(countRows("asset_version", workspaceId)).isEqualTo(3);

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/assets/{assetId}/versions", workspaceId, existingAssetId)
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].content.title").value("已有手册"))
                .andExpect(jsonPath("$.data.items[0].content.typeCode").value("guide"))
                .andExpect(jsonPath("$.data.items[0].content.tags[0]").value("topic.c"))
                .andExpect(jsonPath("$.data.items[0].content.sourceLicense.sourceName")
                        .value("自制"))
                .andExpect(jsonPath("$.data.items[0].content.sourceLicense.reference")
                        .value("LIC-001"))
                .andExpect(jsonPath("$.data.items[0].status").value("DRAFT"));
        MvcResult createdVersions = mockMvc.perform(
                        get("/api/v1/workspaces/{workspaceId}/assets/{assetId}/versions", workspaceId, createdAssetId)
                                .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].status").value("DRAFT"))
                .andReturn();
        String createdTags = objectMapper
                .readTree(createdVersions.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data")
                .path("items")
                .get(0)
                .path("content")
                .path("tags")
                .toString();
        assertThat(createdTags).contains("topic.a", "topic.b");

        MvcResult repeated = mockMvc.perform(post(confirmUrl)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(confirmBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.createdCount").value(1))
                .andExpect(jsonPath("$.data.failedCount").value(1))
                .andReturn();
        JsonNode repeatedRows = objectMapper
                .readTree(repeated.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data")
                .path("rows");
        assertThat(importRow(repeatedRows, 2).path("resultAssetId").asText()).isEqualTo(createdAssetId);
        assertThat(countRows("asset", workspaceId)).isEqualTo(3);
        assertThat(countRows("asset_version", workspaceId)).isEqualTo(3);
        mockMvc.perform(post(confirmUrl)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("decisions", List.of(Map.of("rowNo", 6, "action", "CREATE_ASSET"))))))
                .andExpect(status().isConflict());

        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/import-jobs", workspaceId)
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(importJobId))
                .andExpect(jsonPath("$.data.items[0].status").value("CONFIRMED"));
        mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/upload-batches", workspaceId)
                        .header("satoken", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(batchId));
    }

    private JsonNode importRow(JsonNode rows, int rowNo) {
        for (JsonNode row : rows) {
            if (row.path("rowNo").asInt() == rowNo) {
                return row;
            }
        }
        throw new AssertionError("导入结果缺少行号 " + rowNo);
    }

    private String uploadJobStatus(String workspaceId, String jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM upload_job WHERE workspace_id = ? AND id = ?",
                String.class,
                UUID.fromString(workspaceId),
                UUID.fromString(jobId));
    }

    private int countRows(String table, String workspaceId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE workspace_id = ?",
                Integer.class,
                UUID.fromString(workspaceId));
        return count == null ? 0 : count;
    }

    /** 团队受众继承、跨空间隔离、源目录校验、标签与个人标记不能扩大可见范围。 */
    @Test
    void teamLibraryRespectsAudienceAndContentScope() throws Exception {
        String owner = registerAndLogin("library-owner");
        String reader = registerAndLogin("library-read");
        String producer = registerAndLogin("library-maker");
        String ws = createWorkspace(owner, "团队内容");
        String readerId =
                addMember(owner, ws, reader, List.of("VIEWER")).path("userId").asText();
        addMember(owner, ws, producer, List.of("PRODUCER"));
        String root = "/api/v1/workspaces/" + ws;
        String lib = root + "/library";
        String f = lib + "/folders";
        String a = createAsset(owner, ws, "课程大纲");
        String b = createAsset(producer, ws, "讲师介绍");
        String foreign = createAsset(owner, createWorkspace(owner, "隔离"), "外部内容");
        String parent = dataValue(
                mockMvc.perform(post(f).header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("name", "讲义", "audience", "教研组"))))
                        .andExpect(status().isOk())
                        .andReturn(),
                "id");
        String child = dataValue(
                mockMvc.perform(post(f).header("satoken", owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("name", "秋季", "parentId", parent))))
                        .andExpect(status().isOk())
                        .andReturn(),
                "id");
        mockMvc.perform(post(f).header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "三级", "parentId", child))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(f).header("satoken", reader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "无权"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(f).header("satoken", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        mockMvc.perform(get(root + "/assets").header("satoken", reader).param("teamFolderId", child))
                .andExpect(status().isNotFound());
        mockMvc.perform(put(lib + "/placement")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("folderId", child, "assetIds", List.of(a, foreign), "remove", false))))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(root + "/assets").header("satoken", owner).param("teamFolderId", parent))
                .andExpect(jsonPath("$.data.items").isEmpty());
        mockMvc.perform(put(lib + "/placement")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("folderId", child, "assetIds", List.of(a, b), "remove", false))))
                .andExpect(status().isNoContent());
        mockMvc.perform(put(lib + "/placement")
                        .header("satoken", producer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("assetIds", List.of(b), "remove", true))))
                .andExpect(status().isNotFound());
        updateMemberAudiences(owner, ws, readerId, List.of("教研组"), 0).andExpect(status().isOk());
        mockMvc.perform(get(f).header("satoken", reader))
                .andExpect(jsonPath("$.data.length()").value(2));
        mockMvc.perform(get(root + "/assets").header("satoken", reader).param("teamFolderId", parent))
                .andExpect(jsonPath("$.data.items.length()").value(2));
        mockMvc.perform(put(lib + "/labels")
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("label", "A%_秋季", "assetIds", List.of(a, b), "remove", false))))
                .andExpect(status().isNoContent());
        mockMvc.perform(get(root + "/assets").header("satoken", producer).param("keyword", "a%_"))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(b));
        mockMvc.perform(put(lib + "/favorites/" + a).param("favorite", "true").header("satoken", reader))
                .andExpect(status().isNoContent());
        mockMvc.perform(post(lib + "/visits/" + b).header("satoken", reader)).andExpect(status().isNoContent());
        mockMvc.perform(post(lib + "/visits/" + a).header("satoken", reader)).andExpect(status().isNoContent());
        mockMvc.perform(get(lib + "/marks").header("satoken", reader).param("assetIds", a))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].favorite").value(true))
                .andExpect(jsonPath("$.data[0].label").value("A%_秋季"));
        mockMvc.perform(get(root + "/assets").header("satoken", reader).param("view", "RECENT"))
                .andExpect(jsonPath("$.data.items[0].id").value(a));
        mockMvc.perform(get(root + "/assets")
                        .header("satoken", reader)
                        .param("view", "FAVORITES")
                        .param("label", "A%_秋季"))
                .andExpect(jsonPath("$.data.items.length()").value(1));
        mockMvc.perform(get(root + "/assets").header("satoken", owner).param("view", "FAVORITES"))
                .andExpect(jsonPath("$.data.items").isEmpty());
        mockMvc.perform(get(lib + "/marks").header("satoken", producer).param("assetIds", a))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete(f + "/" + parent).param("lockVersion", "0").header("satoken", owner))
                .andExpect(status().isConflict());
        mockMvc.perform(delete(f + "/" + child).param("lockVersion", "0").header("satoken", owner))
                .andExpect(status().isNoContent());
        mockMvc.perform(get(root + "/assets").header("satoken", owner))
                .andExpect(jsonPath("$.data.items.length()").value(2));
    }

    /** 文件检索与标题授权分开，即使可读资产也不能通过条件猜测他人文件名。 */
    @Test
    void searchesOnlyReadableAttachments() throws Exception {
        String owner = registerAndLogin("findfile-owner");
        String author = registerAndLogin("findfile-maker");
        String ws = createWorkspace(owner, "附件检索");
        addMember(owner, ws, author, List.of("PRODUCER"));
        String id = createAsset(author, ws, "教学");
        String path = "/api/v1/workspaces/" + ws + "/assets";
        uploadFile(owner, ws, id, "Private_01.txt", "text/plain", "课程".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isCreated());
        mockMvc.perform(get(path)
                        .header("satoken", owner)
                        .param("keyword", "private_")
                        .param("extension", "TXT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(id));
        mockMvc.perform(get(path).header("satoken", author).param("keyword", "教学"))
                .andExpect(jsonPath("$.data.items.length()").value(1));
        mockMvc.perform(get(path).header("satoken", author).param("keyword", "private_"))
                .andExpect(jsonPath("$.data.items").isEmpty());
        mockMvc.perform(get(path).header("satoken", author).param("extension", "txt"))
                .andExpect(jsonPath("$.data.items").isEmpty());
        uploadFile(author, ws, id, "Visible.txt", "text/plain", "自主".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isCreated());
        mockMvc.perform(get(path)
                        .header("satoken", author)
                        .param("extension", "txt")
                        .param("keyword", "visible"))
                .andExpect(jsonPath("$.data.items.length()").value(1));
        // 同一资产的其他扩展名或不可见附件不能代替匹配文件，多份符合的附件也只返回一行。
        uploadFile(author, ws, id, "Visible-two.txt", "text/plain", "第二份".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isCreated());
        uploadFile(author, ws, id, "Notes.md", "text/markdown", "笔记".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isCreated());
        for (String term : List.of("教学", "visible")) {
            mockMvc.perform(get(path)
                            .header("satoken", author)
                            .param("extension", "txt")
                            .param("keyword", term))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items.length()").value(1))
                    .andExpect(jsonPath("$.data.items[0].id").value(id));
        }
        for (String term : List.of("private_", "notes")) {
            mockMvc.perform(get(path)
                            .header("satoken", author)
                            .param("extension", "txt")
                            .param("keyword", term))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items").isEmpty());
        }
    }

    /** 即使空间可读，个人目录也不在成员间共享。范围收窄后目录不能恢复内容访问权。 */
    @Test
    void personalFoldersRespectVisibilityAndKeepSharedAssets() throws Exception {
        String owner = registerAndLogin("folder-admin");
        String reader = registerAndLogin("folder-viewer");
        String ws = createWorkspace(owner, "个人整理");
        String other = createWorkspace(owner, "另一目录");
        String root = "/api/v1/workspaces/" + ws;
        String folders = root + "/asset-folders";
        String otherRoot = "/api/v1/workspaces/" + other;
        String userId =
                addMember(owner, ws, reader, List.of("VIEWER")).path("userId").asText();
        String a = createAsset(owner, ws, "文件 B");
        String b = createAsset(owner, ws, "文件 A");
        String foreign = createAsset(owner, other, "外部");
        var created = mockMvc.perform(post(folders)
                        .header("satoken", reader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"  Team  \"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.name").value("Team"))
                .andReturn();
        String id = dataValue(created, "id");
        mockMvc.perform(post(folders)
                        .header("satoken", reader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"TEAM\"}"))
                .andExpect(status().isConflict());
        mockMvc.perform(get(folders).header("satoken", owner))
                .andExpect(jsonPath("$.data").isEmpty());
        mockMvc.perform(get(root + "/assets").header("satoken", owner).param("folderId", id))
                .andExpect(status().isNotFound());
        String payload =
                objectMapper.writeValueAsString(Map.of("assetIds", List.of(a, b), "folderId", id, "unfiled", false));
        moveFolderItems(folders, owner, payload).andExpect(status().isNotFound());
        moveFolderItems(otherRoot + "/asset-folders", owner, payload).andExpect(status().isNotFound());
        moveFolderItems(folders, reader, payload.replace(b, foreign)).andExpect(status().isNotFound());
        moveFolderItems(folders, reader, payload.replace(b, a)).andExpect(status().isBadRequest());
        mockMvc.perform(get(root + "/assets").header("satoken", reader).param("folderId", id))
                .andExpect(jsonPath("$.data.items").isEmpty());
        moveFolderItems(folders, reader, payload).andExpect(status().isNoContent());
        moveFolderItems(folders, reader, payload).andExpect(status().isNoContent());
        mockMvc.perform(get(root + "/assets")
                        .header("satoken", reader)
                        .param("folderId", id)
                        .param("title", "文件")
                        .param("sort", "TITLE")
                        .param("publication", "PENDING")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(b))
                .andExpect(jsonPath("$.data.hasMore").value(true));
        mockMvc.perform(get(root + "/assets").header("satoken", reader).param("unfiled", "true"))
                .andExpect(jsonPath("$.data.items").isEmpty());
        mockMvc.perform(get(root + "/assets").header("satoken", reader).param("mine", "true"))
                .andExpect(jsonPath("$.data.items").isEmpty());
        mockMvc.perform(get(root + "/assets")
                        .header("satoken", owner)
                        .param("mine", "true")
                        .param("unfiled", "true"))
                .andExpect(jsonPath("$.data.items.length()").value(2));
        mockMvc.perform(get(root + "/assets")
                        .header("satoken", reader)
                        .param("folderId", id)
                        .param("unfiled", "true"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put(folders + "/" + id)
                        .header("satoken", reader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"参考手册\",\"lockVersion\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lockVersion").value(1));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                                folders + "/" + id + "?lockVersion=0")
                        .header("satoken", reader))
                .andExpect(status().isConflict());
        String remove = objectMapper.writeValueAsString(Map.of("assetIds", List.of(a), "unfiled", true));
        moveFolderItems(folders, reader, remove).andExpect(status().isNoContent());
        mockMvc.perform(get(root + "/assets").header("satoken", reader).param("unfiled", "true"))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(a));
        updateMember(owner, ws, userId, List.of("PRODUCER"), "ACTIVE", 0).andExpect(status().isOk());
        mockMvc.perform(get(root + "/assets").header("satoken", reader).param("folderId", id))
                .andExpect(jsonPath("$.data.items").isEmpty());
        moveFolderItems(folders, reader, payload).andExpect(status().isNotFound());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                                folders + "/" + id + "?lockVersion=1")
                        .header("satoken", reader))
                .andExpect(status().isNoContent());
        updateMember(owner, ws, userId, List.of("VIEWER"), "ACTIVE", 1).andExpect(status().isOk());
        mockMvc.perform(get(root + "/assets").header("satoken", reader).param("unfiled", "true"))
                .andExpect(jsonPath("$.data.items.length()").value(2));
        updateMember(owner, ws, userId, List.of("CONSUMER"), "ACTIVE", 2).andExpect(status().isOk());
        mockMvc.perform(get(folders).header("satoken", reader)).andExpect(status().isForbidden());
        moveFolderItems(folders, reader, remove).andExpect(status().isForbidden());
    }

    /** 通过真实接口调整目录，保留异常状态码供各场景验证。 */
    private org.springframework.test.web.servlet.ResultActions moveFolderItems(
            String folders, String token, String payload) throws Exception {
        return mockMvc.perform(put(folders + "/items")
                .header("satoken", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload));
    }

    /** 批量受众调整按空间和成员版本校验，拒绝部分成功，计划人员只能获得名称。 */
    @Test
    void batchAudienceMembershipChangesAreAtomicAndScoped() throws Exception {
        String owner = registerAndLogin("group-manager");
        String planner = registerAndLogin("group-planner");
        String consumer = registerAndLogin("group-reader");
        String ws = createWorkspace(owner, "团队分组");
        String other = createWorkspace(owner, "另一空间");
        String root = "/api/v1/workspaces/" + ws + "/audience-groups";
        String otherRoot = "/api/v1/workspaces/" + other + "/audience-groups";
        String first = addMember(owner, ws, consumer, List.of("CONSUMER"))
                .path("userId")
                .asText();
        String second = addMember(owner, ws, planner, List.of("OPERATOR"))
                .path("userId")
                .asText();
        addMember(owner, other, planner, List.of("OPERATOR"));
        updateMemberAudiences(owner, ws, second, List.of("已有组"), 0).andExpect(status().isOk());
        String body =
                """
          {"audience":" East_1 ","action":"ADD","members":[{"userId":"%s","lockVersion":0},{"userId":"%s","lockVersion":1}]}
          """
                        .formatted(first, second);
        changeGroup(root, planner, body).andExpect(status().isForbidden());
        changeGroup(otherRoot, owner, body).andExpect(status().isNotFound());
        changeGroup(root, owner, body.replace(second, first)).andExpect(status().isBadRequest());
        changeGroup(root, owner, body.replace("East_1", "a,b")).andExpect(status().isBadRequest());
        changeGroup(root, owner, body.replace(":1}", ":0}")).andExpect(status().isConflict());
        assertThat(currentMembership(consumer, ws).path("lockVersion").asLong()).isZero();
        assertThat(currentMembership(consumer, ws).path("audienceGroups").size())
                .isZero();
        changeGroup(root, owner, body).andExpect(status().isNoContent());
        assertThat(currentMembership(consumer, ws).path("audienceGroups").get(0).asText())
                .isEqualTo("East_1");
        assertThat(currentMembership(planner, ws).path("audienceGroups").size()).isEqualTo(2);
        mockMvc.perform(get(root).header("satoken", consumer)).andExpect(status().isForbidden());
        mockMvc.perform(get(root).param("query", "east_").header("satoken", planner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0]").value("East_1"));
        mockMvc.perform(get(otherRoot).header("satoken", planner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        String latest = body.replace(":1}", ":2}").replace(":0}", ":1}");
        changeGroup(root, owner, latest).andExpect(status().isNoContent());
        assertThat(currentMembership(planner, ws).path("lockVersion").asLong()).isEqualTo(2);
        changeGroup(root, owner, latest.replace("ADD", "REMOVE")).andExpect(status().isNoContent());
        assertThat(currentMembership(consumer, ws).path("audienceGroups").size())
                .isZero();
        assertThat(currentMembership(planner, ws).path("audienceGroups").get(0).asText())
                .isEqualTo("已有组");
        assertThat(currentMembership(planner, ws).path("lockVersion").asLong()).isEqualTo(3);
        updateMemberAudiences(
                        owner,
                        ws,
                        second,
                        java.util.stream.IntStream.range(0, 100)
                                .mapToObj(i -> "第" + i + "组")
                                .toList(),
                        3)
                .andExpect(status().isOk());
        changeGroup(root, owner, body.replace(":0}", ":2}").replace(":1}", ":4}"))
                .andExpect(status().isBadRequest());
        assertThat(currentMembership(consumer, ws).path("audienceGroups").size())
                .isZero();
    }

    /** 通过实际 HTTP 入口提交批次，复用会话与异常映射。 */
    private org.springframework.test.web.servlet.ResultActions changeGroup(String root, String token, String body)
            throws Exception {
        return mockMvc.perform(put(root + "/members")
                .header("satoken", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /** 预览只读，角色按模板子集复制，示例草稿归本人且不会污染其他空间。 */
    @Test
    void createsWorkspaceFromTrustedTemplate() throws Exception {
        String token = registerAndLogin("template-owner");
        String root = "/api/v1/workspaces";
        mockMvc.perform(get(root + "/templates")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(root + "/templates").header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.data[?(@.code == 'EDUCATION')].name").value(org.hamcrest.Matchers.hasItem("教育培训")));
        MvcResult created = mockMvc.perform(
                        post(root)
                                .header("satoken", token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                {"name":"春季课程","timezone":"Asia/Shanghai","mode":"TEAM","templateCode":"EDUCATION",
                "enabledFeatures":["PLANNING","WORK_ORDERS"],"templateRoles":["OPERATOR","PRODUCER"],
                "joinAsProducer":true,"includeSamples":true}
                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.enabledFeatures.length()").value(2))
                .andExpect(jsonPath("$.data.lockVersion").value(0))
                .andReturn();
        String id = dataValue(created, "id");
        mockMvc.perform(get(root + "/" + id + "/library/folders").header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.name == '课程讲义')].name").value(org.hamcrest.Matchers.hasItem("课程讲义")));
        mockMvc.perform(get(root).header("satoken", token))
                .andExpect(jsonPath("$.data.items[0].templateCode").value("EDUCATION"));
        assertThat(currentMembership(token, id).path("roles").toString())
                .contains("OWNER", "PRODUCER")
                .doesNotContain("R_");
        MvcResult result = mockMvc.perform(get(root + "/" + id + "/roles").header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.customRoles.length()").value(2))
                .andReturn();
        String roles = objectMapper
                .readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data")
                .path("customRoles")
                .toString();
        assertThat(roles)
                .contains("教研负责人", "课程制作人", "RELATED", "WORKSPACE", "PLAN_MANAGE")
                .doesNotContain("WORKSPACE_MANAGE_MEMBERS", "EXPORT_DATA", "审核老师");
        mockMvc.perform(get(root + "/" + id + "/assets").header("satoken", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].title").value(org.hamcrest.Matchers.startsWith("[示例] ")))
                .andExpect(jsonPath("$.data.items[0].status").value("DRAFT"));
        MvcResult second = mockMvc.perform(
                        post(root)
                                .header("satoken", token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                {"name":"另一个团队","timezone":"UTC","templateCode":"RETAIL","mode":"TEAM","joinAsProducer":true}
                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.enabledFeatures.length()").value(3))
                .andReturn();
        String other = dataValue(second, "id");
        mockMvc.perform(get(root + "/" + other + "/assets").header("satoken", token))
                .andExpect(jsonPath("$.data.items.length()").value(0));
        mockMvc.perform(get(root + "/" + other + "/roles").header("satoken", token))
                .andExpect(jsonPath("$.data.customRoles.length()").value(5));
    }

    /** 未知场景、越权的角色或示例和缺失前置模块必须整体拒绝。 */
    @Test
    void rejectsInvalidTemplateWithoutPartialWorkspace() throws Exception {
        String token = registerAndLogin("template-invalid");
        String root = "/api/v1/workspaces";
        for (var option : List.of(
                Map.of("templateCode", "UNKNOWN"),
                Map.of("templateCode", "EDUCATION", "templateRoles", List.of("OWNER")),
                Map.of("templateCode", "MEDIA", "templateRoles", List.of("CONSUMER")),
                Map.of("templateCode", "RETAIL", "includeSamples", true),
                Map.of("enabledFeatures", List.of("DISTRIBUTION")),
                Map.of("templateRoles", List.of("PRODUCER")))) {
            var payload = new java.util.HashMap<String, Object>(option);
            payload.put("name", "无效场景");
            payload.put("timezone", "UTC");
            mockMvc.perform(post(root)
                            .header("satoken", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(payload)))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(get(root).header("satoken", token))
                .andExpect(jsonPath("$.data.items.length()").value(0));
    }

    private JsonNode currentMembership(String token, String workspaceId) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/workspaces/{workspaceId}/members/me", workspaceId)
                        .header("satoken", token))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper
                .readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
    }

    private JsonNode addMember(String owner, String workspaceId, String memberToken, List<String> roles)
            throws Exception {
        MvcResult user = mockMvc.perform(get("/api/v1/auth/me").header("satoken", memberToken))
                .andExpect(status().isOk())
                .andReturn();
        String username = dataValue(user, "username");
        MvcResult result = mockMvc.perform(post("/api/v1/workspaces/{workspaceId}/members", workspaceId)
                        .header("satoken", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", username, "roles", roles))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper
                .readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
    }

    private org.springframework.test.web.servlet.ResultActions updateMember(
            String token, String workspaceId, String userId, List<String> roles, String status, long lockVersion)
            throws Exception {
        return mockMvc.perform(put("/api/v1/workspaces/{workspaceId}/members/{userId}", workspaceId, userId)
                .header("satoken", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of("roles", roles, "status", status, "lockVersion", lockVersion))));
    }

    private org.springframework.test.web.servlet.ResultActions updateMemberAudiences(
            String token, String workspaceId, String userId, List<String> audienceGroups, long lockVersion)
            throws Exception {
        return mockMvc.perform(put("/api/v1/workspaces/{workspaceId}/members/{userId}/audiences", workspaceId, userId)
                .header("satoken", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        Map.of("audienceGroups", audienceGroups, "lockVersion", lockVersion))));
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
        String workspaceId = createAdministrativeWorkspace(token, name);
        String userId = currentMembership(token, workspaceId).path("userId").asText();
        updateMember(token, workspaceId, userId, List.of("OWNER", "OPERATOR", "PUBLISHER"), "ACTIVE", 0)
                .andExpect(status().isOk());
        return workspaceId;
    }

    private String createAdministrativeWorkspace(String token, String name) throws Exception {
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
