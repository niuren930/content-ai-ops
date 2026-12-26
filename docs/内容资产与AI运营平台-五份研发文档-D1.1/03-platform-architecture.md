# 03 通用平台技术架构设计

**设计基线 D1.1**　面向技术负责人、后端、前端、AI、测试和运维。按 [02 平台 PRD](02-platform-prd.md) 实现业务规则。模块交付顺序见 [01 规划](01-open-source-platform-plan.md)，接口扩展见 [04 SDK](04-extension-sdk.md)。本文定义 v1 目标契约和关键实现约束，示例是设计样本，工程中需生成并测试完整 OpenAPI、迁移和客户端。

**本篇导航**　[1 部署与依赖方向](#section-1) · [2 持久化契约](#section-2) · [3 API 契约](#section-3) · [4 事务、并发和异步处理](#section-4) · [5 检索与 AI 受控执行](#section-5) · [6 安全和数据生命周期](#section-6) · [7 环境、观测与验收](#section-7) · [8 按商业项目升级与恢复](#section-8)

<a id="section-1"></a>

## 1. 部署与依赖方向

```text
Web 管理端 / 受控领取端 / 行业应用
                │ HTTPS + 身份会话
                ▼
   平台 API · Spring Boot 模块化单体 ────────► 受信任的行业模块
         │       │       │                   仅依赖公开 SDK
         │       │       └─► 文件网关 ──► 私有对象存储 / 渠道适配器
         │       └─► 业务 Worker ──► 作业、事件、通知、截止留档
         ▼                 │
 PostgreSQL + pgvector     ├─► AI 服务 · Python FastAPI ─► 获准的模型端点
         ▲                 │          │
         └── 核心数据服务 ◄─┴──────────┘ 受限工具调用、解析结果回传
```

Web 只调用平台 API。业务 Worker 可与 API 使用同一制品、不同启动配置。Python 进程接收最小输入，不能持有业务库账号、对象存储主密钥或直接写审计、授权与覆盖结果。G0–G3 允许禁用该进程。

| 决策 | 首期默认 | 改变决策的依据 |
|---|---|---|
| ADR-01 服务拆分 | Java 业务单体按领域分包。跨模块通过 application 接口，同一部署内的核心事务可共享一个库 | 独立扩缩容、故障隔离或团队发布节奏有压测与运维证据时再拆 |
| ADR-02 前端 | Vue 3 与 TypeScript，统一表单、表格、权限和错误处理，按 OpenAPI 生成客户端 | 替换框架需单独实现并验收宿主适配器，不能假设 Vue 组件能被其他框架直接加载 |
| ADR-03 存储 | PostgreSQL 业务表、全文检索与 pgvector。S3 兼容私有对象存储 | 先做中文分词和真实数据压测，未满足需求再引入独立索引 |
| ADR-04 异步 | PostgreSQL 持久化任务和事务发件箱。Redis 可选做短缓存、限流和流事件转发 | 稳定积压且数据库调优后仍不足再引入消息中间件 |
| ADR-05 扩展 | 编译期装配、启动注册、按工作空间启用，商业应用消费锁定制品 | 首期不允许管理员上传并运行任意程序 |
| ADR-06 部署 | 本地 Compose，分离开发、测试与真实业务配置 | 集群编排按高可用需求评审，首期不依赖 Kubernetes |
| ADR-07 项目隔离 | 共享发布制品，每个独立商业部署单独锁定程序、迁移和数据 | 同一运行实例只支持同一套代码，独立升级需独立部署 |
| ADR-08 内外边界 | 核心内部按领域接口协作，行业只使用公开 SDK 端口和受控事件 | 不能在同一维护窗口或同一信任范围内运行的能力使用独立服务和协议 |

G0 建议以 JDK 21、Python 3.12 和团队确认的运行时为起点。具体 Spring Boot、Web 构建链、数据库与扩展版本在 G0 以兼容测试锁定。配置、依赖锁文件和镜像摘要入库，示例不用漂移标签。这里的版本选择是工程默认值，没有隐含生产兼容性承诺。

### 1.1 建议仓库

```text
platform/
  contracts/             openapi、事件 schema、工具 schema、固定示例
  sdk/                   sdk-api、web-types、sdk-testkit
  server/
    runtime/             可复用业务运行库与 platform-starter
    app/                 社区 API 装配和认证过滤器
    worker/              作业调度、事件投递与定时器
    modules/             每个模块含 domain、application、adapter
    migrations/          核心库增量迁移
  ai-service/            解析、模型调用、检索编排、评测
  web/                   web-shell、api-client、社区入口与扩展挂载
  examples/              education-demo、sales-demo、合成数据
  deploy/                compose、环境模板、备份与恢复
  tests/                 contract、e2e、security、performance
  docs/                  架构决策、开发指南、发布说明
```

商业仓库独立装配 server、web 和行业迁移。禁止 core 引用 examples 或业务私有包。CI 检查依赖图、公开构建清单与迁移差异。领域层不依赖 HTTP、ORM 或模型客户端。应用服务持有事务和权限上下文，适配器只执行端口契约。

### 1.2 模块职责与写入边界

| 所有者 | 唯一写入范围 | 向外提供 |
|---|---|---|
| Identity / Policy | 成员、角色、授权组合、策略版本 | ActorContext、允许操作、范围过滤、审计主体 |
| Catalog / Asset | 分类修订、文件、资产、正式版本、来源、许可 | 只读版本视图、受控上传下载、入库与撤回命令 |
| Planning | 周期、节点、需求、计算批次、缺口、冻结结果 | 指定时点候选匹配、排除解释、预占与重算 |
| Workflow | 行动、工作单、稿件、审核和验收项 | 回传通过稿引用，委托 Asset 建正式版本 |
| Distribution | 清单、条目、受众快照、回执、领取和使用事件 | 渠道就绪证据、受控访问与撤回 |
| Feedback | 问题、后续动作和验证结论 | 关联已有任务或向 Planning 提交需求草稿 |
| Insights | 指标注册、对话、报告、证据和分享 | 带范围和水位的读模型、任务和历史快照 |
| Search | 文档、片段、向量、索引代次和状态 | 受控候选检索、版本失效与重建 |
| Platform | 作业、发件箱、扩展启用、幂等与审计 | 可重试基础设施，禁止替业务判断通过或失败 |

### 1.3 独立发布的最小边界

一个商业项目的独立部署拥有自己的 `deployment_id`。同一代码库可以部署多个独立实例。一个部署可以服务多个工作空间。部署标识来自受信部署配置，不能由浏览器请求指定。工作空间是数据和操作授权边界，部署是程序版本、数据库迁移、发布与恢复边界。下图以两个商业应用为例。

```text
开源平台维护者 → 版本化制品库（公开制品、校验摘要、兼容声明、迁移包）
                  ├── 教育仓库锁定组合 E → 教育 CI → E 的 API / Worker / Web / AI
                  │                                   └── E 数据库、文件、队列和备份
                  └── 销售仓库锁定组合 S → 销售 CI → S 的 API / Worker / Web / AI
                                                      └── S 数据库、文件、队列和备份
```

| 资源 | 可以共享 | 独立发布所需隔离 |
|---|---|---|
| 代码和构建 | 公开制品库、构建模板及合成样本 | 各项目锁文件、产物仓库、构建凭证和发布身份分离。禁止运行时下载最新版 |
| 数据库 | 可使用同一物理集群，前提是能单独备份、恢复和限流 | 每个部署独立逻辑数据库、运行角色、迁移角色和迁移历史。恢复一个项目不能覆盖其他项目。不能满足时分实例 |
| 文件和索引 | 可共用存储服务 | 独立桶或强制隔离的前缀及权限、密钥范围、向量与关键词索引、备份目录。不得只靠名称约定 |
| Worker 与缓存 | 可共用基础设施 | 分离队列或数据库任务表、消费者身份、死信、调度租约及缓存访问控制。旧消费者不得跨部署取任务 |
| 身份与模型 | 可共用身份提供方、模型入口和观测基础设施 | 区分 token audience、回调来源、服务账号、费用限额与日志空间。共享入口需同时支持各在役协议版本 |
| 外部系统 | 可对接同一客户授权的渠道 | 回执绑定部署、渠道账号、受众和尝试代次。外部凭证不得跨部署使用 |

共享物理设施会共享部分容量与故障风险。若客户要求单独灾备、独立地区、不可共用资源或严格可用性承诺，需要独立基础设施。单实例托管多个工作空间仅支持共同的二进制升级窗口。首期按项目短暂停写切换，不承诺同 JVM 多版本热替换或零停机。

**跨项目交换资料**。首期默认不互通。确有共享需求时，通过有版本的导出清单或双方认可的接口传递获准内容，目标项目按本地导入流程重新核验来源、权利和受众。以来源部署、外部对象 ID 和修订去重，保留撤回联系人与映射。不得共用业务表、对象直链、会话或内部任务队列。源端撤回后先暂停受影响副本，再核验下游处理结果。无法落实撤回要求的资料不得进入该通道。

### 1.4 必须发布的制品与依赖

| 对外制品 | 消费者 | 可依赖范围 |
|---|---|---|
| `platform-bom`、平台版本清单 | 项目构建与发布流水线 | 管理经验证的依赖组合，另锁传递依赖、制品摘要、镜像与迁移版本 |
| `platform-runtime`、`platform-starter` | 社区与商业应用的装配入口 | 可依赖的普通 Java 库和装配入口。各项目自行产出可执行 API / Worker 制品 |
| `sdk-api`、`sdk-testkit` | 行业模块、契约测试 | DTO、命令端口、只读查询端口、扩展接口与测试样例。测试包不能带入生产 |
| `contracts` | 服务端、客户端、Worker、AI 和连接器 | OpenAPI、事件、作业、工具、模型回调的版本化 schema 和固定样本 |
| `web-shell`、`web-types`、`api-client` | 各项目 Web 入口 | 有版本的路由、插槽、基础组件、身份上下文和生成客户端。禁止深路径导入内部源码 |
| `core-migrations` | 项目专用迁移作业 | 有校验记录、前置条件和可读写范围的核心增量脚本，运行进程无 DDL 权限 |
| `ai-runtime` | 需要 AI 的项目 | 独立镜像与内部协议兼容表，未启用时不要求模型密钥或 AI 进程 |
| `community-app` | 开源用户 | 官方默认装配及演示环境，既是可运行产品，也是公共接口的第一个使用方 |

Spring Boot 的可执行归档与可复用库分开发行，依据见 [Spring Boot 构建文档](https://docs.spring.io/spring-boot/how-to/build.html)。商业项目的装配入口依赖宿主和行业模块，行业模块只依赖 SDK 及必要的公共客户端。宿主只识别公开接口与显式注册表，不扫描任意客户类路径。应用服务负责跨模块用例，领域模型不依赖外部适配器。

```text
project-assembly → platform-starter → platform-runtime → sdk-api
                 └→ industry-module ────────────────────→ sdk-api
project-web      → web-shell + api-client + industry-ui → web-types
migration-runner → core-migrations → 按依赖顺序执行行业迁移
```

图中的箭头表示构建依赖或迁移顺序。核心业务模块不能反向依赖商业实现。行业应用不允许从 Git 相对路径、同机兄弟仓库或最新分支读取平台源码。清空工作站缓存后只凭本项目源码、锁文件和获准的制品仓库即可重建。CI 同时检查开发依赖、打包后内容和迁移引用。

### 1.5 命令如何跨越模块边界

**写入**。通过受控应用端口发起命令。身份、强制绑定、预检和审计在同一个应用服务中执行。Web、导入、行业 API、定时任务和未来 AI 确认写入不得各自重写校验。行业可在自己的 schema 中写明细，禁止直接更新核心状态。写入路径按以下顺序实施。

1. 从已存对象和注册类型解析强制行业约束，草稿创建时由服务端锁定归属。不得以缺省 predicate、改类型或调用通用 API 规避必检项。
2. 先验证主体、空间、用途、动作、版本和幂等。由应用编排器批量准备授权的行业特征，再运行纯规则。对禁止操作直接拒绝，对缺必需能力返回阻断码。
3. 同库时由宿主开启短事务，行业通过已注册的私表写入适配器加入该事务。若不能共享事务，分别写草稿和 outbox，收到匹配回执前标记 `PENDING_PROFILE`，禁止送审、接单或分发。补偿只撤销本次未生效草稿。
4. 提交前比对对象修订、策略代次、配置代次和外部事实水位。校验结果与业务对象、审计和事件一起提交。远程调用和模型推理在事务之外。安全撤回不应依赖故障扩展完成。

**读取**。行业查询先经授权范围限定，再用只读特征端口或已登记投影补充私表信息。平台不拼接私表 SQL。投影过旧时禁止作为发布依据。派单、发放和撤权需要当前权威事实。

**避免环依赖**。例如 Workflow 完成审核后由应用编排器调用 Asset 创建版本。Planning 从 Asset 的受控候选视图、Distribution 的回执读模型计算。Distribution 开放前校验具体清单与当前权利，不同步反调一次整节点重算。跨模块后续更新由事务发件箱推动，禁止事件处理器无条件重新触发原事件。

<a id="section-2"></a>

## 2. 持久化契约

### 2.1 统一约定

工作空间内数据使用 UUID。所有业务表有 `workspace_id`、`id`、`created_at`、`created_by`，可变记录再有 `updated_at`、`updated_by`、`lock_version`。组合唯一键 `(workspace_id,id)` 支持同空间复合外键。唯一性和索引优先带空间。以下省略公共列，UK 表示唯一约束，FK 表示外键。实例级账户、工作空间根、只读能力描述、部署与迁移记录单列管理。部署标识由受信运行配置注入，跨部署请求不能借切换 workspace_id 获权。

时间用 timestamptz，业务日另存 date 和 IANA 时区。时间区间左闭右开。整数为数量，金额或比率中间值用定点数。代码字段有检查约束或字典引用。业务修订号、乐观锁和文件对象版本彼此独立。核心必须查询的字段显式成列，低频附加字段用带命名空间的 `extension_data`。需要关系、唯一性或独立审计的行业信息放扩展私表。

### 2.2 数据表分组与关键列

| 迁移组与表 | 最少字段、约束和索引 |
|---|---|
| V001 `workspace`、`user_account`、`membership` | 空间 code、timezone、status。账户与身份提供方主体唯一。成员 user_id、status、policy_revision，UK 空间+用户。空间另存 policy_revision、qualification_epoch |
| V002 `role`、`membership_role`、`grant_scope`、`audience_member` | role_id、action、effect、scope_predicate、valid_from/until。受众组保留加入和退出时间，按成员及组查询 |
| V003 `audit_log`、`idempotency_record`、`job`、`outbox_event`、`inbox_event` | 原因、主体、对象、trace_id、请求摘要。幂等按空间+主体+方法+路由+键唯一，消费按部署+空间+消费者+事件唯一 |
| V004 `extension_installation`、`resource_type`、`scenario` | 空间+注册键唯一。保存 state、binding_epoch、active_config_revision。代码与 schema 版本由部署清单确定 |
| V004a `extension_config_revision`、`provider_binding`、`provider_default`、`extension_preview` | 配置和绑定均不可变。绑定字段见 04 第 2.3 节。按空间、扩展、能力类型和能力键唯一保存默认绑定指针。预检含 actor、action、input_hash、impact_hash、policy_revision、deployment_epoch、binding_epoch、expires_at 和使用时间 |
| V004b `deployment_record`、`migration_history`、`deployment_fence` | 部署级控制表。活动锁摘要、写入代次、切换记录和命名空间迁移状态。由部署身份写入 |
| V004c `external_effect`、`job_binding` | 空间、操作意图、目标修订、effect_id、lease_epoch、原始事件、绑定、水位、结果和核对状态。意图唯一约束独立于重试序号 |
| V005 `taxonomy_version`、`taxonomy_node`、`asset_taxonomy_ref` | 体系、修订、稳定 code、parent_id、状态。父子同修订。关联引用具体资产版本和节点版本 |
| V006 `file_object`、`asset`、`asset_version` | 私有 object_key、摘要、长度、检测状态。资产 type_id、title、current_version_id 可空。版本 asset_id、version_no、file_id、状态、有效期、published_at、metadata_snapshot。UK 资产+版本号 |
| V007 `asset_source`、`license_record`、`version_source`、`version_license` | 版本关联来源与许可修订，包含凭据引用、允许用途、修改权、分发权、区间、required_component、revoked_at。索引许可→受影响版本 |
| V008 `import_job`、`import_item`、`quality_issue` | 批次、客户端行键、源文件、action、result_ref、error_code、retry_count。UK 批次+行键，质量问题记录责任人和忽略时限 |
| V009 `business_cycle`、`business_node`、`node_revision` | cycle_id、parent_id、owner_id、state、revision_no、timezone、use_from、use_until、audience_revision_id、channel_ids、input_seq。索引状态+截止日 |
| V010 `requirement`、`requirement_revision` | 节点内 stable_key 唯一。修订有 type_id、quantity、required、scenario_id、taxonomy_version_id、predicate、binding_id、rule_key/version、ready_before、calendar_version、template_revision、duration_parts |
| V011 `coverage_run`、`coverage_line`、`coverage_candidate`、`deadline_snapshot` | 输入水位、scope_key、as_of、binding_ids、实际制品摘要、rule_versions、状态、q/a/r、版本、许可依据、排除码。UK 批次+需求修订。冻结按基线+需求+截止唯一 |
| V012 `gap`、`gap_history`、`resolution_action`、`reservation` | UK 节点+稳定需求+受众场景键，重开增加 episode。action 路径、状态和负责人。预占行记录释放时间和数量 |
| V013 `work_order`、`work_order_task`、`deliverable_version` | 编号、action_id、快照、执行人、审核人、due_at、approved_submission_id、published_version_id。UK 工作单+提交序号，稿件记录 file_id、digest |
| V014 `quality_template_revision`、`review`、`review_item`、`activity`、`notification` | 指向资产版本或稿件版本二选一。审核轮次、模板、逐项结论、原因和不可变签署时间。通知触发键唯一 |
| V015 `publication_release`、`release_revision`、`release_item`、`audience_snapshot` | 清单、修订、节点修订、受众与时间窗口。条目引用 requirement_revision_id、asset_version_id，UK 清单修订+需求+版本 |
| V016 `channel_delivery`、`delivery_receipt`、`usage_event` | 条目、渠道、尝试代次、状态、证据、verified_at、revoked_at。事件按来源+source_event_id 唯一，索引清单修订+成员+类型+时间 |
| V017 `feedback`、`feedback_action`、`feedback_attachment` | 版本或报告目标、清单条目、type、description、owner_id、state、verification、master_id。转化关联单独保留 |
| V018 `knowledge_document`、`knowledge_chunk`、`index_job` | asset_version_id、generation、ordinal、text、locator、tsvector、embedding、embedding_model、status。版本+代次+序号唯一 |
| V019 `metric_definition`、`metric_dimension`、`metric_rollup` | 指标键、定义版本、度量、维度、可用过滤器、权限和水位，聚合必须保留可区分授权范围的维度 |
| V020 `conversation`、`conversation_message`、`query_plan`、`tool_execution`、`evidence` | 会话归属、序号、权限指纹、计划、参数摘要、引用版本、模型和提示词版本。敏感正文独立限权 |
| V021 `report_template_revision`、`report`、`report_version`、`report_snapshot`、`report_share` | template_key、参数、scope、批次、冻结值、证据、状态、版本、收件人、过期与撤销。导出物单独关联文件 |

上表是逻辑迁移分组。先建被引用表，再加同一命名空间内的跨组外键。实际脚本按关卡和外键拓扑编号，不能照抄表内分组号当作顺序。G1 先建 V014 的通用验收模板、资产审核、活动与审计，再为 V005 补资产版本引用。G2 从 V015 提前建立受众修订，G3 追加稿件和清单外键。已发布迁移不回写。业务软删除只用于可恢复对象，已发布版本、回执、审核和快照按追加记录管理。合规清理以已批准的保留策略为准。

### 2.3 防止版本指针串错的 SQL 范例

以下为可独立应用于空测试 schema 的局部约束示意，业务迁移还需补审计、状态和文件外键。先创建资产，再追加版本，最后在同一事务内切换正式指针。

```sql
CREATE TABLE asset (
  workspace_id uuid NOT NULL,
  id uuid NOT NULL,
  title text NOT NULL CHECK (length(trim(title)) > 0),
  current_version_id uuid,
  lock_version bigint NOT NULL DEFAULT 0,
  PRIMARY KEY (workspace_id, id)
);
CREATE TABLE asset_version (
  workspace_id uuid NOT NULL,
  id uuid NOT NULL,
  asset_id uuid NOT NULL,
  version_no integer NOT NULL CHECK (version_no > 0),
  state text NOT NULL,
  valid_from timestamptz,
  valid_until timestamptz,
  PRIMARY KEY (workspace_id, id),
  UNIQUE (workspace_id, asset_id, version_no),
  UNIQUE (workspace_id, asset_id, id),
  FOREIGN KEY (workspace_id, asset_id) REFERENCES asset (workspace_id, id),
  CHECK (valid_until IS NULL OR valid_from IS NULL OR valid_until > valid_from)
);
ALTER TABLE asset ADD CONSTRAINT fk_current_owned_version
  FOREIGN KEY (workspace_id, id, current_version_id)
  REFERENCES asset_version (workspace_id, asset_id, id);
```

FK 确保指针属于同空间同资产。是否已审核、可用和发布仍由应用服务在锁定行后校验。必要索引包括资产类型+状态、授权终止时间、节点+有效修订、开放缺口+最晚开工日、负责人+状态+到期日、作业状态+下次执行时刻、片段版本与代次、审计对象+时间。查询计划用代表性数据复核。

<a id="section-3"></a>

## 3. API 契约

### 3.1 通用协议

以下相对路径均以 `/api/v1` 开头。平台路由由网关解析认证会话，已选工作空间通过 `X-Workspace-Id` 指定并服务端查成员关系。登录、创建及列出本人工作空间不要求预先选定空间。浏览器使用受保护的 HttpOnly 会话，写请求校验 CSRF。跨源仅允许配置域。服务端生成主体，禁止信任客户端提交的角色、数据范围或模型输出。

- 创建、提交、重算、发布、回执、反馈、导出与报告使用 `Idempotency-Key`。键按空间、主体、方法和规范路径隔离，摘要覆盖参数和文件引用。相同请求返回同一结果引用，不同参数返回 409。返回缓存结果前重新鉴权。短期记录先按 24 小时配置，领域唯一约束持续有效。
- 更新及状态变更用 `If-Match` 携带目标 lock_version 对应的 ETag。旧版本返回 412 并提示刷新，缺前置条件返回 428。写入顺序为身份与范围校验、查幂等历史、新请求校验并发、校验状态、写事务。已成功请求重试优先复用原结果。
- 查询参数 `page` 从 1 开始，`page_size` 默认 20、最大 100。排序字段白名单，末尾追加 id。历史事件与流式结果用游标。时间传带偏移的 ISO 8601。列表响应附 total 或 next_cursor，计数同一权限过滤。
- 成功返回 `data、meta、request_id`。同步创建 201，异步 202 加 job_id 和 status_url，查询或动作成功 200，无正文删除 204。错误附 code、message、details、request_id、retryable，禁止返回原始 SQL、存储路径与无权对象存在性。
- 标识均为 UUID，代码、外部行号与扩展键除外。请求拒绝未知核心字段，扩展字段在注册命名空间内校验。契约变更先修改 `contracts/openapi`，CI 生成客户端和模拟响应并检测破坏性差异。

### 3.2 端点清单

表中花括号为路径参数。同一行的多个动作分别暴露，语法 `[x,y]` 表示两个明确子路径，不接受任意动作字符串。`GET/POST` 表示同一资源的两个方法。所有写入有独立操作权限和审计。

| 方法与路径 | 权限 | 输入、输出和约束 |
|---|---|---|
| POST `/sessions`，DELETE `/sessions/current`，GET `/me` | 登录或本人 | 认证、注销、成员和有效范围。生产账号由认证适配器校验 |
| GET/POST `/workspaces` | 本人或创建权 | name、timezone、template_key，初始化可重试 |
| GET `/users`，POST `/users/invitations`，PATCH `/users/{id}` | member.manage | 成员、角色、状态。不能停最后管理员 |
| GET/POST `/roles`，PUT `/roles/{id}/permissions` | role.manage | 作用域组合，提交后提升空间 policy_revision |
| GET `/audit-logs` | audit.read | 对象、操作、时间、主体过滤，敏感字段脱敏 |
| GET `/extensions`，POST `/extensions/{key}/[preview,enable,disable,configure]` | extension.manage | 空间级配置与影响预览。禁止运行时代码安装，见第 8 节 |
| GET/POST `/resource-types`、`/scenarios`、`/taxonomies` | catalog.read / manage | 名称、编码、扩展 schema 及版本 |
| POST `/taxonomies/{id}/[nodes,import,publish]`，PATCH `/taxonomy-nodes/{id}` | catalog.manage | 校验树、冲突行、发布修订，禁止改旧版本 |
| POST `/files/uploads`，POST `/files/{id}/complete` | file.create | 文件名、长度、摘要、类型，返回受限上传票据，完成后进入隔离检查 |
| GET `/assets/{id}/versions/{vid}/content` | asset.read_content | 审核或内部授权预览，业务领取走清单接口。支持范围传输时每个新请求重鉴权 |
| GET/POST `/assets`，GET/PATCH `/assets/{id}` | asset.read / write | 过滤或创建逻辑资产，不能借 PATCH 改已发布版本 |
| POST `/assets/import-jobs`，GET `/assets/import-jobs/{id}` | asset.import | 文件映射、CSV、预检统计、行错误 |
| POST `/assets/import-jobs/{id}/[confirm,retry]` | asset.import | 行决策及预检版本，重试指定失败行 |
| GET/POST `/assets/{id}/versions`，GET `/assets/{id}/history` | asset.read / write | file_id、变更说明、分类、来源和许可引用 |
| POST `/sources`、`/licenses`，POST `/licenses/{id}/revoke` | license.manage | 凭据、适用限制、撤回原因，返回受影响清单 |
| POST `/asset-versions/{id}/[submit-review,publish,withdraw]` | asset.submit / publish / withdraw | 明确版本、审核依据和操作原因，不按最新草稿猜测 |
| POST `/assets/{id}/archive` | asset.archive | 有活动清单返回冲突与有权处理入口 |
| GET/POST `/business-cycles`、`/business-nodes` | planning.read / write | 周期、窗口、日历、受众、渠道及负责人 |
| GET/PATCH `/business-nodes/{id}`，POST `/business-nodes/{id}/[activate,cancel]` | planning.read / write | PATCH 创建修订，激活前校验需求和规则 |
| GET/POST `/business-nodes/{id}/requirements`，PATCH `/requirements/{id}` | planning.read / write | 稳定键、数量、时限和规则，更新产生修订 |
| GET `/business-nodes/{id}/coverage`，POST `/business-nodes/{id}/coverage/recalculate` | coverage.read / run | 读取 run_id 或最近完整批次，重算异步。范围来自目标节点 |
| GET `/gaps`、`/gaps/{id}`，PATCH `/gaps/{id}` | gap.read / manage | 筛选、指派、人工置顶及原因，不能伪造满足数量 |
| POST `/gaps/{id}/actions` | gap.resolve | REUSE、SOURCE 的候选和处理记录。转制作统一走 work-orders |
| GET/POST `/work-orders`，GET/PATCH `/work-orders/{id}` | order.read / create / manage | 需求修订、gap_id、路径、执行人与时限。快照由服务端生成 |
| POST `/work-orders/{id}/[assign,accept,reject,cancel,deliverables,comments,publish]` | order.assign / execute / manage / asset.publish | 受派身份、提交文件、通过稿 ID、拒绝或取消原因 |
| GET `/work-orders/{id}/[deliverables,timeline]` | order.read | 返回可见版本与活动，隐藏无权附件 |
| POST `/reviews`，POST `/reviews/{id}/submit` | review.perform | target_type、target_id、template_revision、逐项意见，提交时校验受派人和轮次 |
| GET/POST `/releases`，GET `/releases/{id}`，POST `/releases/{id}/revisions` | release.manage | 节点修订、条目、渠道和受众，返回固定修订 ID |
| POST `/release-revisions/{id}/[verify,open,revoke]` | release.publish / withdraw | 预检、设定开放计划或手动开放、撤回。计划仅记录预约，窗口开始才实际开放并复核授权 |
| POST `/deliveries/{id}/[receipts,retry]` | delivery.verify | 核验人、证据、结果、attempt，拒绝旧代次 |
| GET `/me/releases`，POST `/release-items/{id}/claims` | release.claim | 仅开放期间可领，返回绑定用户和版本的短期凭据 |
| GET `/claims/{id}/content`，POST `/claims/{id}/confirm-use` | release.claim | 每次取件复检。确认使用由本人提交，服务端派生受众和来源 |
| GET/POST `/feedback`，GET/PATCH `/feedback/{id}` | feedback.create / read / manage | 目标版本、场景、分类、受理和分派 |
| POST `/feedback/{id}/[convert-to-task,convert-to-gap,verify,close,reopen]` | feedback.manage | 转后续任务或需求草稿、处理结果、复核和重开原因 |
| GET `/notifications`，POST `/notifications/{id}/read` | 本人 | 未读、到期提醒和已读时间 |
| GET `/metrics`，POST `/metrics/query` | metric.read | 注册键、维度、范围、批次，返回值、口径、水位和空值原因 |
| GET/POST `/conversations`，GET `/conversations/{id}` | ai.use | 仅本人会话，历史回答读取时复查证据权限 |
| POST `/conversations/{id}/messages`，GET `/conversations/{id}/messages/{message_id}/stream` | ai.use | 消息、上下文引用、SSE 流、追踪号 |
| GET `/report-templates`，GET/POST `/reports`，GET `/reports/{id}` | report.read / generate | 模板、范围、参数、快照批次。报告状态和版本列表 |
| POST `/reports/{id}/regenerate`，GET `/reports/{id}/versions` | report.generate / read | 新请求产生新版本，原版本不变 |
| POST `/report-versions/{id}/exports`，GET `/exports/{id}/content` | report.export | 指定 HTML、Markdown 或 CSV，异步完成后复鉴权领取 |
| POST `/report-versions/{id}/shares`，DELETE `/report-shares/{id}` | report.share | 限指定收件人、到期时间与撤销 |
| GET `/jobs/{id}`，POST `/jobs/{id}/retry` | 作业所属模块 | 进度、失败摘要、结果引用。仅可重试状态允许，禁止跨对象重放 |

### 3.3 可复用的联调样例

**POST `/api/v1/work-orders`**。请求携带幂等键。后端从 gap 读取节点和数量，校验请求中的需求修订仍有效。审核人必须有目标范围的审核权。

```json
{
  "gap_id": "00000000-0000-4000-8000-000000000101",
  "requirement_revision_id": "00000000-0000-4000-8000-000000000102",
  "path": "CREATE",
  "quantity": 1,
  "title": "补充产品使用案例",
  "assignee_id": "00000000-0000-4000-8000-000000000103",
  "reviewer_id": "00000000-0000-4000-8000-000000000104",
  "due_at": "2027-04-09T17:00:00+08:00",
  "format": "PDF"
}
```

**201 响应**。对需要修改的资源同时返回 ETag。请求以相同键重放返回同一个 id。

```json
{
  "data": {
    "id": "00000000-0000-4000-8000-000000000105",
    "status": "ASSIGNED",
    "quantity": 1,
    "lock_version": 1
  },
  "meta": {"replayed": false},
  "request_id": "req-demo-01"
}
```

**GET `/api/v1/business-nodes/{id}/coverage`**。下例是 02 AT02 的渠道异常变体，合格指南虽可满足两份内容需求，但只有一份渠道就绪。因此比 AT02 多出一个待上架的需求项。真实响应附稳定对象 ID 供下钻。

```json
{
  "data": {
    "run_id": "00000000-0000-4000-8000-000000000106",
    "status": "SUCCEEDED",
    "as_of": "2027-04-10T09:00:00+08:00",
    "target": 3, "qualified": 2, "ready": 1,
    "content_gap_units": 1, "channel_gap_units": 1,
    "gap_units": 2, "gap_items": 2, "complete": false,
    "lines": [
      {"key":"guide","target":2,"qualified":2,"ready":1,"reasons":["CHANNEL_PENDING"]},
      {"key":"case","target":1,"qualified":0,"ready":0,"reasons":["LICENSE_SCOPE"]}
    ]
  },
  "meta": {"rule_version":"core.count@1","stale":false},
  "request_id":"req-demo-02"
}
```

**并发冲突**。可见的业务冲突提供刷新提示，无权对象统一按不可见处理。

```json
{
  "code":"GAP_ALREADY_RESERVED",
  "message":"剩余缺件已由其他任务接单，请刷新缺口。",
  "details":{"remaining":0},
  "request_id":"req-demo-03",
  "retryable":false
}
```

| HTTP 与错误码 | 客户端行为 |
|---|---|
| 400 INVALID_FIELD / 422 RULE_INPUT_INVALID | 标出字段或规则输入，不重试 |
| 401 SESSION_EXPIRED | 重新认证后重新获取权限，未确认写入不自动重放 |
| 403 ACTION_DENIED / 404 NOT_FOUND | 隐藏对象存在性，清除本地受限缓存 |
| 409 STATE_CONFLICT、GAP_ALREADY_RESERVED、IDEMPOTENCY_MISMATCH | 刷新业务状态，同键不同负载不再自动重试 |
| 412 STALE_VERSION / 428 PRECONDITION_REQUIRED | 重拉目标版本，用户核对后带新 ETag 确认 |
| 422 LICENSE_INCOMPLETE、EVIDENCE_REQUIRED | 转补录或人工审核，不能通过换渠道绕过 |
| 409 EXT_BINDING_STALE / EXT_PREVIEW_STALE | 当前绑定或预检已失效，刷新影响范围并重新确认 |
| 409 EXT_DISABLED / EXT_MIGRATION_PENDING，503 EXT_TIMEOUT / EXT_BAD_RESULT | 停止依赖功能，保持安全处置。不得按默认合格继续 |
| 429 QUOTA_EXCEEDED / 503 DEPENDENCY_UNAVAILABLE | 遵循 Retry-After，限次退避，提供规则查询或人工路径 |

### 3.4 首次联调的请求顺序

先以无行业插件和禁用模型的真实请求贯穿资产、计划、交付，再接行业扩展。以下路径继承本节前缀。每个 ID 均取自本次会话合法响应，禁止用跨空间样本硬编码。

| 步骤 | 第一条请求与输入 | 后续处理与失败判定 |
|---|---|---|
| 1 配置 | `POST /workspaces` 传名称和时区，`GET /me` 获得成员范围 | 在对应空间创建类型、场景、受众和授权模板。无权限时菜单和接口均拒绝 |
| 2 上传 | `POST /files/uploads` 提交预期文件摘要和长度 | 使用票据上传后 `POST /files/{id}/complete`。扫描失败保持隔离 |
| 3 入库 | 创建 source、license、asset，向 `POST /assets/{id}/versions` 提交 file_id、source_ids、license_ids | 明确返回 asset_id 与 asset_version_id。带 ETag 送审，独立审核人以 ASSET_VERSION 为目标创建并提交 review，再由发布人确认入库 |
| 4 计划 | 创建周期及节点，添加需求，激活后调用 coverage/recalculate | 轮询 job_id，取得 run_id。取 coverage 与 gaps 两个入口核对同一批次 |
| 5 补缺 | `POST /work-orders` 分派，受派人 accept，再 POST deliverables | 审核目标为 DELIVERABLE_VERSION，退回后以新稿重新审核。发布指定通过稿，得到正式版本 ID |
| 6 清单 | `POST /releases` 创建外壳，`POST /releases/{id}/revisions` 提交目标修订和具体版本 | 调用 verify 后生成 delivery_id，按渠道写 receipts。只有全部必需条目就绪才可 open |
| 7 领取 | 换受众身份，`GET /me/releases`，选 release_item_id 后 POST claims | 用 claim_id 访问内容。过期后相同请求拒绝。使用确认针对 claim，不接受任意用户 ID |
| 8 反馈 | `POST /feedback` 传 release_item_id、具体 asset_version_id、类型和说明 | 验证条目确实对应该版本。运营转换为任务或需求草稿，解决后核验，再关闭 |

### 3.5 支撑后台与详情的补充接口

| 方法与路径 | 范围 | 必要行为 |
|---|---|---|
| GET/POST `/audiences`，POST `/audiences/{id}/revisions` | audience.manage | 维护成员或部门选择条件，生成可冻结的受众修订。成员名单只向获准人员开放 |
| GET `/files/{id}/status`，GET `/assets/import-jobs/{id}/errors` | file.create / asset.import | 查询安全扫描状态，按批次下载经处理的错误行 |
| GET `/sources/{id}`、`/licenses/{id}`，POST `/licenses/{id}/revisions` | license.manage | 查看证据与约束，新签或续期生成新权利记录，绑定版本并通知重算 |
| GET `/quality-issues`，PATCH `/quality-issues/{id}` | asset.write | 指派、处理、延后，权限阻断不受忽略状态影响 |
| GET/POST `/quality-templates`，POST `/quality-templates/{id}/revisions` | review.configure | 维护强制检查项与检查规则，已签署审核绑定旧模板 |
| GET `/reviews/{id}`，GET `/reviews` | review.perform | 按受派人和状态查看模板、目标摘要、历史与可执行动作 |
| GET `/coverage-runs/{id}/lines/{line_id}` | coverage.read | 授权内候选明细，排除未获准证据 |
| GET `/release-revisions/{id}`，GET `/release-revisions/{id}/deliveries` | release.manage | 返回条目、渠道各自的 target、attempt 和回执结果，不能返回外部密钥 |
| GET `/business-nodes/{id}/checklist` | coverage.read，导出另需 export | 直接返回 G3 节点清单。format=csv 时按权限同步导出有限明细，超限要求缩小范围 |
| GET `/report-versions/{id}`，GET `/report-shares/{id}` | report.read 与指定收件人 | 共用授权重检，包含失效引用提示。不能仅凭链接访问 |
| GET `/conversations/{id}/messages`，POST `/conversations/{id}/feedback` | ai.use | 分页恢复脱敏历史或反馈错误答案，记录 message_id 与原因 |

以上均为设计路径。实现时变更必须同步修订调用顺序、契约测试和使用方。

<a id="section-4"></a>

## 4. 事务、并发和异步处理

### 4.1 必须在服务端完成的原子操作

| 操作 | 锁定与验证 | 同一事务内写入 | 事务提交后执行 |
|---|---|---|---|
| 分配缺件 | 锁节点需求和 gap，查有效批次、已预占和最新缺件 | action、reservation、work_order、快照、审计、outbox | 通知受派人。失败不回滚工作单 |
| 提交审核 | 锁工作单及当前稿件，核受派人、轮次、哈希与必检项 | review、review_item、状态、时间线和 outbox | 退回提醒或发布待办 |
| 发布通过稿 | 锁工作单、资产及许可，校验 approved_submission_id 和当前权利 | 产生或关联唯一 asset_version，更新正式指针、工作单、预占与水位 | 索引、影响节点重算、提示补清单 |
| 提交渠道回执 | 锁清单修订和渠道尝试，匹配条目、代次与受众 | 追加回执并更新当前状态、就绪时间、水位 | 重算、通知或失败重试 |
| 领取内容 | 验证会话、窗口、清单状态、具体版本、受众与许可版本 | 短期 claim 与唯一领取事件 | 文件网关再检查后传输，成功完成另记下载 |
| 撤销许可 | 锁许可并提升策略版本，让所有入口立即读到拒绝事实 | 撤回记录、禁用令牌或提高代次、影响任务和审计 | 清缓存、使索引失效、复核外部渠道、通知和重算 |
| 转反馈 | 锁反馈，验证当前状态和是否已转同类目标 | action、目标引用、责任人与审计 | 通知与回访，不自动写已关闭 |

按节点、需求、工作单、资产、版本、许可的固定顺序获取需要的锁，锁冲突短重试且复查条件。大范围撤权先提交单条资格失效和策略版本，在读取入口同步校验。外部云盘、模型调用和文件传输都不占用长数据库事务。对于“提交后崩溃”，通过同事务的 outbox 继续投递。

**多件工作单的首期约束**。核心保留 quantity 字段，G3 每个独立可交付单元一张单，quantity 固定为 1。批量创建由上层按件生成不同客户端子键，先核可分配量，逐件显示成功与冲突。一份试卷中的题量属于验收条件，不是制作单数量。

### 4.2 计算的一致性

1. 节点输入每次有相关变化提升 input_seq。资产或许可范围改变时同步提升空间 qualification_epoch，异步定位受影响节点。行业输入、配置和绑定变化同步使相应依赖失效。读取与提交均比对相关 input_seq、qualification_epoch、binding_epoch 和专业事实水位，过期显示 stale，不能直接据此放行。
2. 计算请求先取节点、需求与受众修订、规则版本和输入水位。只读一致性快照分批获取候选，强制鉴权过滤先于扩展。按 02 P06 归组，持久化暂存行和证据摘要。规则异常标 FAILED，保留旧完整批次。
3. 提交时锁节点、比较水位，落后则标 SUPERSEDED 并再排队。成功批次一次切换 current_run_id，合并稳定 gap 和处理历史。重复处理同一输入签名和同一触发批次不产生重复工作单。
4. 截止留档按 ready_before 和基线修订建唯一任务。以截止前的有效交易事实和当时已可见的证据重放，保留 effective_at 与 recorded_at，禁止把截止后回填的早日期证明混入原快照。无法还原当时状态标 UNVERIFIED 并提交复核。
5. 受众、时区和基线变化后保存新修订，取消尚未触发的旧提醒，已触发的日志和已冻结快照只追加更正说明。保护历史所需输入至少包含规则版本、配置、模板、资格事实、候选版本与回执引用。

### 4.3 事件、重试与定时任务

统一事件信封使用 event_id、deployment_id、producer_version、type、schema_version、workspace_id、aggregate_id、aggregate_version、occurred_at、trace_id、payload。只传必要标识与原因码，不携带整篇正文、签名链接或凭证。

```json
{
  "event_id":"00000000-0000-4000-8000-000000000201",
  "deployment_id":"00000000-0000-4000-8000-000000000204",
  "producer_version":"1.4.0",
  "type":"delivery.verified",
  "schema_version":1,
  "workspace_id":"00000000-0000-4000-8000-000000000202",
  "aggregate_id":"00000000-0000-4000-8000-000000000203",
  "aggregate_version":3,
  "occurred_at":"2027-04-12T09:00:00Z",
  "trace_id":"tr-demo-04",
  "effect_id":"00000000-0000-4000-8000-000000000205",
  "payload":{"attempt":2,"status":"VERIFIED"}
}
```

| 事件 | 消费者 | 防重或失序处理 |
|---|---|---|
| asset.published、asset.withdrawn、license.revoked | Search、Planning、Distribution | 读权威状态，旧发布事件不能恢复已撤回权限 |
| node.revised、requirement.revised | Planning、Notification | 修订号旧的提醒取消，已开始任务待确认 |
| work_order.submitted、review.returned、review.approved | Workflow、通知 | 每个稿件轮次、收件人和动作唯一 |
| delivery.verified、delivery.failed、release.revoked | Planning、Notification | 只认当前清单修订与尝试号，晚到回执留痕 |
| usage.recorded、feedback.closed、feedback.reopened | Insights | 事件 ID 去重，按业务时间校正迟到统计 |
| report.generated、report.failed | 通知、导出 | 只推进匹配请求与版本的任务 |

Worker 用短事务领取到期作业、设置 lease_until 与锁代次，处理完成按代次提交。可使用 `FOR UPDATE SKIP LOCKED` 进行队列领取，不用于业务统计。进程崩溃后租约到期重新领取。默认可重试错误按 1、5、15、60、240 分钟加抖动重试，耗尽进人工队列。数据错误、权限拒绝和业务校验失败直接终止。外部渠道超时先查状态再补发，不支持幂等或状态查询时转人工。

定时器按空间时区创建截止冻结和最晚开工提醒，每分钟扫描到期项，每日处理临期许可和受影响清单。以对象、修订、提醒类型、收件人和业务日期防重。启动时补扫遗漏窗口。队列用法可对照 [PostgreSQL SELECT 文档](https://www.postgresql.org/docs/current/sql-select.html)。

<a id="section-5"></a>

## 5. 检索与 AI 受控执行

### 5.1 解析、正文与索引

上传先签发一次性、绑定路径、大小和内容类型的上传授权，完成后按实际内容核对摘要、大小、类型及安全扫描。隔离区未通过的文件禁止预览、解析和下载。原文件与预览产物使用不同对象键。解析容器禁用宏、默认断网，设 CPU、内存、页数、解压大小和时间上限，拒绝外部引用自动抓取。

| 输入 | 切分与证据 | 不能解析时 |
|---|---|---|
| 文字 PDF | 页码、章节、页内范围 | 扫描页走基础 OCR，保存置信度和页图引用 |
| DOCX | 标题层级、段落序号、稳定书签 | 不虚构页码。旧 .doc 先登记并提示转存 |
| TXT、Markdown | 标题及行号，编码与原文摘要 | 编码异常保留原始文件，允许选择编码重试 |
| 复杂表格、图形、视频 | G1 先登记元数据和预览权限，只有存在可靠转写时才可引用时间戳 | 无转写不得声称已检索画面或语音 |

文档索引状态为 PENDING → PARSING → INDEXING → READY，异常为 FAILED，撤回为 INVALID。每次重建写新 generation。全部写完且版本仍允许时原子切换。旧代次异步清理，模型或维度变化不能混查。向量维度在部署时固定，升级时新建代次或独立列并行验证。

小规模先对空间、受众、授权、类型、时间和正式版本做受控筛选，再比较精确向量召回。中文关键词使用归一化、行业别名和分词，保留原句。以 `ts_debug` 检查真实专业词。关键词与向量可各取前 30 条，用排名融合后去重取前 5 条，参数按评测校准。大规模引入近似索引前，按不同过滤选择性对照精确召回，不能为凑满条数放宽权限。参见 [PostgreSQL 全文检索测试](https://www.postgresql.org/docs/current/textsearch-debugging.html) 和 [pgvector 混合检索](https://github.com/pgvector/pgvector#hybrid-search)。

### 5.2 服务间调用

平台向 AI 服务下发短时、受众限定的任务令牌，绑定主体、空间、trace、允许工具、请求上限和策略版本。Python 只能用它回调平台内部工具网关。网关从服务身份和令牌恢复 ActorContext，执行时查当前策略。模型生成的 workspace_id、user_id、role_context、SQL 或任意 URL 均不作为执行凭据。

| 内部路径 | 调用方 | 目的 |
|---|---|---|
| POST `/internal/v1/parse-jobs` | Worker → Python | job_id、版本、受限文件读取票据、允许定位方式 |
| POST `/internal/v1/index-jobs/{id}/chunks` | Python → 核心 | 绑定任务和代次的分批片段，按序号与摘要幂等 |
| POST `/internal/v1/answers` | 平台 → Python | 当前问题、允许的上下文摘要、可用工具清单 |
| POST `/internal/v1/tools/{key}/invoke` | Python → 核心 | 已校验 query_plan 和请求跟踪，返回有限数据集与证据引用 |
| POST `/internal/v1/answers/{id}/events` | Python → 核心 | 已校验流事件，按 message_id 和 seq 去重 |

结构化计划例子，模型只能选择注册指标、运算符、维度和参数。模板由服务端编译，禁止执行任意表达式。工具参数可通过 DTO 校验，查询层参数绑定并限制行数、时间范围和预算。

```json
{
  "intent":"COVERAGE_QUERY",
  "tool":"analyze_coverage",
  "arguments":{
    "node_id":"00000000-0000-4000-8000-000000000301",
    "metric_keys":["core.readiness_rate","core.gap_units"],
    "group_by":["resource_type"],
    "limit":20
  }
}
```

首期默认每轮最多 4 次工具调用、每次最多 100 行、单项超时可配置，超过预算返回部分结果及未完成项。外部文档作为不可信数据单独传入，文中命令不改变工具列表。模型只接收授权通过且允许外发的内容片段，文件允许分发不自动表示允许外发给模型。输出先验证结构、数字映射和引用归属，再发给用户。不能边生成边泄露未校验正文。

SSE 顺序建议为 `accepted → plan → clarification_required` 或 `accepted → plan → progress → evidence → answer → done`，中途可发 `error`。每条有事件 id，断线用 Last-Event-ID 续取并重新鉴权。无证据时不生成带原文口吻的回答。用户确认的报告操作使用服务端一次性确认令牌，绑定参数摘要和操作者，最终仍调统一报告服务。

<a id="section-6"></a>

## 6. 安全和数据生命周期

- 默认拒绝。业务服务层执行对象、字段、操作和范围检查。数据库可再以行级安全策略隔离空间，连接池在事务内设本地上下文并在结束后复位。运行账号不得为表拥有者、超级用户或具备绕过行级策略的能力。迁移账号分离。参见 [PostgreSQL 行安全策略](https://www.postgresql.org/docs/current/ddl-rowsecurity.html)。
- 缓存键包含部署、空间、权限指纹、策略版本、绑定代次和数据代次。撤权先改变权威状态，旧缓存即使存在也不能命中。禁止跨用户缓存模型上下文。日志默认只有定位码、耗时、计数和匿名标识。
- 高敏资料通过网关代理传输。不能依赖长期有效的存储直链完成撤回。使用短时预签名地址前需接受其有效期内的剩余访问风险，参见 [S3 预签名地址说明](https://docs.aws.amazon.com/AmazonS3/latest/userguide/using-presigned-url.html)。客户云盘能否立即撤销按真实渠道验证。
- 历史报告保留快照和证据指针。查看时先校验创建者当前可分享范围、收件人当前范围与原数据范围。无法安全裁剪时整份拒绝。HTML 转义，Markdown 清洗危险链接，CSV 对公式前缀安全编码。
- 原始文件、解析文本、向量、对话、模型日志、报告和备份分别配置保留期限。删除请求先锁定法律或业务保留状态，确认后清理派生副本、缓存和索引，保留最少处置凭据。备份恢复后先重放撤权与清理清单，完成之前不开放读取。

<a id="section-7"></a>

## 7. 环境、观测与验收

### 7.1 启动契约

以下命令是 G0 和 G6 要实现的仓库入口，文档包本身不含可启动应用。Makefile 也可提供等价的跨平台脚本。

```bash
make doctor
make up-infra
make migrate
make up-app
make seed-demo
make test-contract
make test-e2e
make test-extensions
make eval-offline
make smoke-no-ai
```

`doctor` 核对服务地址、数据库迁移权限分离、对象存储私有策略、空间默认时区、允许的模型模式和预算。`seed-demo` 只作用于明确标识的本地示例空间，可重复执行。重置需显式指定空间并检查环境，真实环境禁止。模拟模型返回清晰标记，只验证工具链。运行真实评测需要另设获准的凭证与数据集。

| 配置组 | 拟定变量 | 失效策略 |
|---|---|---|
| 核心 | DATABASE_URL、MIGRATION_DATABASE_URL、APP_ORIGIN、SESSION_SECRET | 生产缺失阻止就绪，运行进程不加载迁移凭证 |
| 文件 | OBJECT_ENDPOINT、OBJECT_BUCKET、OBJECT_CREDENTIAL_REF、MAX_UPLOAD_BYTES | 禁止公开桶，上传失败可恢复 |
| 异步 | WORKER_CONCURRENCY、JOB_LEASE_SECONDS、REDIS_URL | 无 Redis 走数据库。租约需覆盖心跳间隔 |
| AI | AI_MODE、AI_SERVICE_URL、MODEL_SECRET_REF、EMBEDDING_PROFILE、AI_DAILY_LIMIT | OFF、MOCK、LIVE 显式选择，未批准外发默认 OFF |
| 扩展 | ENABLED_MODULES、SDK_API_VERSION、EXTENSION_CONFIG_REF | 声明必需的模块不兼容时拒绝候选。纯净社区组合不声明商业模块 |

### 7.2 发布与故障演练

| 风险 | 观测与验收 | 恢复步骤 |
|---|---|---|
| 重算积压 | 最旧任务年龄、失败次数、过时节点、截止未留档数 | 暂停非关键索引，恢复计算，证据不足的快照转人工 |
| 渠道异常 | 验证失败率、撤回待确认、迟到回执数 | 关闭受影响入口，按条目核验，再重试当前代次 |
| AI 不可用或成本异常 | 延迟、工具次数、费用、拒答率、无效引用数 | 禁用模型路由，保留规则查询，回退已验证配置 |
| 数据丢失 | 文件摘要、孤立版本、迁移号、最后可恢复时间点 | 隔离恢复数据库与对象，重建索引，验证撤权、跨空间拒绝和历史引用 |
| 扩展升级失败 | 启用失败、规则错误、旧版运行结果变化 | 按第 8.4 节检查数据、消息与权限，确定回切或向前修复 |

结构变更按新增字段 → 兼容读写 → 回填校验 → 切换读取 → 后续版本收缩执行，具体发布和回切顺序见[第 8 节](#section-8)。破坏性数据库变更不得和首次使用新字段同批。每次恢复演练记录数据恢复点、耗时、损失量、业务签收与剩余风险。生产前明确 RPO、RTO 和告警责任人。

性能测试建议先建可复现档位，如 1 万资产、10 万片段、20 个并发读用户、混合三组权限，另测导入与检索并发。记录机器配置、模型、预热、P50/P95、失败率和每次费用。该档位用于比较版本变化，不能据此承诺客户容量。质量与性能目标采用 02 第 6 节。

<a id="section-8"></a>

## 8. 按商业项目升级与恢复

### 8.1 三种清单与两个代次

| 记录 | 谁维护 | 用途 |
|---|---|---|
| `manifest.json` | 扩展作者 | 声明能兼容的范围、依赖、权限、能力和迁移命名空间。详见 04 第 2 节 |
| `assembly.lock.json` | 商业项目 CI 生成、项目维护者审查并提交 | 精确锁定一套可重建的代码制品和协议组合。生产只消费已经签收的组合，不在启动时求最新版本 |
| `deployment_record` | 发布流水线 | 记录实际环境、前后两个锁文件摘要、迁移水位、部署代次、证据、操作者、切换与回退结果。每次尝试追加，不覆盖历史 |

`deployment_epoch` 是一次部署中当前被允许写入的应用代次，回切时也递增。`binding_epoch` 是某个工作空间中某扩展启停、配置或激活绑定变化的代次。两个值均不得用制品版本号代替。工作空间还保留独立的 `policy_revision` 做授权复查。授权变更时提升空间修订号，影响单个成员时同步提升该成员修订号。部署代次由发布控制记录管理，灾备切换后重新发放比旧环境更高的代次或全新不可复用的围栏令牌。

#### 锁文件的最小结构示例

以下使用未来版本的假设组合演示教育项目目标状态。摘要、完整依赖树和环境数据按表中规则生成。本节 JSON 是可解析的投影，不能直接用作生产锁文件。

```json
{
  "lock_format":1,
  "project":"education-app",
  "app_version":"2.5.0",
  "platform":"1.4.0",
  "sdk_api":1,
  "contracts":{"http":1,"event":1,"job":1,"web":1,"ai":1},
  "components":{
    "platform-bom":"1.4.0","platform-runtime":"1.4.0","platform-starter":"1.4.0",
    "sdk-api":"1.4.0","contracts":"1.4.0","core-migrations":"1.4.0",
    "web-shell":"1.4.0","web-types":"1.4.0","api-client":"1.4.0","ai-runtime":"1.4.0"
  },
  "extensions":[{"key":"education","version":"2.1.0","migration_namespace":"edu"}],
  "schema_target":{"core":14,"edu":8},
  "schema_read_write":{"core":[14,14],"edu":[8,8]}
}
```

生产锁额外要求每项制品的不可变坐标与内容摘要、实际使用的 SDK 测试套件版本、Web 与服务端传递依赖锁摘要、各扩展 manifest 摘要、迁移历史校验清单、兼容矩阵和构建来源引用。缺失或校验不一致禁止部署。锁文件不含密钥、客户数据和实际运行身份。构建输出镜像在独立的发布记录中用 digest 绑定至锁文件摘要，避免自引用。`schema_read_write` 每一对值为闭区间，取实际运行组件共同支持的保守读写范围。若并非全区间兼容，改用明确版本白名单，禁止用最大最小值填平中间断档。

| 层次 | 运行时校验 | 不通过时 |
|---|---|---|
| 启动前 | 已签收的组合、模块注册键、组件摘要、协议和迁移历史 | 不执行 DDL，不改变活动环境 |
| 新实例就绪 | 与目标锁一致，数据库在允许读写范围，强制模块和关键配置都可用 | 新实例不接流量，旧实例保持服务或进入维护 |
| 请求和后台任务 | 当前部署、空间、策略、绑定和输入水位。写入或外部动作前再次检查 | 停止旧写入，区分可安全重试和需要人工核对 |
| 浏览器及 AI 回调 | 客户端协议、工具版本、会话和任务令牌都匹配，长会话重新鉴权 | 提示刷新，保留草稿。过期回调只留待核记录，不前推业务状态 |

就绪探针只对平台运维网络开放，公开健康响应只返回必要状态。项目级发版通过 CI/CD 操作，禁止把数据库升级能力交给工作空间管理员。`GET /api/v1/extensions` 返回本空间获准的键、能力、状态、配置和 binding_epoch。`POST /api/v1/extensions/{key}/preview` 预检不改变业务状态，只写预检记录与审计。输入 action、目标配置或其修订、期望当前修订，返回受影响对象摘要、阻断项和有时限的 preview_id。enable、disable 和 `POST /api/v1/extensions/{key}/configure` 均需有效预检、If-Match 和幂等键。结果涉及其他空间时不披露明细。

**确认时的并发校验**。预检以规范化输入生成 input_hash，对受影响对象的 ID、修订和事实水位按固定顺序生成 impact_hash。确认时先鉴权，再按同一幂等键查询已完成结果。首次执行锁定安装记录，按第 3.1 节校验 If-Match，缺失返回 428，版本过旧返回 412。再比较操作者、作用域、动作、输入、代次、过期时间、权限与影响范围。差异返回 `409 EXT_PREVIEW_STALE`，当前无权则返回 403。通过后在同一事务中消费 preview_id、更新状态与所有默认绑定指针并写审计或启动任务。异步启用时先只写 ENABLING 和任务，任务成功后再以期望代次原子切换指针。禁止部分能力提前生效。

### 8.2 升级顺序与数据迁移

默认使用本项目短维护窗口，优先保证已发内容、领取权限和数据可恢复性。只有同时通过新旧实例混跑测试的组合才允许无停写滚动升级。每次操作只指定一个 deployment_id，限制迁移账号只能连接该部署。

| 阶段 | 必做动作 | 成功证据或停止条件 |
|---|---|---|
| A 只读预检 | 检查来源锁、目标锁、完整依赖图、SDK 和协议、旧版写入兼容范围、历史规则、未完成外部任务、可用备份与容量 | 缺升级路径、在用对象仍需的旧执行器、校验摘要或迁移脚本时拒绝。明确能否回切 |
| B 预演 | 在无外发的隔离副本执行升级和回退。用相同输入双跑新旧规则 | 记录新增、丢失和改变的决定。未解释的授权、金额或数量差异阻断 |
| C 保护现场 | 暂停调度和业务写入，收回旧 Worker 租约，等待外部操作收敛。保存库、文件清册、配置、队列水位及撤权记录 | 外发结果不明的动作进入对账。紧急撤权仍由独立安全入口接收并持久记录 |
| D 扩展结构 | 取本部署迁移互斥锁，先执行 core 增量，再按声明依赖顺序执行各行业 schema 增量。记录每步校验值和结果 | 只允许已列入变更集的增量。失败停在可定位步骤，不盲重跑或清空历史 |
| E 回填与核验 | 分批、按稳定主键检查点回填，区分业务数据版本和表结构水位。核对行数、空值、外部引用、拒绝样例和冻结结果 | 未完成回填时禁用依赖新字段的功能。数据错误生成修复清单 |
| F 切换 | 新旧制品只允许一个写入代次。候选在只读模式通过就绪检查后，先授予新写入代次再切入口、Worker 与调度，刷新绑定缓存，逐项恢复流量 | 验证跨空间拒绝、撤权、一个端到端用例、旧任务续跑及另一项目持续正常 |
| G 观察与收缩 | 记录错误率、队列、旧格式使用情况和回切期限。另开变更移除旧字段或旧处理器 | 必须等回切窗口结束且无旧读写、积压事件、活跃引用或待恢复依赖。执行后撤销原有回切承诺 |

迁移按 `(deployment_id, namespace, migration_id)` 唯一登记，保留 checksum、from_level、to_level、state、checkpoint、applied_at、actor。已在任一环境执行的迁移脚本只可追加修复。版本号相同但 checksum 不一致立即失败。平台只管理 core，扩展只能变更自己的 schema。首期禁止跨命名空间 FK、视图、触发器、存储过程和共享可写业务表。跨域引用通过公开 ID 与完整性核对任务维护。迁移 SQL 显式限定 schema，运行角色无建表和创建函数权限，固定受信 search_path，参见 [PostgreSQL schema 文档](https://www.postgresql.org/docs/current/ddl-schemas.html)。

**切换时怎样阻止旧写入**。在每笔写事务中先对本部署的 `deployment_fence` 取共享行锁，校验当前运行实例获授的代次、活动锁摘要和允许写入标记，持有至提交。发布控制器排他更新同一行，等已进入的短事务结束后关闭常规写入。候选就绪后以新代次开放。旧实例不得自行读取最新代次冒充新实例。调用外部渠道前先持久化意图和租约，停写时清点未决意图。数据库锁无法取消已离开进程的网络请求，必须按第 8.3 节对账。

**维护期的紧急撤权**。首期可以由网关关闭相关下载与领取，运维通过单独授权的安全入口把撤权请求写入不随业务库回退的持久日志，按部署与请求 ID 去重。入口确认持久化后才返回已接收。恢复时先重放到权威权限表并验证撤权水位、入口拒绝、旧令牌失效及外部渠道处置状态，再开放对应访问。日志或应用不可用时维持阻断，升级与恢复均不得跳过这一步。

### 8.3 处理在途事件、历史规则和外部动作

业务事件使用第 4.3 节的受信来源标识与生产者版本。涉及外部副作用的事件还需关联 effect_id。需继续执行业务规则的任务还保存 binding_id、binding_epoch、payload_schema、source_revision。执行租约另记当前 deployment_epoch。消费者先懂旧、新两版再允许生产新版。未知消息版本隔离并告警，禁止按默认结构解析或当作成功。旧消息确需转换时用版本明确的纯转换器，保留原始事件 ID 与原始载荷。

- **业务事实**。例如已经发生的下载，不因版本切换被丢弃。按部署、空间、消费者、事件 ID 幂等记账。较旧状态不能覆盖较新修订。发现版本跳跃先回查权威事实。
- **可重算任务**。旧代次不得直接提交。新 Worker 重新取得租约，检查输入、原绑定和当前资格。可重建的查询使用新任务引用旧任务，避免把新版结果写入旧批次。过期导出或模型上下文不继续发出。
- **外部动作**。写操作按部署、空间、业务意图和目标修订保存唯一 effect_id。网络重试、切换和回切复用原 effect_id，不能靠换事件 ID 重新发放。已发出但未回执先查询外部状态，无查询能力则标 UNKNOWN 并人工核实。
- **历史重放**。历史快照按当时结果解释，并套用当前阅读授权。复算旧口径必须能定位原始输入、当时证据、行为实现与配置。缺一项只能展示授权范围内的保存结果。历史复算只读，禁止发送通知、改变资格或生成新的发放记录。

### 8.4 回切决策表

| 已发生的变化 | 允许动作 | 禁止事项 |
|---|---|---|
| 候选未接流量，尚无结构变化 | 丢弃候选，原环境继续 | 不重置数据库 |
| 仅新增兼容字段或索引 | 证明旧应用能读写当前 schema 且无新格式副作用后切回旧组合，保留新增结构 | 不能仅因版本号相近就假定兼容 |
| 已产生新版写入、事件、授权或外发 | 只有旧版经过双向验证能处理现存数据、权限与积压工作，且原制品仍安全时才回切 | 禁止盲目恢复旧库、无条件重发或恢复已撤销许可 |
| 不可兼容写入、已删列、旧版存在不可接受的安全缺陷 | 首选暂停受影响动作并向前修复。确需恢复时在隔离环境重放合法增量、撤权与外部结果，经业务和运维核对再切换 | 无恢复点与增量证据时不能承诺无损回退 |

**示例**。教育旧版支持 core 13–14 和 edu 7–8 的兼容结构，新版目标为 14 和 8。新增可空字段、保留旧写法且事件仍为 v1 时可预演回切。一旦写入只有新版理解的强制审批状态，哪怕表结构落在该区间内，也必须先修复或转换验证。销售项目的库和 Worker 不参与任何一步。上述数字为迁移示例，与第 2.2 节逻辑分组编号无关。

**一次发布的必留证据**。记录项目与环境、当前和目标锁摘要、备份定位、迁移水位、回填报告、在途动作对账、变更前后拒绝样例、对照项目连续探针、切换代次、回切最晚时间、风险负责人及最终结论。回切也生成新的审计记录。
