# 04 行业扩展开发规范

**目标**　让行业团队在自己的仓库中增加字段、专业规则、指标、AI 工具和报告，并可独立升级。平台核心不通过行业名称决定业务逻辑。本文为 D1.1 设计契约，随 [01 规划](01-open-source-platform-plan.md) 分阶段落地。业务定义见 [02 PRD](02-platform-prd.md)，安全与网络协议见 [03 架构](03-platform-architecture.md)。

**本篇导航**　[1 写代码之前先选择扩展方式](#section-1) · [2 从空仓库接入](#section-2) · [3 六类稳定接口](#section-3) · [4 数据、界面与外部系统](#section-4) · [5 兼容、故障与升级](#section-5) · [6 开发验收与第二行业证明](#section-6)

<a id="section-1"></a>

## 1. 写代码之前先选择扩展方式

| 需求实例 | 首选方式 | 评审人检查什么 |
|---|---|---|
| 把“资产”叫作“物料”，增加一个格式选项 | 工作空间翻译、类型和模板配置 | 无新服务、无专属表 |
| 在详情页展示一个低频描述字段 | 注册字段 schema，存储命名空间内的 JSON | 长度、可见角色、是否允许导出和检索 |
| 按教材版本和章节做高频筛选 | 扩展私表与索引，关联具体版本 | 是否需要多值、版本化、审计和本模块内复合 FK |
| 按行业标准判断匹配度 | CoverageRuleProvider | 输入是否已做核心资格过滤，错误是否阻断 |
| 提示缺答案、检查专业口径 | QualityRuleProvider + 审核模板 | 检查证据能否解释，最终决定仍由审核人做出 |
| 根据授权维度按行业汇总 | MetricProvider | 分母、角色范围、空值和水位是否明确 |
| 给对话增加行业查询 | AIToolProvider | 参数 schema、权限、费用、拒绝与审计 |
| 输出行业周报 | ReportTemplateProvider | 只能使用已注册指标与受控证据 |
| 对接客户云盘和组织目录 | 私有适配器调用公开端口 | 原始凭证、外发范围、失败对账与撤回 |

**首期运行边界**　服务端 Java 扩展是受信任、经代码审查的编译期依赖。应用启动时仅从显式注册表加载，工作空间管理员只能开启已装配的模块。进程内接口无法隔离恶意程序。陌生第三方代码不得直接装进业务 JVM，需单独进程、最小凭证、受控协议和资源限制。G0 不建设远程插件市场。

<a id="section-2"></a>

## 2. 从空仓库接入

### 2.1 制品与目录约定

平台按 [03 第 1.4 节](03-platform-architecture.md#section-1) 发布宿主运行库、Web 宿主、SDK、契约、迁移与 AI 制品。行业实现仅通过 `sdk-api`、`sdk-testkit`、`web-types`、`contracts` 和公开客户端开发，商业装配工程负责依赖宿主。G0 确定发布坐标和可复现的依赖锁文件。行业工程只依赖公开契约，禁止引用平台内部 ORM 实体、repository、Web 私有组件或数据库迁移源码。

```text
industry-app/
  assembly/                     项目入口和装配配置
    assembly.lock.json          精确锁定宿主、协议、组件与迁移目标
  extension/
    manifest.json               能力、版本、配置和迁移入口
    domain/                     纯领域判断
    providers/                  实现六类接口
    application/                事务与公开端口的编排
    migrations/                 私有表和索引
    schemas/                    输入、输出及表单结构
    reports/                    声明式模板
    locales/                    文案和术语别名
  web/                          路由、插槽和字段渲染器
  fixtures/                     合成样本和真值
  tests/                        契约、负向、兼容、端到端
  deploy/                       配置引用和回退清单
```

### 2.2 模块清单

下面以公开教育演示模块为例。商业模块使用独立的注册键 `education`、迁移命名空间 `edu` 和配置，不能覆盖示例的注册键。演示只需类型和规则时可以省略其他能力，并在依赖存在后再启用工具和报表。

```json
{
  "manifest_version":1,
  "key":"education-demo",
  "version":"0.2.0",
  "sdk_api":1,
  "platform_min":"0.5.0",
  "platform_max_exclusive":"1.0.0",
  "config_schema_version":1,
  "migration_namespace":"edu_demo",
  "schema_read_write":{"edu_demo":[1,2]},
  "protocols":{"http":1,"event":1,"job":1,"web":1,"ai":1},
  "dependencies":[],
  "requires":["asset.read","asset.read_content","asset.write","review.perform","coverage.read","metric.read","ai.use","report.generate"],
  "provides":{
    "asset_schemas":["education-demo.paper"],
    "coverage_rules":["education-demo.curriculum_match"],
    "quality_rules":["education-demo.answer_check"],
    "metrics":["education-demo.topic_coverage"],
    "ai_tools":["education-demo.find_material"],
    "report_templates":["education-demo.preparation"]
  },
  "behavior_versions":{
    "education-demo.paper":[1],
    "education-demo.curriculum_match":[1],
    "education-demo.answer_check":[1],
    "education-demo.topic_coverage":[1],
    "education-demo.find_material":[1],
    "education-demo.preparation":[1]
  },
  "ui_slots":["asset.detail","requirement.editor","report.templates"],
  "default_enabled":false
}
```

上例是 G5 完整样例。G1–G3 用最小清单，platform_min 取实际最低兼容版本，如 G1 的 `0.1.0`、G2 新增规则的 `0.2.0`，只声明当期可用能力。最低版本是包含端点，上限不含。发布 v1.0 前必须跑兼容测试并显式更新范围。SDK API 的整数世代独立于平台版本，世代不匹配拒绝载入。

### 2.3 清单校验与版本绑定

**三个维度分开记录**。`version` 对应扩展代码包，`sdk_api` 对应宿主提供的接口世代，具体匹配结果由各能力的 behavior_version 决定。一个宿主进程同一扩展只装载一个代码包版本。新版包可同时提供 v1 和 v2 两个行为实现。不得依赖类路径先后顺序决定使用哪一个。

| 清单字段 | 校验与用途 |
|---|---|
| manifest_version、key、version | manifest_version 首期为 1。key 用小写字母开头，后续只用小写字母、数字和短横线，保留 core。生产制品必须为精确正式版本 |
| sdk_api、platform_min、platform_max_exclusive | 宿主 SDK 世代相同，平台满足左闭右开区间。版本按数字段比较，禁止按字符串比较。范围只用于筛选，最终以测试通过的精确组合为准 |
| dependencies | 数组元素含 key、min、max_exclusive。只允许硬依赖且同一进程每个 key 只能解析出一个版本。可选联动通过能力发现，不能使关键检查变成可选 |
| migration_namespace、schema_read_write | 迁移命名空间在同一装配内唯一且不随版本改名。每个 schema 支持的读写水位为闭区间，切换前与宿主和实际数据库逐一核对 |
| protocols | 模块消费的 HTTP、事件、作业、Web、AI 协议世代，逐项核对。未声明且按约定可选的能力不加载。AI 后端离线不能解除业务检查 |
| config_schema_version、requires | 配置结构版本与本模块需要的操作集合，不能向主体授予权限，也不直接覆盖 workspace 配置 |
| provides、behavior_versions | 按六种能力列稳定键。每个键必须声明支持的正整数行为版本列表，装配时与提供者逐项比对。禁止声明多于实际实现的版本 |
| ui_slots、default_enabled | 插槽必须由同世代 Web 宿主公开，所有模块默认关闭。前端隐藏不能代替服务端授权 |

**启动前求解**。先校验格式、唯一性、依赖存在性和无环，再按拓扑顺序检查受支持版本、协议、迁移命名空间和权限需求。扫描实际提供者的 `kind + key + behavior_version`，逐项核对重复键和声明差异。资源类型、工具和指标只能注册在自身命名空间下。CI 未通过时不签发目标组合。到达生产后只校验已锁定组合，不临时改依赖版本。

**运行时绑定**。每个绑定是不可变记录。每种能力键单独维护默认指针，一次配置变更涉及的指针整组提交。业务对象的修订固定引用实际选用的绑定。管理员调整缺省行为只影响之后创建的需求或明确迁移的对象。旧对象按绑定指定的行为版本查找匹配实现，不按“最新”查找，也不要求在同一进程重新加载旧版 JAR。

```json
{
  "binding_id":"00000000-0000-4000-8000-000000000401",
  "workspace_id":"00000000-0000-4000-8000-000000000402",
  "extension_key":"education-demo",
  "provider_kind":"coverage_rules",
  "provider_key":"education-demo.curriculum_match",
  "behavior_version":1,
  "created_with_extension":"0.2.0",
  "config_revision":6,
  "input_schema_version":1,
  "taxonomy_revision":3
}
```

原始配置、输入视图、规则选择与实际执行制品摘要须可追溯。更新代码若改变已有输入的含义、阈值、降级或计数结果，应在新行为版本发布，并以固定样例双跑。仅显示旧报告可直接复用已保存快照。严格复现可在隔离环境使用原制品与只读样本，不能把不受支持的旧程序直接接回生产库。

### 2.4 装配和空间启用

1. **构建**。商业装配工程引入宿主和可信行业模块。校验完整依赖图与所有活跃绑定的支持情况，生成项目锁文件。前端和 Worker 使用同一发布组合。
2. **部署**。进行只读预检、隔离预演和变更审批，由专用迁移进程执行 schema 变更。检查点见 [03 第 8 节](03-platform-architecture.md#section-8)。应用进程启动不自动执行客户 DDL。
3. **注册**。校验实际制品与声明，必须模块失败则候选不就绪。可选模块若明确未启用且无活跃绑定，可不纳入此次装配。不能以“可选”为由跳过现存对象的强制校验。
4. **空间启用**。管理员确认预检后，按空间、扩展、配置修订和本次启用请求幂等初始化。状态 DISABLED → ENABLING → ENABLED。进入阻止旧调用的状态时立即增加 binding_epoch。成功切换绑定或重新开放时再次递增并记录审计。失败进入 FAILED，不暴露半初始化状态。
5. **配置升级**。新配置保存为独立草稿，先对照旧配置双跑。一次原子切换默认绑定，处理失败保留旧的活动指针。迁移旧需求必须产生修订。拦截缺少旧实现或缺少输入快照的批次。
6. **停用**。先检查依赖方和在用清单，阻断新业务，进入 DRAINING 并增加 binding_epoch。等在途动作结束或转人工，核实外部副本后进入 DISABLED。紧急停用先在核心阻止访问和新写入，再处理外部撤回。停用时反向依赖方一起暂停或拒绝本次变更，不静默放行。
7. **移除制品**。所有使用该部署的空间均已解除相关活动绑定、在途事件和回滚依赖，才允许在下一版装配中移除。历史数据保留与清理另走保留策略。重新启用不自动重发外部材料。

<a id="section-3"></a>

## 3. 六类稳定接口

### 3.1 通用上下文

调用方提供不可变 InvocationContext，含 workspace_id、actor_ref、经认证的 action、scope_ref、policy_revision、locale、timezone、as_of、rule_version、config_revision、trace_id、deadline。扩展不能从前端重构这些字段。纯规则只获得已筛选的最小数据视图，不接收文件直链、数据库连接、密钥或用户完整资料。

| 扩展点 | 入参 | 返回值 | 平台必须再次校验 |
|---|---|---|---|
| AssetSchemaProvider | 类型键、schema 版本、语言 | 字段定义、枚举、校验、插槽 | 字段归属、可见性、写权限、必填值 |
| CoverageRuleProvider | 单项需求视图、单个合格候选、只读上下文 | MATCH、NO_MATCH、REVIEW 及原因码、证据 | 候选仍有资格，去重与封顶由平台计算 |
| QualityRuleProvider | 具体稿件或资产版本、模板、允许的事实 | 问题列表、级别、检查项键、证据位置 | 必检项不可被覆盖，人工审核独立签署 |
| MetricProvider | 指标键、版本、受控过滤维度 | 指标定义及受控聚合请求 | 维度、数据范围、分母、精度与水位 |
| AIToolProvider | 工具描述、JSON 输入和受控查询端口 | 受限结果、证据 ID、空值原因 | 工具允许列表、访问范围、大小和外发限制 |
| ReportTemplateProvider | 模板键、版本、语言 | 参数、节、指标和证据绑定 | 引用存在、具备权限、模板无任意脚本 |

首期每项需求选择一个生效的覆盖规则，复杂条件由该规则内部组合，避免多个插件按注册顺序互相改写。规则不得增加候选、直接写计数、执行工作单、覆盖授权、下载文件或调用模型。扩展所需特征由受控批量预取提供，避免逐候选访问数据库。

#### SDK 方法与调用责任

下表采用语言无关签名。入参视图均不可变，返回值用结构化错误和可追溯的业务原因区分。Java 接口与 Web 类型由同一份契约定义生成或逐项校验。第 3.3 节可运行示例仅保留判定所需的最小字段。

| 方法 | 调用时机 | 输出与副作用 |
|---|---|---|
| `AssetSchemaProvider.describe(typeKey, revision, locale)` | 启动注册、读取表单、送审前 | 返回 FieldSchema 列表。只读，不返回成员或令牌 |
| `CoverageRuleProvider.evaluate(requirement, candidate, context)` | 已通过资格检查的候选逐项调用 | 返回 Decision，纯函数。只从 context 读取固定时点和配置 |
| `QualityRuleProvider.check(subject, template, context)` | 稿件提交、人工复核或发布预检 | 返回 Finding 集合，无问题返回空集合。异常不得转为空集合 |
| `MetricProvider.define(key, version)` | 指标目录加载或查询计划校验 | 返回 MetricDefinition。聚合由受控查询层执行 |
| `AIToolProvider.describe()` 和 `invoke(input, queryPort, context)` | 启动注册和经鉴权的工具执行 | 返回 ToolSpec 或 ToolResult。queryPort 只开放授权后的查询能力 |
| `ReportTemplateProvider.describe(key, revision, locale)` | 模板加载、报告重放 | 返回 ReportTemplate，不读取未授权业务明细 |

注册描述应可重复获取，不依赖当前操作者的缓存。执行时若超出 deadline，宿主终止等待并登记失败。规则不能直接访问系统当前时间、随机数或外部网络。对同一批次反复执行必须给出相同结论。SDK 测试套件将对调候选顺序、移除可选字段、切换工作空间并重复调用，验证无状态行为。

### 3.2 AssetSchemaProvider 的字段契约

```json
{
  "key":"education-demo.paper",
  "version":1,
  "fields":[
    {
      "key":"grade_code","type":"enum","options":["G8","G9"],
      "required_on":["submit-review"],"filterable":true,
      "storage":"profile","read_permission":"asset.read",
      "write_permission":"asset.write","allow_export":true,"allow_model":false
    },
    {
      "key":"teacher_note","type":"text","max_length":500,
      "required_on":[],"filterable":false,"storage":"extension_data",
      "read_permission":"review.perform","write_permission":"review.perform",
      "allow_export":false,"allow_model":false
    }
  ]
}
```

- 键在类型内唯一，使用稳定小写编码。显示名通过 locales 解析。必填阶段包括保存草稿、送审和发布，草稿可缺项。
- 支持 text、integer、decimal、boolean、date、enum、reference、multi_reference。关联只接收当前空间的有效引用。默认禁止导出、入模型与全文索引，三种用途分别授权。
- 同一字段只能有一个写入来源。私表为权威值时，索引与报告仅保存派生副本或快照，禁止编辑副本。不可搜索的备注不进入模型提示词。
- PATCH 请求区分未传、不变、显式清空和删除关联。必填项无法清空，未知字段返回精确路径。已发布版本新增字段时使用新 schema 和新修订，补录前标记待核。

### 3.3 CoverageRuleProvider 的判定流程

```text
请求指定的受众、场景与使用时间
    → 平台过滤空间、状态、用途和授权
    → 仅将合格候选交给已绑定版本的规则
    → 行业返回匹配结论、原因码和证据
    → 平台验证候选身份、按逻辑资产去重并封顶
    → 检查清单和渠道回执，生成批次及缺口
```

`NO_MATCH` 代表确定不符，`REVIEW` 代表证据不足需人工补录，两者均不计入有效满足数。超时、缺失规则或无效返回是系统错误，整批不提升为正式结果。人工确认通过补录事实或签署新映射实现，禁止手工将计算结果强行置为合格。

#### 可独立编译的最小契约示例

保存为 `ExtensionContractDemo.java`，在 JDK 17 或更高版本执行下方两条命令。示例聚焦纯规则及核心守卫。真实工程的 coreEligible 只能由核心鉴权与资格服务计算，绝不接受客户端传值。

```bash
javac --release 17 ExtensionContractDemo.java
java ExtensionContractDemo
```

```java
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public final class ExtensionContractDemo {
    enum Verdict { MATCH, NO_MATCH, REVIEW }
    record Decision(Verdict verdict, String reason) {}
    record Requirement(String key, Map<String,String> fields) {
        Requirement { fields = Map.copyOf(fields); }
    }
    record Candidate(String versionId, Map<String,String> fields) {
        Candidate { fields = Map.copyOf(fields); }
    }
    @FunctionalInterface
    interface CoverageRuleProvider {
        Decision evaluate(Requirement requirement, Candidate candidate);
    }
    static Decision matchFields(Requirement r, Candidate c, String... keys) {
        for (String k : keys) {
            String want = r.fields().get(k);
            String got = c.fields().get(k);
            if (want == null || got == null || want.isBlank() || got.isBlank())
                return new Decision(Verdict.REVIEW, "MISSING_" + k);
            if (!want.equals(got))
                return new Decision(Verdict.NO_MATCH, "MISMATCH_" + k);
        }
        return new Decision(Verdict.MATCH, "OK");
    }
    static Decision guarded(boolean coreEligible, Requirement r,
                            Candidate c, CoverageRuleProvider rule) {
        if (!coreEligible)
            return new Decision(Verdict.NO_MATCH, "CORE_DENIED");
        if (rule == null) throw new IllegalStateException("RULE_UNAVAILABLE");
        Decision out = rule.evaluate(r, c);
        if (out == null || out.verdict() == null ||
            out.reason() == null || out.reason().isBlank())
            throw new IllegalStateException("INVALID_RESULT");
        return out;
    }
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("contract failed");
    }
    public static void main(String[] args) {
        CoverageRuleProvider edu = (r,c) -> matchFields(r,c,"grade","edition");
        CoverageRuleProvider sales = (r,c) -> matchFields(r,c,"product","region");
        Requirement r = new Requirement("paper", Map.of("grade","G8","edition","E1"));
        Candidate ok = new Candidate("v1", r.fields());
        Candidate wrong = new Candidate("v2", Map.of("grade","G8","edition","E2"));
        Candidate missing = new Candidate("v3", Map.of("grade","G8"));
        check(guarded(true,r,ok,edu).verdict() == Verdict.MATCH);
        check(guarded(true,r,wrong,edu).verdict() == Verdict.NO_MATCH);
        check(guarded(true,r,missing,edu).verdict() == Verdict.REVIEW);
        var calls = new AtomicInteger();
        Decision denied = guarded(false,r,ok,(a,b) -> {
            calls.incrementAndGet();
            return new Decision(Verdict.MATCH,"OK");
        });
        check(denied.reason().equals("CORE_DENIED") && calls.get() == 0);
        Requirement s = new Requirement("guide",Map.of("product","P1","region","EAST"));
        check(guarded(true,s,new Candidate("v4",s.fields()),sales).verdict() == Verdict.MATCH);
        check(guarded(true,s,ok,sales).verdict() == Verdict.REVIEW);
        try {
            guarded(true,r,ok,null);
            throw new AssertionError("missing rule accepted");
        } catch (IllegalStateException ex) {
            check(ex.getMessage().equals("RULE_UNAVAILABLE"));
        }
        System.out.println("7 checks passed");
    }
}
```

示例使用短标识和简单字符串做断言，演示字段 grade 对应表单 grade_code 在规则视图中的映射。生产接口需补足上下文、组件版本、证据定位和只读特征集合。商业教育应用的完整判定另见内部文档 05。

### 3.4 QualityRuleProvider

检查项由 `key、template_revision、severity、applies_to、result、evidence、message_key、suggested_fix` 组成。BLOCK 拦截送审或发布，REVIEW 需要人工逐项处理，INFO 仅作提示。自动检测只产出事实与建议。无证据的专业判断必须留空待核。

| 输入 | 预期返回 | 可执行操作 |
|---|---|---|
| 试卷要求附答案，未关联答案文件 | BLOCK / ANSWER_MISSING | 补传附件并重跑 |
| OCR 疑似把负号识别为短横线 | REVIEW / OCR_UNCERTAIN，附页码和坐标 | 人工打开原件核实 |
| 旧版课程说明与新版标题接近 | INFO / SIMILAR_TITLE，附允许查看的候选 ID | 比对或忽略 |
| 核心判定对外授权不足 | 由平台直接拦截 | 补权利证据，行业审核无权覆盖 |

每次结果绑定输入摘要、规则和模板修订。新稿重算，历史结果不覆盖。插件异常不能默认为无问题。业务若允许人工替代某项可选预检，需管理员配置替代审核并记录原因，核心授权约束不能降级。

### 3.5 MetricProvider

指标定义由注册键、版本、事实集、维度、计算方法、单位、空值策略、时间字段、权限和可下钻列组成。指标提供者只允许引用登记过的事实与聚合函数。首期支持 COUNT、COUNT_DISTINCT、SUM、RATIO。需要新事实集时注册受控读模型、审计范围和维护机制，禁止在浏览器或自然语言中自定义 SQL。

```json
{
  "key":"education-demo.topic_coverage",
  "version":1,
  "fact":"education-demo.required_topic_status",
  "dimensions":["node_revision_id","subject_code","topic_code"],
  "time_field":"as_of",
  "measure":{
    "op":"RATIO",
    "numerator":"matched_distinct_required_topics",
    "denominator":"distinct_required_topics"
  },
  "zero_denominator":"NULL_WITH_REASON",
  "permission":"coverage.read",
  "unit":"ratio"
}
```

先筛目标范围，再按节点修订和知识点稳定编码去重。若 3 个必需知识点中已有两个被 5 份资料覆盖，结果仍为 2/3。同名跨版本不能直接合并，须用签署过的映射。无授权行返回无权或不可用说明，不能用 0 暴露事实。重复贡献的去重键和维度变化需要新指标版本。

### 3.6 AIToolProvider

注册工具需要 key、version、description、input_schema、output_schema、required_action、side_effect、timeout_ms、max_rows、model_visible_fields 和审计策略。工具与数据查询共用应用服务权限。插件仅注册已知实现，模型不能通过参数指定回调地址、数据库或脚本。

```json
{
  "key":"education-demo.find_material",
  "version":1,
  "description":"在当前用户可用的已发布版本中查找指定知识点的物料",
  "required_action":"asset.read_content",
  "side_effect":"READ_ONLY",
  "timeout_ms":3000,
  "max_rows":10,
  "input_schema":{
    "type":"object",
    "additionalProperties":false,
    "required":["topic_code","scenario_code"],
    "properties":{
      "topic_code":{"type":"string","minLength":1,"maxLength":64},
      "scenario_code":{"type":"string","enum":["internal","external"]},
      "limit":{"type":"integer","minimum":1,"maximum":10}
    }
  },
  "output_schema":{
    "type":"object","additionalProperties":false,
    "properties":{"evidence_ids":{"type":"array","items":{"type":"string"},"maxItems":10}},
    "required":["evidence_ids"]
  },
  "model_visible_fields":["evidence_ids"]
}
```

注册表校验工具所需权限已包含在清单。网关对输入、允许字段、结果行数和时限应用更严格的一方。工具返回证据引用，由平台验证每条对应版本的可见性，再决定能否向模型提供节选。工具无结果时返回空集合与外层原因，不能放宽场景后重查。模型建议调用不存在、未启用、参数越权或超预算的工具时安全终止。

### 3.7 ReportTemplateProvider

```json
{
  "key":"education-demo.preparation",
  "version":1,
  "parameters":["node_revision_id","run_id"],
  "sections":[
    {"kind":"metric","metric":"core.readiness_rate","version":1},
    {"kind":"metric","metric":"education-demo.topic_coverage","version":1},
    {"kind":"table","source":"core.gap_units","group_by":["resource_type"]},
    {"kind":"summary","evidence_required":true,"optional":true}
  ],
  "exports":["HTML","MARKDOWN","CSV"]
}
```

注册时校验必需引用存在、指标版本兼容、维度可分组。生成时保留模板修订、过滤条件和证据标识。某区块无权读取时采用整份拒绝，或使用预先声明且不会从总数反推的删减模板重新生成。自定义内容使用受限组件，禁止注入脚本或未经清洗的 HTML。

<a id="section-4"></a>

## 4. 数据、界面与外部系统

### 4.1 数据和命令端口

行业私表只能由该扩展的服务写入。私表内部使用带 workspace_id 的复合外键。跨核心和扩展、跨两个扩展、跨项目均禁止直连表、外键、触发器或共享 ORM 实体。用稳定标识、公开查询端口、版本化事件和完整性核对维护关系。即使同处一个数据库，也不依赖核心表布局。

| 公开端口 | 输入与调用 | 允许的返回或写入 |
|---|---|---|
| `SubjectQueryPort.readBatch` | 宿主提供授权范围，扩展只传候选 ID、字段白名单与页大小 | 公共只读视图、业务修订、水位。拒绝项不返回明细 |
| `ProfilePort.loadBatch` | 宿主按允许的版本集合向拥有该档案的扩展请求 | 返回对应版本的专业事实、档案修订和水位。多出的 ID 拒绝，缺失的必需事实转待核 |
| `ProfilePort.saveDraft` | 由应用用例提供当次草稿版本引用、期望修订和校验后的专有字段 | 仅写本扩展私表，返回新修订和证据。禁止更改核心状态 |
| `CommandGuard.check` | 宿主按对象类型和操作绑定，传入已授权的只读视图 | 返回 PASS、REVIEW 或 BLOCK 与依据。拒绝优先，异常阻断。只有全部必检项通过才能继续 |
| `ActionPort.submit` | 行业应用调用公开登记的业务命令，服务端恢复身份、绑定、幂等键 | 返回核心对象引用或受控冲突。与原生页面执行同一个应用服务 |
| `ProjectionPort.consume` | 订阅获准事件，按消费者和事件 ID 去重 | 只更新自有投影与读取水位，缺口重拉授权事实。不能回写来源状态 |

上述是宿主读写和生命周期契约，六类 Provider 继续负责领域判断和呈现。首期按需要实现，凡声明私表为必需输入的模块必须提供批量读与送审前校验。新增业务流程优先组合公开命令。若现有端口不足，向核心提交通用契约变更和兼容测试，不能复制审核、授权、发布服务。

**怎么声明强制检查**。六类业务能力列入 manifest 的 provides。端口实现与动作约束随模块装配描述一起交付，由项目构建时生成只读注册清单并计入锁文件摘要。宿主按清单校验与持久化对象匹配的检查项，运行时不得以模块缺失为由清空既有约束。每项至少保存类型键、动作、校验器键与版本、是否需要档案、依赖的能力与失败策略。校验器键须属于声明模块。模块想增加必检项须经装配方批准。普通配置不得删除强制检查。

| 注册内容示例 | 保存草稿 | 送审和入库 | 开放和领取 |
|---|---|---|---|
| 合成演示类型 `education-demo.paper` | 绑定档案，信息不足可保存待补状态 | 必需档案就绪，演示守卫 v1 校验 `education-demo.answer_check` 的结果 | 复查访问资格、使用范围与已验收版本。缺失强制证据时暂停 |
| 合成销售类型 `sales-demo.brochure` | 保存产品线和地区 | 销售守卫 v1 核实产品及区域证据 | 复查目标地区与当前受众，不读取教育档案 |

上述两个示例各自在对应项目内注册。验证时删除实际守卫实现但保留类型，预期候选装配失败。再停用空间绑定，预期已存草稿通过原生接口提交仍受阻。紧急撤回不调用这些守卫。

**跨模块一致性示例**。创建资产草稿时先由核心分配稳定版本 ID，再以该 ID 写行业档案。同库采用经审查的受信实现和同一短事务，异常全部回滚。若通过独立服务处理，核心写入 PENDING_PROFILE 和 outbox，行业服务按关联 ID 幂等保存并回传。仅接受 workspace、版本、请求代次及预期档案修订均匹配的回执。迟到事件不准使已取消的草稿复活。

**必须绑定的操作**。创建和改类型、导入、送审、审核提交、入库、清单预检、开放、实际领取、受控导出均使用服务端解析的行业约束，按动作选择相关检查项。行业型草稿转通用资产需要显式迁移和复核，不能删除扩展字段直接发布。权限或资格不满足时，即使走原生 POST 接口也拒绝。核心撤权、审计、暂停访问和撤回不受行业规则阻塞。

**行业事实失效**。档案或教材等价关系变更时保存新的事实修订，提升所影响空间和规则的输入水位，并发出失效事件。跨进程场景下必须用权威版本校验或短时可验证的租约，不能仅凭异步投影推断仍有授权。同步落后、扩展停用或来源不可达时对发布和领取采取保守阻断。

**多扩展组合**。同一资源类型由一个扩展主责，其他已批准模块可以增加必检项，不能删去主责检查。多个守卫全部通过才放行。每个需求项只有一个选中的覆盖规则。确需组合时用显式版本化组合规则，禁止用加载顺序覆盖。每个字段指定唯一写入来源，前端与索引是派生视图。

### 4.2 前端挂载

| 插槽 | 可用输入 | 允许输出 |
|---|---|---|
| asset.detail | 受限资产视图、版本、schema 和操作集合 | 行业详情标签，转至授权编辑表单 |
| requirement.editor | 类型、场景、字典版本、已选条件 | 经 schema 验证的条件与规则版本 |
| review.checklist | 指定稿件、模板、可见检查项 | 问题、证据和人工结论，不能直接改变版本状态 |
| coverage.reasons | 已授权的原因码和计数 | 本地化解释与有权访问的处理入口 |
| report.templates | 可见模板与参数定义 | 参数表单，提交给同一报告入口 |
| workspace.home | 作用域、已登记指标和待办 | 展示卡片或受控导航，不直连数据源 |

路由使用 `/ext/{key}/...`，行业 API 使用 `/api/v1/extensions/{key}/...`。首段 `preview`、`enable`、`disable`、`configure` 由宿主管理。按方法与规范化路由检查冲突，包含可覆盖保留路径的通配路由一律拒绝。Web 构建时注册组件，运行按空间启用和操作权限挂载。扩展渲染异常只影响本区块，显示错误追踪号。表单校验必须在服务端重复。私有扩展停用后深链接不得绕过访问限制。

宿主提供 `web-shell` 挂载入口和当前 `web` 协议世代，行业 UI 只依赖 `web-types` 公开类型与允许的组件。路由和插槽以模块键为前缀注册，不覆盖其他模块。主题和样式限制在扩展根节点，禁止写入全局状态容器内部结构。构建时共享宿主声明的框架依赖。升级验证同时运行上一版页面及新版页面提交同一修订的场景，任何未知强制字段都要提示刷新并保留草稿，服务端不能默认填值。

### 4.3 渠道适配器附加端口

渠道属于技术连接能力，六类业务接口之外提供可选 DeliveryAdapter。公开内置受控领取和人工核验入口。商业仓库实现客户云盘，不能把其 OAuth 凭证放入扩展描述或发送给模型。

| 方法 | 输入及幂等键 | 成功与失败 |
|---|---|---|
| prepare | effect_id、清单修订、条目、渠道、代次 | 返回上传引用或待人工上架。重试不得复制多份 |
| verify | 预计摘要、目标受众、开放策略、外部对象引用 | VERIFIED、FAILED 或 UNKNOWN，附受控证据和核验时间 |
| queryStatus | 交付请求 ID 和渠道对象引用 | 超时后查证，无查证能力则人工核验 |
| revoke | 独立的撤回 effect_id、外部对象引用、当前修订、撤回原因 | 确认撤回或待核验。先由核心断开平台入口 |
| ingestEvent | 渠道事件 ID、时间、受众映射、事件类型 | 校验调用方和时效，去重后交给核心写入。缺失回传显示未采集 |

同一交付意图重试复用 effect_id，撤回是新意图。外部成功但平台写回失败时保持 UNKNOWN，查证后补回执。拒绝旧代次覆盖新代次。同一渠道的上传成功、权限核验成功和实际下载必须分开。连通性故障保留人工替代路径，必须提供同等验证证据。

<a id="section-5"></a>

## 5. 兼容、故障与升级

| 变化 | 兼容策略 | 验证 |
|---|---|---|
| 新增可选字段、翻译、文案 | 同 API 世代，提供缺省值 | 老配置无修改可加载 |
| 新必填字段、枚举语义变化 | 新 schema 修订，先补数据再启用 | 缺失的记录列出待核，不批量放行 |
| 指标公式、规则行为变化 | 新行为版本，历史批次绑定旧版本 | 固定样本双跑，解释差异并签收 |
| 删除接口或改变权限语义 | 新 API 世代或分阶段废弃 | 在支持范围内同时验证旧版与新版，明确迁移截止 |
| 扩展缺失或版本不符 | 拒绝该模块启用，依赖功能阻断 | 无扩展的社区功能仍可用，不产生虚假合格 |

执行顺序和回切判据统一采用 [03 第 8 节](03-platform-architecture.md#section-8)。在同一部署中按空间逐步切换的是规则绑定和配置。升级 Java 模块、Worker 或 Web 代码时重新构建该部署的装配制品，不能仅靠修改注册表切换代码。

### 5.1 故障码

`EXT_CONFLICT` 表示键或依赖冲突，启动时阻断该组合。`EXT_INCOMPATIBLE` 表示 API 或范围不匹配，显示当前与所需版本。`EXT_DISABLED` 表示目标空间未启用。`EXT_INPUT_INVALID` 返回字段路径。`EXT_TIMEOUT` 和 `EXT_BAD_RESULT` 不产生有效计算批次。`EXT_MIGRATION_PENDING` 禁止依赖该档案的写入。`EXT_BINDING_STALE` 和 `EXT_PREVIEW_STALE` 要求重新读取绑定或重新预检。所有错误附 trace_id 和扩展键，面向非管理员时隐藏内部路径与堆栈。

### 5.2 哪些变化构成破坏性变更

版本按三段数字发布，已发布版本不得覆盖，参考 [Semantic Versioning 2.0.0](https://semver.org/)。实际兼容还要看调用结果、协议和数据。0.x、正式版维护期与弃用周期见 01 第 5 节。

| 契约 | 必须保持的内容 | 阻断条件与迁移手段 |
|---|---|---|
| Java SDK / SPI | 既有公开方法、返回类型、异常语义、可见性、调用时机 | 不给旧实现强加新必实现方法。可选能力用单独接口和协商键。旧二进制直接装载与旧源重编两条测试均通过 |
| Web 宿主 | 插槽名、权限传播、属性和事件结构、路由参数 | 新必需属性或旧事件移除应换协议世代。测试旧页面打开后跨切换提交 |
| HTTP 与错误 | 旧请求语义、必需字段、幂等与字段授权 | 新必需参数、旧字段改义、新枚举超出旧客户端处理能力均需显式兼容层或并行 API |
| 事件和作业 | 事件 ID、顺序约束、去重、旧载荷读取能力 | 先部署兼容消费者，再允许生产新版。旧任务必须能完成、转换或安全隔离 |
| 规则、指标和模板 | 同一行为版本的结果语义，配置引用和历史证据 | 需改变结果时新增行为版本，保证旧对象可处理或先迁移。历史不能靠切换默认值改写 |
| AI 与模型 | 工具名、输入输出、权限、证据、提示词和索引代次 | 模型端点或向量维度变化单独验收。旧上下文不能套用新权限，旧索引与新向量不能混用 |
| 数据 | 读写水位、默认值、映射和保留条件 | 新约束拦截旧写入、删除仍被旧程序使用的列或改变既有状态语义，须分阶段迁移 |

Java 兼容性的术语和边界可查 [Java 语言规范第 13 章](https://docs.oracle.com/javase/specs/jls/se21/html/jls-13.html)。即使通过编译与装载，仍需用旧业务样本检查执行时行为。

### 5.3 生产候选的判定顺序

1. 清单和锁定制品校验失败时拒绝候选。出现同键两个代码包版本时改用向后兼容的新包，或分部署运行，不以先加载者胜出。
2. 以目标平台与扩展同时支持的协议和水位为交集。对当前数据库版本检查已知迁移路径，对目标数据库版本检查新程序读写范围。两者任一失败禁止迁移。
3. 遍历所有空间未完结任务、受控清单、在用规则、待处理事件和已启用的依赖。若旧行为版本缺实现，必须先用桥接版本双跑、迁移或完结在用对象。
4. 可独立安全读取的只读快照无需保留线上可执行代码。需要重现的历史输入与执行制品按安全与保留要求隔离归档。原执行器不可安全使用时明确拒绝重算。
5. 另行判定回切等级。若旧程序无法读写目标结构和已产生的新状态，或不能处理积压协议、授权与安全要求，候选不得标为可直接回切。缺少可执行恢复方案时不允许推广。

**拒绝样例**。扩展只支持平台 `[0.5.0,1.0.0)`，即使 SDK 世代仍为 1，也不得装入 1.0.0。教育模块 2.1.0 只实现规则 v2，而旧工作单引用 v1，必须拒绝切换。若 2.1.0 同时实现 v1 和 v2，可以让新需求默认使用 v2，并让旧工作单继续调用 v1。

<a id="section-6"></a>

## 6. 开发验收与第二行业证明

| 编号 | 测试动作 | 通过证据 |
|---|---|---|
| XT01 | 移除所有行业模块，从空库启动 | 平台原生资产、工作单和领取用例独立通过 |
| XT02 | 同一实现重复注册、试图注册 core 键、制造依赖环 | 装配报告定位问题，未注册部分不偷偷启用 |
| XT03 | A 空间启用教育，B 空间启用销售 | 字段、路由、工具、模板和搜索权限互不串用 |
| XT04 | 传入被平台过滤的候选与总返回 MATCH 的规则 | 行业函数未收到该候选，计数不增加 |
| XT05 | 规则缺字段、异常、超时、返回非法结论 | 区分待复核和系统故障。失败不覆盖正式批次 |
| XT06 | 停用后读取历史版本和重算新节点 | 历史按权限可读，重算阻断并解释处理办法 |
| XT07 | 升级字段与规则，旧样例双跑并回切 | 已冻结结果不变，新批次有新版依据，降级路径可复现 |
| XT08 | 工具携带伪造身份、任意字段或过量结果 | 平台拒绝，无隐藏字段进入模型或错误消息 |
| XT09 | 把渠道旧回执发两次，撤回后再发一次 | 事件只消费一次，已撤回条目不被复活 |
| XT10 | 从同一平台制品分别装配教育与销售两个应用，独立启动 | 核心代码、核心迁移和授权实现无行业差异，两个应用可同时工作 |

**销售样例的最小真值**。节点为新品上市，分别需要东区 P1 产品手册与客户案例各 1 份。东区手册已审核且可外发，西区案例地区不符，东区案例仅内部使用。应计内容覆盖 1/2，缺案例 1 份。补入授权通过的东区案例后内容覆盖 2/2，未验证渠道时仍不得显示整套就绪。完成两条回执后开放，撤回其中一条会重新产生缺口。

提交扩展时交付 manifest、版本与权限清单、迁移及回退说明、字段字典、正反样例、与本次变更相关的 XT01–XT16 结果和未执行说明、处理外部数据的边界、负责人与故障定位方式。仅编译通过不能作为完整接入验收。

### 6.1 双项目升级测试矩阵

两套应用的安装、构建、数据库、文件、队列和日志可分别追踪。以 A 表示教育样例、B 表示销售样例。使用独立的工作空间和隔离数据。两边故意使用相同外部行号与事件编号，检验对方不能消费或读到这些记录。下列是验收要求，不能由代码片段的运行结果代替。

| 编号 | 操作 | 放行标准 |
|---|---|---|
| XT11 | 在不可访问平台源码和对方仓库的环境分别构建 A、B | 使用发布制品与各自锁文件即可构建、安装和执行通用用例。项目源码无核心复制件 |
| XT12 | B 持续登录、领取、跑队列，A 从旧平台升级到候选并回切 | B 无构建、重启、迁移或凭证变更。B 制品摘要、水位、任务归属和业务结果保持正确 |
| XT13 | 同一份旧扩展二进制直接加载新宿主，再按新 SDK 重编，另造不兼容签名和超界版本 | 合法组合通过，两种破坏性变更均在推广前被发现 |
| XT14 | 在两套隔离副本分别试一次兼容扩表回退、一次已产生新语义写入的回退 | 前者无损，后者被拒绝并给出向前修复入口。外部副作用与撤权记录均未丢失 |
| XT15 | 预检后修改配置，制造旧 Worker 延迟、重复回执、已撤销资格的回调 | 旧预检失效，旧代次不能提交，新动作不重复，不再放行原权限 |
| XT16 | 模块缺席时访问原生导入、工作单、发布、领取和 AI 工具，再执行撤权 | 依赖强制行业检查的业务全部阻断。撤权仍能执行，无关空间或无关项目正常运行 |

G3 先完成两套样例的纯净构建与业务主链。G6 候选增加旧版本、迁移、失败和回退矩阵。G7 对每个声明支持的升级起点执行同一套测试，再交换升级方，确认两个项目都能主动选择自己的节奏。生产环境只跑本项目无破坏的健康与权限检查，故障注入放在隔离副本。

### 6.2 可复现的双项目 Java 装配实验

把下段保存为 `probe.py`。使用 Python 3.10+ 和带 `java`、`javac`、`jar` 的 JDK 17+，执行 `python3 probe.py`，不要关闭 Python 断言。无需下载依赖。示例在临时目录生成宿主、接口与两个独立扩展 JAR。销售进程在教育切换前、切换后、回切后各响应一次，同时核对销售侧依赖文件的摘要。

教育侧分别验证旧组合、新宿主加载旧扩展、新宿主加载新扩展、故意改变方法签名并在调用时捕获预期的 AbstractMethodError以及恢复原组合。简化接口 `Rule` 只用于展示二进制边界。实验不代表 Spring Boot、数据库、消息、Web 或生产系统已经通过 XT11–XT16。预期末行是 `PASS: 5 education checks, 3 sales checks`。

```python
"""在临时目录编译两个独立消费方。仅使用 Python 标准库和 JDK 17+。"""
from pathlib import Path
from tempfile import TemporaryDirectory
from subprocess import run, Popen, PIPE
import os, hashlib

def jar(label, files, deps=()):
    folder = base / label
    src, out = folder / "src", folder / "classes"
    src.mkdir(parents=True)
    out.mkdir()
    paths = []
    for name, body in files.items():
        path = src / (name + ".java")
        path.write_text(body, encoding="utf-8")
        paths.append(str(path))
    cp = ["-classpath", os.pathsep.join(map(str, deps))] if deps else []
    run(["javac", "--release", "17", "-encoding", "UTF-8", *cp,
         "-d", str(out), *paths], check=True, cwd=folder)
    target = folder / (label + ".jar")
    run(["jar", "--create", "--file", str(target), "-C", str(out), "."],
        check=True)
    return target

def host(version, breaking=False):
    spi = "public interface Rule { String apply(String value); }"
    if breaking:
        spi = spi.replace("String value", "int value")
    value = "1" if breaking else '"ok"'
    main = """
    public final class Host {
        public static void main(String[] args) throws Exception {
            Rule r = (Rule) Class.forName(args[0]).getConstructor().newInstance();
            var in = new java.io.BufferedReader(new java.io.InputStreamReader(System.in));
            while (in.readLine() != null) {
                System.out.println("VERSION/" + r.apply(VALUE));
            }
        }
    }""".replace("VERSION", version).replace("VALUE", value)
    api = jar("api-" + version, {"Rule":spi})
    return (api, jar("host-" + version, {"Host":main}, [api]))

def module(label, name, result, api):
    source = ('public final class ' + name + ' implements Rule {'
              'public String apply(String s) { return "' + result + '-" + s; }}')
    return jar(label, {name:source}, [api])

def command(h, ext, name):
    return ["java", "-cp", os.pathsep.join(map(str, [*h, ext])), "Host", name]

def probe(h, ext, expected):
    result = run(command(h, ext, "Education"), input="go\n", text=True,
                 capture_output=True, timeout=20)
    if expected is None:
        assert result.returncode != 0 and "AbstractMethodError" in result.stderr
    else:
        assert result.returncode == 0 and result.stdout.strip() == expected

def digest(paths):
    return [hashlib.sha256(p.read_bytes()).hexdigest() for p in paths]

with TemporaryDirectory() as tmp:
    base = Path(tmp)
    old = host("1.3.2")
    e0 = module("edu-2.0.0", "Education", "edu1", old[0])
    s0 = module("sales-3.0.0", "Sales", "sales1", old[0])
    frozen = digest([*old, s0])
    p = Popen(command(old, s0, "Sales"), stdin=PIPE, stdout=PIPE, text=True)
    def sales_check():
        assert p.poll() is None and digest([*old, s0]) == frozen
        p.stdin.write("go\n")
        p.stdin.flush()
        assert p.stdout.readline().strip() == "1.3.2/sales1-ok"
    try:
        sales_check()
        probe(old, e0, "1.3.2/edu1-ok")
        new = host("1.4.0")
        probe(new, e0, "1.4.0/edu1-ok")
        e1 = module("edu-2.1.0", "Education", "edu2", new[0])
        probe(new, e1, "1.4.0/edu2-ok")
        sales_check()
        probe(host("incompatible", True), e0, None)
        probe(old, e0, "1.3.2/edu1-ok")
        sales_check()
    finally:
        p.stdin.close()
        p.wait(timeout=20)
    print("PASS: 5 education checks, 3 sales checks")
```
