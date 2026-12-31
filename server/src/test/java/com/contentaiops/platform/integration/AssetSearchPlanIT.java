package com.contentaiops.platform.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.contentaiops.platform.application.port.out.asset.AssetListFilter;
import com.contentaiops.platform.infrastructure.mapper.AssetMapper;
import com.contentaiops.platform.infrastructure.persistence.typehandler.UuidTypeHandler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.Configuration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

/** 仅在新建的测试容器内生成合成目录，直接采集生产 Mapper 的 PostgreSQL 执行计划。 */
class AssetSearchPlanIT {
    /** 内容库每页十二项，额外一项用于判断下一页。 */
    private static final int FETCH_SIZE = 13;
    /** 合成空间，与干扰样本的空间分开。 */
    private static final UUID SPACE = UUID.randomUUID();
    /** 受限成员拥有偶数编号资产及部分奇数编号附件。 */
    private static final UUID ACTOR = UUID.randomUUID();
    /** 另一名创建者不会参与当前查询。 */
    private static final UUID OTHER = UUID.randomUUID();

    /**
     * 用独立的编号规则计算期望结果，不从实际查询反推可见范围。
     * @param name 计划文件名
     * @param keyword 跨字段字面关键词
     * @param files 是否可以检索文件名
     * @param restricted 是否限定个人资产和本人附件
     * @param combined 是否叠加精确标签、扩展名和草稿条件
     * @param offset 已跳过的匹配行数
     * @param matches 合成数据的匹配规则
     */
    private record Scenario(
            String name,
            String keyword,
            boolean files,
            boolean restricted,
            boolean combined,
            int offset,
            IntPredicate matches) {}

    /** 同一批样本分别覆盖空条件深页、中文、字面特殊字符、文件权限和多条件交集。 */
    private static List<Scenario> scenarios(int size) {
        return List.of(
                new Scenario("first", "", true, false, false, 0, n -> true),
                new Scenario("deep", "", true, false, false, size * 9 / 10, n -> true),
                new Scenario("literal", "专题%_", true, false, false, 0, n -> n % 101 == 0),
                new Scenario("label", "培训", true, false, false, size / 5, n -> n % 4 == 0),
                new Scenario("filename", "讲义", true, false, false, size / 10, n -> n % 5 == 0),
                new Scenario("no-files", "讲义", false, false, false, 0, n -> false),
                new Scenario("restricted", "资料", true, true, false, size / 3, n -> n % 2 == 0 || n % 15 == 0),
                new Scenario("combined", "讲义", true, true, true, size / 100, n -> n % 60 == 0),
                new Scenario("combined-title", "资料", true, true, true, 0, n -> n % 60 == 0),
                new Scenario("combined-label", "培训", true, true, true, 0, n -> n % 60 == 0),
                new Scenario("combined-empty", "不存在", true, true, true, 0, n -> false),
                new Scenario("combined-wide", "讲义", true, false, true, size / 50, n -> n % 20 == 0),
                new Scenario("extension", "", true, true, true, 0, n -> n % 60 == 0));
    }

    /** 迁移真实表结构，先测一万，再将同一空间扩充至十万。失败时保留已采集的计划供分析。 */
    @Test
    void verifySearchPlans() throws Exception {
        int samples = Integer.parseInt(System.getProperty("search.samples", "1"));
        assertThat(samples).isBetween(1, 100);
        var configuration = new Configuration();
        configuration.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        configuration.addMapper(AssetMapper.class);
        var search = configuration.getMappedStatement(AssetMapper.class.getName() + ".search");
        // 基线仅影响新建的临时容器，普通集成回归始终使用当前全部迁移。
        boolean baseline = Boolean.getBoolean("search.baseline");
        Path output = Files.createDirectories(Path.of("target", "asset-search-plans", baseline ? "v28" : "current"));
        try (var postgres = new PostgreSQLContainer<>("postgres:16-alpine")) {
            postgres.start();
            var migrations = Flyway.configure()
                    .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            if (baseline) migrations.target("28");
            migrations.load().migrate();
            try (var db = DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
                execute(db, "SET statement_timeout = '30s'");
                execute(db, "INSERT INTO workspace(id, name) VALUES (?, '检索样本'), (?, '隔离样本')", SPACE, OTHER);
                execute(
                        db,
                        "INSERT INTO asset(workspace_id, title, created_by) VALUES (?, '资料专题%_讲义培训', ?)",
                        OTHER,
                        ACTOR.toString());
                int previous = 0;
                for (int size : List.of(10_000, 100_000)) {
                    seed(db, previous + 1, size);
                    previous = size;
                    for (var scenario : scenarios(size)) {
                        measure(db, search, scenario, size, samples, output);
                    }
                }
            }
        }
    }

