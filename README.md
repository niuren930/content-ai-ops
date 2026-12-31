# Content AI Ops

Content AI Ops 是一套可私有化部署的开源内容资产管理平台，帮助个人和团队整理文件、审核版本、控制领取权限，并在撤回后追踪外部副本和反馈。

## 第一次试用

在本机安装 Docker Compose v2，在仓库根目录打开一个新的 PowerShell 窗口。以下命令使用独立的试用项目和开发示例配置，端口只绑定本机。首次构建需下载镜像与依赖，请先确认 5173、8080、5432 端口空闲。

```powershell
$env:WEB_PORT = "127.0.0.1:5173"
$env:API_PORT = "127.0.0.1:8080"
$env:POSTGRES_PORT = "127.0.0.1:5432"
docker compose -p content-ai-ops-demo --env-file .env.example up -d --build --wait
```

1. 打开 [本地工作台](http://localhost:5173)，注册并登录，选择「创建个人空间」。
2. 点击「快速上传」，选择一份不含敏感信息的 TXT 文件，点击「上传并新建草稿」。等待扫描完成。
3. 在「内容库」搜索文件名，打开草稿查看原件。遇到重复提示或无法预览时，先到「上传记录」核对预检与扫描结果。

结束试用可在同一终端执行 `docker compose -p content-ai-ops-demo --env-file .env.example down`。命名卷会保留，下次启动同一项目可继续使用。常用参数见[本地启动](#本地启动)。

## 部署与版本边界

| 场景 | 当前验证范围 |
| --- | --- |
| 本地试用 | Compose 构建 API 与 Web，数据库使用 PostgreSQL 16。开发扫描器仅识别 EICAR，请只使用测试资料 |
| 源码开发 | JDK 21、Maven 3.9+、Node.js 22.13+。离线管理与演练使用 Linux 或 WSL、Python 3.11+ 和 Docker |
| 私有化部署 | 单实例、持久化本地文件卷、独立 clamd。配置生产凭据、入口 TLS、注册策略、就绪检查和备份后再进行上线验收 |
| 升级与恢复 | 当前数据库迁移至 V29。V28 → V29 及冻结备份回切有隔离演练，其他历史路径、共享存储和多副本切换需单独验证 |

[生产配置](deploy/production.env.example) · [运维监控](docs/performance-and-monitoring.md#实例接入与故障恢复) · [升级与回切](docs/upgrade-and-rollback.md) · [备份恢复](docs/backup-and-acceptance.md) · [浏览器验收](docs/browser-acceptance.md) · [参与开发](CONTRIBUTING.md) · [安全报告](SECURITY.md)

## 需求与开发基线

- 当前范围与优先级：[核心 MVP 需求规格书 v0.1](docs/内容资产与AI运营平台-五份研发文档-D1.1/open-source-core-mvp-requirements-v0.1.md)。
- 任务、依赖和关闭条件：[v0.1 开发任务清单](docs/内容资产与AI运营平台-五份研发文档-D1.1/open-source-core-v0.1-development-task-list.md)。任务编号默认指这份清单。
- 业务规则补充：同目录的 02 平台 PRD；长期架构与扩展边界参考 03/04；教育专用规则按 05 留在私有模块。
- 实施前偏差：[对照分析](docs/implementation-gap-analysis.md)；修复状态与待办：[开发进度](docs/development-progress.md)；术语：[CONTEXT](CONTEXT.md)。

原五份规划与新增 MVP 的同名版本和任务编号存在差异。当前以新增 MVP 规格及其任务清单作为执行基线，冲突需显式记录。旧 README 中的“D3 文件扫描”是历史工程标签，不代表新计划的 D3“计划和制作”已完成。

## 已包含的基础能力

- `server/`：Spring Boot 3.4、Java 21 API 骨架；
- `web/`：Vue 3 + Vite 前端壳；
- [中文接口文档](contracts/openapi.yaml)：OpenAPI 3.1 契约，包含接口规则、请求参数、响应和模型字段说明；
- `server/src/main/resources/db/migration/`：PostgreSQL/Flyway 基线迁移唯一来源；
- `docker-compose.yml`：PostgreSQL、API 和 Web 本地环境；
- `.github/workflows/ci.yml`：后端单测与 PostgreSQL 集成测试、前端 lint/类型检查/测试/构建、OpenAPI 校验和容器构建；
- `scripts/reset-test-db.ps1` / `scripts/reset-test-db.sh`：测试库重置和迁移入口。
- 身份与空间：Sa-Token 登录、注册、工作空间、成员角色组合、停用、并发配置保护和审计；管理身份不默认授予正文权限。
- 文件存储：空间内单文件上传、SHA-256 自动去重、资产文件关联、鉴权下载、撤回关联检查和本地存储适配器。
- 文件处理：事务性 Outbox、幂等处理任务、定时 Worker、文件安全状态机、扫描端口与感染文件下载隔离。
- 上传导入：独立上传批次与上传任务、服务端扩展名/大小/类型一致性/加密/空间配额/重复候选/存储摘要预检、失败项单项重试、批次详情与取消、队列组合筛选、确认动作与幂等；CSV 字段映射、逐行预览与确认，按批次内 `file_key` 匹配文件并输出新建、追加、关联、跳过、待补证据和失败对账。
- 版本与审核：内容/文件快照、来源许可、独立审核与退回重交、许可核验与撤销、当前正式版指针、版本级受控下载和审核历史。
- 计划与制作：内容准备计划与不可变需求修订、覆盖批次和排除原因、持续缺口与制作预占、独立制作单、不可变稿件版本、接单/退回/重交/取消、逐项审核和发布入库。
- 发布与领取：发布清单不可变修订和版本锁定、人工渠道回执、显式受众组、开放窗口受控领取、查看/下载/确认使用证据、版本或清单撤回联动和外部副本处置。
- 反馈与导出：绑定版本和领取场景的使用反馈、分流、转修订或下一轮需求、关闭/不采纳/重开，以及按当前权限裁剪的基础业务摘要、业务明细和文件 SHA-256 清单。
- 通用交互：离线与恢复提示、临时故障后的会话重试、读取失败与冲突的查询出口、成功/错误分开播报、跳过导航和当前页焦点、键盘可达的宽表格及窄屏操作栏；真实 Chromium 业务流覆盖桌面和 320 像素窄屏，人工读屏继续按 FE-008/QA 推进。
- 备份与验收：Python 标准库管理工具保存 PostgreSQL 转储、全部本地文件及完整性清单；恢复至空数据库和新目录后核对迁移、全表行摘要、空间数量与实际字节。一键合成验收贯通上传、CSV、覆盖、制作返工、整包发布、领取、撤回、反馈和双实例恢复，入口见[操作手册](docs/backup-and-acceptance.md)。

- 浏览器验收：`web/` 中执行 `npm run test:browser`，自动启动全新 PostgreSQL、真实 API 与生产 Web，串行验证核心业务、双空间授权及键盘/离线/冲突交互；保留截图、轨迹和请求追踪。前置安装、完整断言与报告边界见[浏览器验收手册](docs/browser-acceptance.md)。

## 在线预览与连续浏览

在「内容库」点击列表小图或网格封面，按当前页顺序浏览每份内容的代表附件。点击标题仍进入内容详情。在详情的文件列表点击「预览」，可切换这份内容中已加载且可读的附件。使用方向键、底部缩略图或前后按钮翻页，按 Esc 关闭。浏览图片时可横滑切换、双击放大、拖动、旋转，按 0 恢复。

- **图片**　PNG、JPEG 的缩略图由本地服务按需生成，最长边为 480 像素。目录不请求原件，无法生成小图时展示格式标识。
- **文档**　TXT、Markdown 和 CSV 按纯文本展示前 128 KiB。DOCX 正文、XLSX 首张工作表、PPTX 前 20 页仅提取文字，最多 64,000 个字符，不重现排版或执行公式。复杂或超限文档请下载查看。
- **媒体**　PDF 依赖浏览器内置阅读器，MP3、MP4 依赖浏览器解码。除纯文本外，单份预览上限为 64 MiB。音视频需先完整读取，不提供分段播放。
- **权限**　同时需要当前空间的内容与文件读取权限。服务端按资产与文件关联重新核对可见范围、许可、撤回与扫描状态，记录预览审计。文件不会发送到第三方预览服务。

## 团队目录与快速查找

进入「内容库」后，从左侧选择团队目录，手机上先展开「目录与整理」。选择上级目录会同时列出直属子目录的内容。点击上方面包屑可以返回上级。新建行业空间时会自动生成两级目录，已有空间可手动新建。模板变更不会重排旧内容。

- **归类**　选择「批量整理 → 团队归类」，每次最多处理 100 份内容。每份内容只能归入一个团队目录，个人归类独立保存。在团队目录内快速上传或创建草稿会尝试自动归类。移出或删除目录均保留内容，删除上级前须先删除子目录。
- **标签**　在「批量整理」内选择「添加标签」或「移除标签」。标签对有权读取该内容的成员可见，不改变正式版本的标签快照。点选标签可以精确筛选，再次点击或移除筛选即可恢复。
- **查找**　支持标题、分类标签、可读文件名的字面片段，可组合发布状态和文件扩展名筛选。无文件读取权时仅检索标题和分类标签。星标收藏和最近访问按工作空间、账号分别保存，权限收窄后不会继续显示不可见内容。

### 团队目录权限

浏览目录需要资产读取权。成员管理员可在根目录指定一个受众组，子目录继承该限制。留空时所有拥有资产读取权的成员均可浏览。空间级资产写入者可以维护公共目录，有成员管理权的资产读者可维护受限目录。团队归类和标签操作还要求对所有选中内容有读写权限，移动时也会检查原目录、目标目录是否可见。

**目录受众仅控制目录浏览。** 已具有资产读取权的成员仍可能通过全部内容、标签、搜索或原链接访问资产。归类不会授予或撤销资产、附件和领取权限。需要限制内容本身时，请配置成员权限和数据范围。

## 个人内容整理

打开「内容库 → 我的文件夹」可以新建或重命名文件夹。目录按账号和工作空间独立保存，同一份内容对每位成员可有一个归类。在文件夹内快速上传或创建空白草稿会尝试自动归类。若归类失败，可在「全部内容」中找到已创建的草稿，不必再次上传。

- 「我创建的」按资产创建人筛选，「未归类」只看本人未放进文件夹的内容。标题搜索、发布状态和排序可与目录一起使用。
- 点击「批量整理」后可以跨页勾选，切换列表和网格会保留选择。每次最多移动 100 份内容，可直接新建目标文件夹，或选择「未归类」移出。若任一内容已不可见，整批不保存。
- 拥有资产读取权即可整理个人目录。删除文件夹只解除自己的归类，不会删除共享文件、版本或其他成员的目录。个人目录不授予额外权限，不支持嵌套或团队共享。

## 工作空间模式

首次登录后，可从以下三种方式开始使用。

- **创建个人空间**。点击后创建名为「我的空间」的简洁空间，同时为自己分配所有者和制作人角色。进入首页即可快速上传文件。
- **创建团队空间**。填写名称后选择功能，默认使用团队协作模式。创建人默认仅管理空间，需要上传时勾选「我也要上传和制作内容」。已有空间可以从首页的「新建其他空间」继续创建。
- **加入已有团队**。收到邀请后在首页确认加入，无需另建空间。若未收到，请让管理员在「设置 → 成员与权限 → 邀请管理」中使用你的注册用户名发出邀请。

首页可按标题、分类标签和可见文件名搜索当前空间的内容，查看最近添加的文件和待办。导航按实际权限显示，手机端较多的协作功能收在「更多」中。进入「设置 → 成员与权限 → 角色管理」可查看内置角色的职责，也可以从空白或内置权限模板新建角色。

### 行业模板与场景初始化

在首页展开「创建团队空间」或「新建其他空间」，先选场景，再填名称。确认预览后点击「创建」即可进入新空间。通用团队沿用简洁、团队协作和企业治理三档模式。「自定义」从基础内容库开始，可逐个开启模块。

| 场景 | 推荐流程 | 上手示例 |
| --- | --- | --- |
| 教育培训 | 计划、制作审核、分发、反馈 | 教研负责人安排课程，招生顾问领取材料 |
| 电商运营 | 计划、制作审核、分发、反馈 | 商品设计师制作上新素材，店铺客服反馈 |
| 连锁零售 | 计划、分发、反馈 | 区域督导安排活动，门店店长领取物料 |
| 新媒体运营 | 计划、制作审核、反馈 | 选题主编安排任务，审校编辑检查稿件 |

- 展开「调整功能和角色」可勾选要复制的角色，查看职责与数据范围。角色创建后由管理员分配，分组建议不会自动建立受众关系。首页会按当前有效权限提示下一步。
- 想先试用时，同时勾选制作人和示例选项。系统仅创建带 `[示例]` 前缀的标题草稿，不附带文件、不发布。后续可在内容库上传自己的材料。
- 「另存为本机模板」仅在当前账号和浏览器中保留功能与预设角色组合。再次套用需要重新选择个人授权和示例。删除本机组合不会删除已建空间。
- 开源部署可按[行业模板扩展说明](docs/workspace-templates.md)添加场景。

### 自定义角色与数据范围

拥有成员管理权限的管理员可在当前空间新建、复制、编辑和停用角色。例如，给剪辑师选择「本人及受派」，勾选资产和文件读写、制作单读取及执行，再从成员列表或邀请管理中分配。成员最多关联 8 个角色，邀请最多指定 7 个。成员管理权仅由内置管理角色授予。

- 「本人及受派」按具体业务限定本人创建、上传、领取、提交或受派的数据。「整个空间」仅扩大本角色勾选操作的范围，仍需遵守分派、禁止自审、受众和发布规则。暂不支持按部门或文件夹授权。
- 多个角色按操作合并范围。例如，全空间资产读取与个人资产写入组合后，仍只能修改本人范围内的资产。成员显式禁止项和空间功能开关优先。
- 修改角色后，关联成员从下次请求起使用新授权。刷新空间可同步导航。停用角色会保留成员关联，恢复后重新生效。包含已修改角色的待接受邀请须重新签发。若角色已停用，请撤销邀请并重新选择角色。删除前先移除成员及邀请引用。

### 受众组与批量分配

1. 在「设置 → 成员与权限 → 受众组」选择已有组，或点击「新建组」填写名称，例如「华东门店」。组名区分大小写，不能含英文逗号。
2. 点击「添加成员」，按姓名、账号或角色筛选，勾选并核对名单。每次最多调整 100 人，选本页只选择当前页可操作的成员。移出时直接在组内名单勾选。每批只改一个组，任一成员版本过期则整批不生效，刷新名单后重新选择。
3. 邀请和配置单个成员时可选已有组，也可手填多个名称。具备计划管理权限的用户可在计划的「目标受众」中查找组名，建议最多返回 20 个名称，不含成员和人数。

分组由已保存的成员关联生成。移出最后一位成员后组名从目录消失，计划、清单及待接受邀请中的原名称保持不变。之后重新使用同名组，会再次匹配该名称的清单。分组不授予操作权限，查看和领取仍受角色、空间开关、清单状态、开放时间和内容许可限制。

| 模式 | 预设开启的功能 |
| --- | --- |
| 简洁 | 内容库、上传记录、空间管理和审计，仍按角色授权 |
| 团队协作 | 在简洁基础上开启计划与缺口、制作与审核、发布与领取、使用反馈 |
| 企业治理 | 在团队协作基础上开启数据导出 |

管理员可在「设置 → 系统设置 → 模式与功能」调整组合。制作与审核、发布与领取均依赖计划。停用模块将阻止对应操作，保留已有数据、成员角色和显式拒绝项。其他已打开的会话可刷新空间以同步导航。原有空间和未指定模式的创建请求默认沿用企业治理。资产审核、许可和文件安全规则始终保留。

## 快速上传与空间内分享

- 同时拥有文件写入、资产读取和资产写入权限的成员，可在「首页」或「内容库」点击「快速上传」，拖入多个文件后选择「上传并新建草稿」。每个通过预检的新文件按文件名生成一份草稿，去掉最后一个扩展名。草稿不会自动发布。
- 遇到重复文件、隔离或登记结果不明确时，到「上传记录」核对任务。需要关联已有资产或通过 CSV 补充信息时，可直接选择「开始上传并预检」，随后再确认登记。
- 在上传结果、资产列表或详情点击「分享」，复制资产链接或使用浏览器支持的系统分享。链接始终指向当前资产，接收者需登录并具有相应访问权限。文件仍需通过安全扫描。团队使用时请从成员可访问的部署地址分享，`127.0.0.1` 仅供本机访问。
- 具备资产读写权限的创建人或运营负责人可重命名尚无正式版本的普通草稿。改名保留原始文件名和分享地址，发生编辑冲突时请先刷新并核对最新标题。

## 本地启动

使用 Docker Compose 启动全部服务时，构建工具由镜像提供。已有 `.env` 时保留原配置，复制前请检查文件是否存在。

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
docker compose up --build
```

启动后：

- API 配置与版本见 `http://localhost:8080/api/v1/health`。
- 部署入口通过 API 端口检查 `/actuator/health/readiness` 决定是否接入流量，通过 `/actuator/health/liveness` 检查进程存活。详见[实例接入与故障恢复](docs/performance-and-monitoring.md#实例接入与故障恢复)。
- API Actuator：`http://localhost:8080/actuator/health`
- Web：`http://localhost:5173`
- PostgreSQL：`localhost:5432`
- API 文件存储：Docker 数据卷 `api-data` 挂载到 `/app/data`，默认对象目录为 `/app/data/files`

本地直接运行 API 时，可通过以下环境变量调整文件存储：

- `CONTENT_AI_OPS_STORAGE_ROOT`：对象目录，默认 `./data/files`；
- `CONTENT_AI_OPS_MAX_FILE_SIZE`：单文件上限，默认 `25MB`；
- `CONTENT_AI_OPS_MAX_REQUEST_SIZE`：multipart 请求上限，默认 `26MB`。
- `NGINX_CLIENT_MAX_BODY_SIZE`：Web 容器 Nginx 请求体上限，默认 `26m`，不得小于 `CONTENT_AI_OPS_MAX_REQUEST_SIZE`。
- `CONTENT_AI_OPS_PROCESSING_ENABLED`：是否启用后台异步处理调度，默认 `true`；
- `CONTENT_AI_OPS_PROCESSING_POLL_INTERVAL_MS`：Worker 轮询间隔，默认 `1000`；
- `CONTENT_AI_OPS_TASK_LEASE_SECONDS`：任务租约时间，用于回收僵死任务，默认 `300`；
- `CONTENT_AI_OPS_MALWARE_SCANNER` 默认 `signature`，仅识别 EICAR 测试签名。`prod` 和 `production` 必须使用 `clamav` 且启用后台调度。
- `CONTENT_AI_OPS_CLAMAV_HOST` / `CONTENT_AI_OPS_CLAMAV_PORT` / `CONTENT_AI_OPS_CLAMAV_TIMEOUT_MS`：`clamav` 模式下的 clamd 连接参数。
- `CONTENT_AI_OPS_MULTIPART_MAX_FILE_SIZE`：HTTP multipart 单文件解析上限，默认 `26MB`，须不小于 `CONTENT_AI_OPS_MAX_FILE_SIZE`；业务上限与解析上限之间的文件会由服务端生成 FAILED 上传任务并返回限制值，超过解析上限由容器层返回 413 并提示限制值；
- `CONTENT_AI_OPS_UPLOAD_ALLOWED_EXTENSIONS`：上传扩展名白名单，逗号分隔且不含点号，默认 `pdf,docx,xlsx,pptx,txt,md,csv,png,jpg,jpeg,mp4,mp3`；仅预检器内置支持的扩展名可被接受；
- `CONTENT_AI_OPS_UPLOAD_WORKSPACE_QUOTA`：单个工作空间已存文件总大小配额，支持 `MB`/`GB` 单位，默认 `10GB`；超限上传任务进入失败状态并返回限制值。
- `CONTENT_AI_OPS_IMPORT_MAX_ROWS`：单次 CSV 导入允许的最大数据行数（不含表头与空白行），默认 `1000`；超过时拒绝整份 CSV。

API 成功响应统一为 `{ code, message, data, requestId }`，业务结果位于 `data`；错误响应使用统一的 `type/title/status/detail/requestId` 结构，类型为 `application/problem+json`。

## 后端开发

```powershell
Set-Location server
mvn test
mvn -Pintegration verify
mvn spring-boot:run
```

`mvn verify` 运行单元测试、Spotless 和 ArchUnit；`mvn -Pintegration verify` 额外启动 Testcontainers PostgreSQL，执行 Flyway 迁移、认证、租户隔离和乐观锁集成测试，要求本机 Docker 可用。

后端采用模块化单体、六边形架构（端口与适配器）：

- `interfaces/rest` — HTTP 适配器：`*Controller` + `dto`，只做协议转换，不含业务逻辑；
- `application` — 应用层：`*Service` 编排用例与事务边界；
  - `application/port/in` — 入站依赖：`CurrentUser`；
  - `application/port/out` — 出站端口：`*Repository`、`SessionPort`，由基础设施层实现；
  - `application/context` — 显式请求元数据 `RequestMetadata`；
  - `application/error` — 应用失败类型，由 REST 异常处理器映射为 HTTP 问题响应；
- `domain` — 领域层：聚合根（如 `Asset` 含状态机）、值对象、枚举，不依赖任何框架；
- `infrastructure` — 基础设施层：
  - `persistence/entity` — MyBatis-Plus 持久化实体（`*Entity`）；
  - `mapper` — MyBatis-Plus `*Mapper` 接口；
  - `persistence/repository` — 出站端口实现（`*RepositoryImpl`）；
  - `security` — Sa-Token 适配器（`SaTokenCurrentUser`、`SaTokenSessionAdapter`）与请求上下文过滤器。

依赖方向只能向内：`interfaces → application → domain`，`infrastructure` 实现端口后注入。Controller 不得直接依赖 Mapper 或持久化实体。上述规则由 `ArchitectureTest` 中的 ArchUnit 规则强制校验（显式调用 `rule.check()`，不依赖 ArchUnit 的 JUnit 引擎）。

请求 ID 与 trace ID 只在 HTTP 边界通过 `RequestContextFilter` 进入线程上下文，应用用例显式接收 `RequestMetadata`；权限校验返回 `WorkspaceContext`，后续仓储访问与审计都从该上下文取 `workspaceId` 和操作人，避免隐式租户状态。

权限矩阵集中在 `domain/workspace/WorkspaceRole`。新增权限时须在 `WorkspacePermission` 登记，在对应角色上声明，并在 `WorkspaceFeature.enabledFor` 明确所属模块。

### API 约定

- 工作空间资源统一嵌套在 `/api/v1/workspaces/{workspaceId}/...` 下；
- 所有列表接口统一接收 `page`（从 0 开始）与 `size`（1–100），返回 `{ items, page, size, hasMore }`；
- 业务错误统一返回 RFC 9457 Problem Details，错误码位于 `code` 字段；
- 修改 API 时必须同步更新 [中文接口文档](contracts/openapi.yaml)。在 `web` 目录执行 `npm run lint:openapi`，先检查中文说明完整性，再执行 Redocly 契约校验，CI 同步执行。

### 成员与内容权限

- 创建个人或团队空间时请确认“工作空间时区”，默认采用本机时区。内容库和上传筛选使用空间时区，详情在跨时区时额外显示本机时间。上传筛选包含结束时刻，许可及领取窗口不含结束时刻，清单开放时间以清单显示的时区为准。
- 未选择兼任制作人时，创建空间后初始角色只有 OWNER，允许管理成员和审计元数据。需要操作内容时，在“成员与权限”中明确为自己或其他成员分配 OPERATOR、PRODUCER、REVIEWER、PUBLISHER 或 VIEWER 等业务角色。
- OWNER/ADMIN 不默认拥有正文权限；PRODUCER/OPERATOR 不拥有发布和撤回权限。CONSUMER 不拥有后台原文件读取权，后续通过受控领取访问。
- `GET /api/v1/workspaces/{workspaceId}/members/me` 返回自己的角色、当前操作权和 `lockVersion`。
- 添加成员支持原 `role` 或新 `roles` 数组，两者只能提供一个。直接添加已注册账号立即生效，同时清除该账号在此空间的待处理邀请。
- 也可在“成员与权限”中选择“邀请成员”，填写已注册用户名、角色和受众组。受邀人登录后在“首页”中确认加入。邀请有效期为 7 天，可撤销或按原角色的最新权限重发，重发后旧邀请失效。接受时复核签发人的管理权限，不支持匿名链接或邮件投递。
- `PUT /api/v1/workspaces/{workspaceId}/members/{userId}` 同时提交 `roles`、`status` 和读取到的 `lockVersion`。过期配置返回 409；不能停用最后一名有效管理员，不能通过此接口转移 OWNER 身份。
- `PUT /api/v1/workspaces/{workspaceId}/members/{userId}/audiences` 显式替换成员的发布受众组；未分配受众组的内容使用者不能领取任何内容。
- 成员停用与角色撤销在下一次服务端空间请求生效。制作人只可写本人创建的资产与提交文件，审核人只可读审受派版本；运营、发布和只读负责人的显式角色提供空间范围读取。只读角色与制作角色组合不会扩大制作范围。成员可配置 deniedPermissions，拒绝优先于全部角色组合。自定义对象授权仍待实现。

### 文件接口

- `POST /api/v1/workspaces/{workspaceId}/assets/{assetId}/files`：`multipart/form-data` 上传单个文件并幂等关联到资产；
- `GET /api/v1/workspaces/{workspaceId}/assets/{assetId}/files`：分页查询资产关联文件；
- `GET /api/v1/workspaces/{workspaceId}/files/{fileId}/content`：鉴权下载文件，强制以附件和 `nosniff` 返回；
- 同一工作空间内文件按 SHA-256 去重；同一资产重复关联同一文件保持幂等；
- 上传仅关联状态为 DRAFT 的资产候选文件池，历史 PUBLISHED/WITHDRAWN 资产仍禁止追加。新流程的版本内容与文件集合独立冻结，新候选文件不改变旧版本。
- 被撤回资产的文件列表拒绝读取；原 fileId 下载要求仍有同空间未撤回资产关联。同一文件被另一独立资产合法复用时，保留该资产的内部取用。
- 文件对象保存内容元数据与处理状态；上传后的安全扫描由异步 Worker 推进，正文解析和向量处理留待后续阶段。

### 文件安全处理

- 文件上传事务同时写入 `outbox_event`，由后台 Worker 原子领取并幂等创建 `SECURITY_SCAN` 任务；
- 文件安全状态按 `NOT_SCANNED → SCANNING → CLEAN/INFECTED` 流转，扫描异常进入 `SCAN_FAILED` 并按退避策略重试，最多 3 次；
- 默认 `signature` 只用于开发和测试。生产请复制[生产环境示例](deploy/production.env.example)到仓库外的私有文件，替换数据库口令和外部 clamd 地址。确认宿主机变量没有覆盖预期值，使用 `docker compose --env-file <私有文件> config -q` 校验配置。示例仅映射回环地址。运维需配置 TLS、注册入口策略、病毒库更新及 `api-data` 和 `postgres-data` 的持久化与备份。Compose 不提供 clamd。
- 先停旧实例和备份，升级至 V28 后再启动 API 和 Web。启用 `clamav` 会把非墓碑、缺少可信引擎或时间的 `CLEAN` 文件重置为待扫描。复扫完成前禁止读取正文。不能混跑新旧引擎。为首次批量更新和复扫预留停机窗口与队列容量。
- 生产启动前确认原件根目录已挂载且应用可读写。数据库或原件卷异常时实例停止就绪，运行中的流量摘除须由部署入口执行。外部扫描引擎离线时暂停领取，恢复后继续处理待扫描任务。`/api/v1/health` 只显示配置，不探测病毒库。通过任务监控查看空间最近扫描时间、积压和失败。发现终态失败时先恢复扫描服务，再由有权限的成员重新上传同一文件触发重试，确认状态与审计。上线前按[优化任务清单](docs/optimization-plan.md)验收。
- 扫描结果写入系统审计 `FILE_SECURITY_SCAN`；仅 `CLEAN` 文件允许下载，扫描中返回 `409`，`INFECTED`/`SCAN_FAILED` 返回 `403`；
- 因扫描器故障进入终态失败的任务，在新上传事件到达时会重置并以新配置重新入队扫描；
- 前端文件表展示安全状态，并提供“刷新状态”按钮获取 Worker 处理后的最新结果。

### 上传队列与预检

“上传记录”页面支持多选或拖拽上传文件。文件先独立上传为上传任务并执行服务端预检，上传成功只写入暂存存储，不代表资产已登记、已审核或可发布：

- 上传队列使用 POST /upload-jobs/prepare 登记任务、POST /upload-jobs/{jobId}/start 开始、POST /upload-jobs/{jobId}/content 传输，GET /upload-jobs/{jobId}/phases 查看阶段历史。prepare 需要幂等键，浏览器显示真实字节进度并支持取消当前文件、暂停后继续剩余队列。网络进度完成后仍须等待预检，失败重试重新提交完整文件；网络中断可通过 POST /upload-jobs/{jobId}/interrupt 即时收敛为可重试失败；阶段三十分钟未推进的遗留任务由后台恢复为失败。
- GET/PUT /api/v1/workspaces/{workspaceId}/upload-policy 查看或配置允许扩展名、单文件字节上限和空间配额；管理员在系统设置中配置，空间限制不能超过部署能力。取消批次封闭后不再接受新上传或重试。
- `POST /api/v1/workspaces/{workspaceId}/upload-batches` 创建上传批次，`GET /upload-batches` 分页查询本人可见批次；`POST /upload-jobs`（multipart `file`，可选查询参数 `batchId`）上传单个文件并同步预检；
- 预检重新计算大小与 SHA-256，检查扩展名白名单、单文件上限、空文件、服务端内容类型探测与声明 MIME 一致性、加密文件、工作空间配额和同空间同摘要重复候选，并在写入存储后回读核对摘要；
- 兼容同步入口返回预检结果；页面使用的准备后传输流程持久化 `QUEUED` / `RETRYING`、`UPLOADING`、`UPLOADED`、`CHECKING`，随后收敛为待确认、失败或取消等状态；
- 预检通过为 `READY_FOR_CONFIRM`，失败为 `FAILED`，加密或类型不一致等风险文件为 `QUARANTINED`，任务保留具体原因或限制值；
- `GET /upload-jobs` 支持按上传人、状态、批次、文件类型（扩展名）、失败原因代码和创建时间范围组合分页筛选，`GET /upload-jobs/{jobId}` 返回详情与关联文件当前安全状态；受派范围成员只能访问本人上传的任务，指定其他上传人时返回空页；
- `POST /upload-jobs/{jobId}/confirm` 支持 `CREATE_ASSET`、`LINK_EXISTING`、`APPEND_VERSION`、`SKIP`：新建草稿资产并关联文件、关联到指定草稿资产、关联并创建仅引用该文件的草稿版本或跳过；同一动作重复确认返回首次结果，不同动作或不可确认状态返回 409，隔离或安全扫描失败的文件不能确认；
- `POST /upload-jobs/{jobId}/cancel` 取消未确认任务，不删除已存储文件，也不影响已确认入库的资产与版本；
- `POST /upload-jobs/{jobId}/retry`（multipart `file`）仅重试 `FAILED` 或 `QUARANTINED` 任务：保持原任务失败历史不变，使用替换文件自身文件名在同一批次重新执行完整预检，生成通过 `retryOfJobId` 指向原任务的新任务；原任务已有待确认或已登记重试任务时返回 409，不创建资产或版本；
- `GET /upload-batches/{batchId}` 返回批次详情与当前可见任务的状态汇总数量，`POST /upload-batches/{batchId}/cancel` 取消批次内待确认、失败和隔离任务，保留已确认登记任务及已入库资产，重复调用保持幂等并返回对账数量；
- 确认后的文件继续走既有安全扫描、版本、许可与审核流程。

CSV 批量导入位于同一页面“CSV 批量导入”区域：

- `POST /import-jobs`（multipart `file`，必填查询参数 `batchId`，可选 `mapping` JSON 字段映射）上传 UTF-8 CSV 并生成逐行预览；表头支持模板列名和中文别名，`file_key` 仅匹配指定批次内待确认或已登记的文件名，禁止路径和外部地址；`external_key` 或 `file_key` 重复、列数不一致等按行失败，不阻断其他行；
- 预览逐行返回原始物理行号、匹配文件、缺失必填字段与证据字段、同摘要重复和同名异文候选、建议结果（`CREATE_ASSET`、`APPEND_VERSION`、`LINK_EXISTING`、`PENDING_EVIDENCE`、`FAILED`）以及确认后计划写入对象；业务日期按工作空间时区解析，结束日包含当天并转换为次日零点 UTC；
- `GET /import-jobs` 与 `GET /import-jobs/{importJobId}` 分页查询或读取导入详情；受派范围成员只能访问本人创建的导入任务；
- `POST /import-jobs/{importJobId}/confirm` 可按行覆盖动作与目标草稿资产，未提交的行沿用预览建议：新建草稿资产与草稿版本、追加草稿版本、关联草稿资产，或跳过并取消待确认上传任务；缺少来源或许可证据时仍可写入草稿但结果记为 `PENDING_EVIDENCE`；确认后新建、追加、关联、跳过、待补证据和失败数之和等于输入行数，同一选择重复确认返回首次结果，选择不一致返回 409；
- `GET /import-jobs/{importJobId}/errors.csv` 在预览、确认结果和导入历史中均可下载。只输出失败或待补证据行，保留原始行号、错误说明及修复建议。UTF-8 附件对可触发公式的前缀加单引号，未发现问题时只有表头。当前预览不提供行内容编辑。

### 任务监控与性能验收

在“审计记录”点击“查看监控”，可核对空间文件配额、上传失败与重试、中继和安全扫描积压、租约超时及最近 24 小时审计结果。通过请求 ID 或链路 ID 追查任务。接口 `GET /api/v1/workspaces/{workspaceId}/operations/metrics` 需要 `WORKSPACE_VIEW_AUDIT`。

打包后从仓库根目录运行 `python3 scripts/run_performance.py`，自动创建隔离 PostgreSQL 和 API，校验 1000 个资产、100 名成员、50 人并发读取下列表和详情各自的 P95。运行要求、实测数据、容量告警与脱敏范围见[监控操作与性能基线](docs/performance-and-monitoring.md)。

### 创建重试与请求追踪

- POST /assets、POST /upload-batches 与 POST /import-jobs 可提交 UUID 格式的 Idempotency-Key；键在空间、主体和操作内独立。同参重放返回原对象当前状态，异参返回 409；每次重放重新校验当前授权，失败和回滚不消耗键。省略键保留旧行为。
- Web 对上述创建操作保留重试键；网络结果未知或网关错误最多自动重试一次，页面内相同输入的手动重试沿用原键。调用方应保存未知结果命令的键，不能用新键推断旧请求没有成功。
- 全部请求支持 X-Request-Id 与 X-Trace-Id，同名响应头返回服务端采用值。上传的原请求和链路标识写入事件、扫描任务及后台成功/失败审计，普通重试保持关联。
- V20 增加回执与追踪字段；部署须先迁移并升级 API，再升级 Web，旧服务端不能提供新创建重试保证。其他接口继续遵守自身幂等或并发版本规则。

### 文件归档、恢复与保留策略

- 内容资产页提供文件状态分页、归档、恢复与删除保护检查；成员页可配置空间保留策略。生命周期与上传和安全状态分别显示。元数据读取仍保护制作单暂存文件；归档与恢复按当前资产归属重新鉴权，历史上传身份不能保留转派或角色降级前的范围。
- POST /files/{fileId}/archive 和默认 DELETE /files/{fileId} 只业务归档；归档保留字节和配额。被冻结版本、稿件、清单或反馈引用的文件拒绝全局归档。归档文件不能下载、重传复用或新建业务引用。
- POST /files/{fileId}/restore 先回读核对字节大小和摘要；失败保留归档状态。恢复不改变安全、许可、版本或上传任务。
- GET/PUT /file-retention-policy 管理保留策略，默认三十天并关闭物理清理，范围 1–36500 天；从创建和最近归档较晚时刻起算，不自动删除。
- 开放物理清理前须在目标卷复演恢复，预留并发清理副本空间。存储根目录的 `.pending-purge` 随原件持久化，禁止手工清空或对外提供访问。异常退出后先让单个实例完成启动对账，再按[冷备份说明](docs/backup-and-acceptance.md)处理。
- POST /files/{fileId}/purge 要求管理员兼具内容写权限、对象范围和二次确认，保留期届满且没有任何业务、审计、处理任务或事件引用才可能清理。正常上传对象已有引用，不能通过取消任务或归档规避保护。成功保留不可恢复的元数据墓碑，之后相同摘要重新上传使用新身份与存储修订。

### 版本、许可和审核

资源中心选中资产后，可在“版本、许可与审核”登记独立版本。确认登记将选中文件标记为 IMPORTED；安全检查与正文处理状态独立保存。版本创建须携带 UUID 格式 `Idempotency-Key`，重试同一内容返回同一版本，不重复入库。

新接口位于 `/api/v1/workspaces/{workspaceId}/assets/{assetId}/versions`：

- GET/POST：按范围分页查看版本、确认不可变快照；新稿引用旧稿 ID，不覆盖旧内容。
- `/{versionId}/submit`：选择有效且非制作人本人的审核人。
- `/{versionId}/review`：逐项检查必需验收项，通过或填写原因退回；修订另建新版本。
- `/{versionId}/license`：发布负责人核对完整来源、证据、用途、受众、渠道、地域和期限，追加通过/不通过/撤销记录。
- `/{versionId}/publish`：须审核通过、许可已核验且覆盖完整目标窗口、文件已登记并扫描通过；发布为内容入库，尚不向受众开放领取。
- `/{versionId}/withdraw`：带原因撤回确定版本，清除匹配的当前正式版指针，不自动回退到旧版。
- `/{versionId}/decisions`：分页查询审核项、意见及许可核验历史。
- `/{versionId}/files/{fileId}/content`：重新鉴权下载确定版本；撤回、许可撤销或已发布版本许可失效时拒绝。旧 fileId 入口也检查有效且当前用户有权的关联，不能借其他人的有效资产放行。

版本动作均携带读取到的 `lockVersion`，过期决定返回 409。创建草稿和退回不改变当前正式版，只有实际发布成功才切换指针。来源和时间按 UTC 规范化，避免相同请求因时区表示不同被误判。许可声明随版本冻结，补充或变更声明需新版本；核验决定保留独立历史。

### 计划、缺口与制作单

运营在“计划与缺口”页面创建计划，定义用途、目标受众、渠道、地域、时区和完整使用窗口；启用前至少需要一项有效需求。每项需求有稳定键、资料类型、目标份数、必需性、截止时间和验收项，修改会追加不可变需求修订并递增计划修订，不回写历史覆盖批次。

覆盖计算只把当前正式版本、类型匹配、许可已核验且覆盖完整用途范围和使用窗口、文件安全可用的独立资产计入合格数量；相同文件内容按逻辑资产去重，超额候选保留排除原因。批次同时冻结入选资产和版本 ID，页面可直接打开对应资产。渠道就绪数只统计当前锁定或开放清单中最新回执已核验的版本，合格但尚无可信回执的内容单列为待上架；只有内容缺件与待上架均为零时整包才齐备。

开放缺口以计划、需求和受众场景持续复用。创建制作单会锁定缺口并原子预占可派份额，取消时释放；同一幂等键不会重复占用。首期每张制作单固定为 1 份，多份需求拆成多张制作单；交期冻结且不得晚于需求修订截止时间。制作单冻结格式、用途、期限和验收项，制作人接单后向本单暂存资产上传稿件，每次提交形成不可变稿件版本。审核人逐项给出 `PASS` / `ISSUE` / `NOT_APPLICABLE`，全部通过才能批准，退回必须填写原因，制作人可重交新版本。发布负责人再次核验完整许可和文件摘要、安全状态后，通过稿生成唯一正式资产版本；新稿不会修改已锁定的其他版本或未来发布清单。

制作单暂存资产不进入普通资产列表；除运营管理和制作人本人外，其它角色只通过权限受控的制作单入口访问稿件文件，不因知道资产或文件 ID 就获得草稿正文。

主要接口位于 `/api/v1/workspaces/{workspaceId}/plans` 与 `/work-orders`：

- `GET/POST /plans`、`GET/PATCH /plans/{planId}`、`POST /plans/{planId}/activate`：管理计划与修订；
- `GET/POST /plans/{planId}/requirements`、`PATCH .../requirements/{requirementId}`：查询和维护需求修订；
- `GET /plans/{planId}/coverage`、`POST .../coverage/recalculate`、`GET .../coverage/runs`：读取或追加完整覆盖批次；
- `GET /plans/{planId}/gaps`：查询缺口、预占、履行和可派份额；
- `GET/POST /work-orders`、`GET /work-orders/{id}`、`/assign`、`/accept`、`/reject`、`/cancel`：派单和状态动作；
- `POST /work-orders/{id}/deliverables`、`POST .../deliverables/{deliverableId}/review`、`POST /work-orders/{id}/publish`：冻结稿件、逐项审核和发布入库。

权限与角色保持分离：运营负责人管理计划、覆盖和制作单；制作人只处理受派制作单并提交本人上传的文件；审核人只审核受派且非本人提交的稿件；发布负责人发布通过稿；只读负责人可查看空间内计划、缺口和制作单；管理员角色不默认获得这些内容权限。

### 发布、领取、撤回与反馈

运营负责人从已启用计划创建发布清单，锁定具体已发布版本并定义开放领取窗口；修改草稿会追加不可变修订，旧修订和回执历史保留。发布负责人锁定清单后逐项录入人工渠道回执，只有每个内容项的最新回执为 `VERIFIED`、版本仍正式发布、许可和文件有效时才能开放。清单开放后，只在开放窗口内允许匹配成员显式受众组的使用者领取，未知受众或窗口外请求会被拒绝。

领取、查看、下载和确认使用分别记录。内容使用者不依赖后台 `FILE_READ`，受控下载每次重新检查领取有效、清单开放、版本状态、许可完整范围和文件安全状态。版本被撤回或许可撤销/拒绝时，相关清单自动失效、有效领取永久失效，并按已核验渠道回执登记待处置外部副本；发布负责人核实停用、收回或替换后标记为 `VERIFIED`。旧领取 ID、旧文件 ID 或关闭后的清单不能继续访问新内容。

反馈必须绑定具体资产版本与使用场景，并可进一步关联清单和领取。运营可分流、转既有资产修订、在草稿计划中创建下一轮需求，或填写结果后关闭；不采纳必须填写理由。关闭和不采纳均可说明依据后重开，全部处理历史追加保留。基础导出只返回当前权限范围内的数量和文件 SHA-256 摘要，不包含内部对象键，也不替代完整备份恢复。

主要接口位于 `/api/v1/workspaces/{workspaceId}` 下：

- `GET/POST /releases`、`GET /releases/{releaseId}`、`POST .../revisions`、`/lock`、`/receipts`、`/open`、`/close`、`/invalidate`：清单修订与发布控制；
- `GET /claim-catalog`、`POST /releases/{releaseId}/items/{itemId}/claims`、`GET /claims`、`GET .../claims/{claimId}`、`/view`、`/confirm-use`、`/files/{fileId}/content`：受众目录、领取和独立访问证据；
- `GET /releases/{releaseId}/dispositions`、`POST /external-copies/{dispositionId}/resolve`：撤回后外部副本处置；
- `GET/POST /feedback`、`GET /feedback/{id}`、`POST .../triage`、`/actions`、`/close`、`/reject`、`/reopen`：反馈处置与回流；
- `GET /exports/business`：当前权限过滤的基础导出摘要。
- 在“反馈与导出”中点击“下载业务明细 JSON”，调用 `GET /exports/business/details`。下载需要 `EXPORT_DATA`，各栏目另按实时读取权限与对象范围筛选。包含成员、资产、版本、有效文件摘要、计划、需求、缺口、制作单、发布清单与明细、领取、反馈、审计共 13 类。无权栏目省略，文件清单不受摘要的 1000 项限制。附件可能包含成员信息和反馈内容，请按空间的数据保管要求保存。

### 代码风格

Java 代码使用 Spotless（Palantir Java Format）自动格式化，`mvn verify` 会检查格式。提交前可执行：

```powershell
Set-Location server
mvn spotless:apply
```

## 前端开发

```powershell
Set-Location web
npm install
npm run lint
npm run typecheck
npm run test
npm run lint:openapi
npm run dev
```

前端按 `components / composables / api / types` 拆分，`npm run build` 会先执行严格 TypeScript 检查。

## 重置测试库

重置脚本要求显式设置确认变量，避免误清空数据库：

```powershell
$env:CONFIRM_RESET = 'YES'
./scripts/reset-test-db.ps1
```

默认只清空 `public` schema 并重新启动 API 触发 Flyway 迁移。需要删除 Docker 数据卷时：

```powershell
$env:CONFIRM_RESET = 'YES'
./scripts/reset-test-db.ps1 -DropVolumes
```



## 当前边界

旧 `POST /assets/{assetId}/publish` 继续保持停用：无发布权返回 403，有发布权返回 409，需使用上述版本流程。资产旧 `status` 不能代替版本状态，当前正式版以 `currentVersionId` 为准。

V7 迁移把原角色原样转为角色集合，OWNER/ADMIN 不会自动补发内容权限。升级时应同步部署 API 与 Web，由管理员明确配置业务角色。迁移不把既有资产自动认定为已审核版本。直接回切到旧授权代码会恢复旧管理员正文权限，不能作为安全回退方案。

V8 新增版本、文件快照关联、核验/审核历史及当前正式版指针，不把历史数据自动认定为已审核版本。历史资产缺少创建人时，不根据上传记录自动授予整项资产编辑权，由获明确运营授权者处理。V8 写入 IMPORTED 后旧程序无法完整解释文件状态，不应直接回切旧二进制。V10 新增计划、需求修订、覆盖批次、缺口、制作单、稿件审核和时间线，不把历史资产自动纳入任何计划覆盖。V11 新增显式成员受众、发布清单、回执、领取、访问事件、外部副本处置、反馈行动和时间线；升级后未配置受众组的内容使用者默认看不到可领取目录，历史读者也不会自动获得发布控制或反馈管理权。V12 新增独立上传批次与上传任务，V13 新增 CSV 导入任务与导入行，V14 为上传任务增加重试来源关联列及索引；升级应同步部署 API 与 Web。

表和字段通过 SQL `COMMENT ON` 维护数据库注释，新增字段须与迁移一同提供注释。V9 仅补齐历史 Outbox 和文件处理任务主键注释，不修改结构或业务数据；已发布的 V1–V6 保持原文。YAML 配置中的中文注释说明用途、单位、默认值和环境变量覆盖方式，具体约定见 [AGENTS.md](AGENTS.md) 与 [贡献指南](CONTRIBUTING.md)。

当前 `main` 面向 v0.1 开发和试点，正式发布验收仍在进行。生产环境须使用外部扫描引擎，确认存储挂载与授权策略。发布与领取支持本地人工回执，真实云盘连接器、自动渠道对账、多来源许可治理仍待完善。业务导出只包含当前授权范围，完整恢复需要数据库与文件卷的配套备份。详细历史见[开发进度](docs/development-progress.md)，当前验收与剩余风险见[优化实施计划](docs/optimization-plan.md)。