    /** 固定编号和时间使分页顺序可独立校验，部分资产由其他人创建但附件归本人。 */
    private static void seed(Connection db, int first, int last) throws SQLException {
        execute(
                db,
                """
                INSERT INTO asset (id, workspace_id, title, created_by, created_at)
                SELECT lpad(to_hex(n), 32, '0')::uuid, ?,
                       CASE WHEN n % 101 = 0 THEN '资料专题%_' ELSE '资料专题普通' END || n,
                       CASE WHEN n % 2 = 0 THEN ? ELSE ? END,
                       '2026-01-01 00:00:00Z'::timestamptz + n * interval '1 second'
                FROM generate_series(?, ?) n
                """,
                SPACE,
                ACTOR.toString(),
                OTHER.toString(),
                first,
                last);
        execute(
                db,
                """
                INSERT INTO asset_label(workspace_id, asset_id, label)
                SELECT ?, lpad(to_hex(n), 32, '0')::uuid, '顾问培训'
                FROM generate_series(?, ?) n WHERE n % 4 = 0
                """,
                SPACE,
                first,
                last);
        execute(
                db,
                """
                INSERT INTO file_object(id, workspace_id, original_name, size_bytes, sha256, object_key, upload_status)
                SELECT lpad(to_hex(n), 32, '0')::uuid, ?, '讲义' || n || '.PDF', 1024,
                       lpad(to_hex(n), 64, '0'), 'synthetic/' || n, 'UPLOADED'
                FROM generate_series(?, ?) n WHERE n % 5 = 0
                """,
                SPACE,
                first,
                last);
        execute(
                db,
                """
                INSERT INTO asset_file(workspace_id, asset_id, file_object_id, created_by)
                SELECT ?, lpad(to_hex(n), 32, '0')::uuid, lpad(to_hex(n), 32, '0')::uuid,
                       CASE WHEN n % 3 = 0 THEN ? ELSE ? END
                FROM generate_series(?, ?) n WHERE n % 5 = 0
                """,
                SPACE,
                ACTOR.toString(),
                OTHER.toString(),
                first,
                last);
        execute(db, "ANALYZE");
    }

    /** 绑定合成参数，禁止读取外部数据源或向项目数据库写样本。 */
    private static void execute(Connection db, String sql, Object... parameters) throws SQLException {
        try (var statement = db.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) statement.setObject(i + 1, parameters[i]);
            statement.execute();
        }
    }

    /** 每次读取均验证完整有序 ID 和空间。计时排除预热、断言与单独执行的计划采集。 */
    private static void measure(
            Connection db, MappedStatement search, Scenario scenario, int size, int samples, Path output)
            throws Exception {
        var args = new HashMap<String, Object>();
        args.put("workspaceId", SPACE);
        args.put("actorId", ACTOR);
        args.put("personal", new AssetListFilter.Personal(ACTOR, null, false, false));
        args.put("broad", !scenario.restricted());
        args.put("title", "");
        args.put("sort", "NEWEST");
        args.put("publication", scenario.combined() ? "PENDING" : null);
        args.put(
                "library",
                new AssetListFilter.Library(
                        null,
                        scenario.keyword(),
                        scenario.combined() ? "顾问培训" : "",
                        scenario.combined() ? "pdf" : "",
                        null,
                        scenario.files(),
                        scenario.restricted()));
        args.put("offset", (long) scenario.offset());
        args.put("limit", FETCH_SIZE);
        var sql = search.getBoundSql(args);
        var handler = search.getConfiguration().newParameterHandler(search, args, sql);
        var expected = IntStream.range(0, size)
                .map(i -> size - i)
                .filter(scenario.matches())
                .skip(scenario.offset())
                .limit(FETCH_SIZE)
                .mapToObj(n -> new UUID(0, n))
                .toList();
        String name = size + "-" + scenario.name();
        long[] elapsed = new long[samples];
        try (var statement = db.prepareStatement(sql.getSql())) {
            handler.setParameters(statement);
            for (int i = -1; i < samples; i++) {
                var actual = new ArrayList<UUID>();
                long start = System.nanoTime();
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        actual.add(rows.getObject("id", UUID.class));
                        if (!SPACE.equals(rows.getObject("workspace_id", UUID.class)))
                            throw new AssertionError("跨空间命中");
                    }
                }
                if (i >= 0) elapsed[i] = System.nanoTime() - start;
                assertThat(actual).as(name).containsExactlyElementsOf(expected);
            }
        }
        try (var explain = db.prepareStatement("EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, FORMAT JSON) " + sql.getSql())) {
            handler.setParameters(explain);
            try (var rows = explain.executeQuery()) {
                assertThat(rows.next()).isTrue();
                Files.writeString(output.resolve(name + ".json"), rows.getString(1));
            }
        }
        Arrays.sort(elapsed);
        System.out.printf(
                "search-plan %s n=%d %s=%.2f ms%n",
                name,
                samples,
                samples >= 20 ? "p95" : "max",
                elapsed[(int) Math.ceil(samples * 0.95) - 1] / 1_000_000.0);
    }
}
