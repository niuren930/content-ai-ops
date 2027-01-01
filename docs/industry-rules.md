# 从行业配置到独立规则工程

当团队只需要更换目录、角色名称或业务字段，优先使用[工作空间模板](workspace-templates.md)和[资料类型](content-types.md)。需要按多个条件给出匹配、不符、待核验三种结论时，可用独立的 Java 工程提供字段、专业检查、覆盖规则、指标、只读查询工具和报告模板。当前提供教育和销售两个公开合成示例，平台不按行业名称分支。

## 先体验两类业务

在 Linux 或 WSL 使用 JDK 21、Maven 3.9+、Python 3.11+、Node.js 22.13+ 和 Docker。首次从仓库根目录执行以下命令。

~~~bash
mvn -B -f server/pom.xml package
npm --prefix web ci
python3 scripts/run_industry_demo.py sales
~~~

演示只监听本机，使用临时 PostgreSQL 和文件目录。终端显示地址和每轮随机口令。回车结束后删除本轮合成数据。替换最后一个参数为 `education` 可以体验教育规则。常规社区应用仍可独立启动，默认不安装行业代码。

1. 用 `qa_a_operator` 打开「内容计划 → 行业规则验收 → 缺口分析 → 批次历史」。销售计划初次只满足东区 P1 产品手册，西区案例、只允许内部使用的案例和没有对客确认的案例都不计入。补齐合格案例后内容覆盖达到 2/2，渠道核验前仍有两份待上架。最终两项核验通过才能整包就绪。
2. 用另一个浏览器会话登录 `qa_a_admin`，打开「设置 → 系统设置 → 行业能力」。点击「预检停用」核对当前需求数、在途制作单和清单数量。点击取消会保留原配置。确认停用后，运营无法重新计算，旧批次会显示过时。领取人 `qa_a_consumer` 刷新目录后看不到该清单。恢复后仍要复核受众、许可、文件和时间窗口。
3. 运营打开「需求管理 → 编辑」，填写修订原因。管理员选择版本 2，依次预检和确认切换版本。运营提交旧表单时会被拦截，点击「重读行业规则」可保留已填内容。重新核对后再提交。未修订的需求仍使用原行为版本。

![销售行业能力设置及停用影响](images/industry-settings.png)

[计划编辑示例](images/industry-edit.png) · [覆盖批次和规则版本](images/industry-coverage.png) · [手机确认停用](images/industry-mobile.png)

### 从行业统计追到缺件

销售演示另有「分区域销售资料准备」计划，覆盖东、西两区。进入「缺口分析」，选「哪些还缺资料？」核对西区手册和案例。选东区后点「哪些待上架？」，应只看到东区的两份资料。这个计划未核验渠道，其他计划的回执不能计入准备率。

| 范围 | 目标 | 合格 | 缺件 | 待上架 | 合格率 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 东区 | 2 | 2 | 0 | 2 | 100.0% |
| 西区 | 3 | 1 | 2 | 1 | 33.3% |
| 全部 | 5 | 3 | 2 | 3 | 60.0% |

[桌面分组和需求证据](images/industry-insights.png) · [手机核对待上架](images/industry-insights-mobile.png) · [问答追问](images/industry-ask.png) · [报告预览](images/industry-report.png)

- 统计按模块、需求绑定代次和行为版本隔离。只统计必需需求。百分比按汇总后的原始数量计算。一个版本满足多条需求时，合格份数按需求分别计算，入选版本数跨需求去重。没有必需项时显示无值原因。
- 在「工作空间问答 → 查缺件」选择同一计划并查询，展开行业统计。只读工具查询由用户明确发起，限当前有效批次。返回最多 10 条需求修订引用，超过时可展开原分组查看全部证据。工具不读取正文、不执行写入、不向模型发送数据。历史批次可以查看冻结指标。
- 从分组点「准备销售资料备齐报告」会带入该计划、原批次和配置代次。报告覆盖这一配置的全部分组，附明细时列出每项需求和排除原因。报告中心也可单独选取历史批次。确认后生成独立版本，撤权后收件人不能再打开。销售示例允许 HTML、Markdown、CSV，教育示例只允许 HTML、CSV。停用后仍有计划读取权限的创建者可查阅原版，暂停新建、导出、下载和分享访问。

### 登记与审核

[行业表单](images/industry-fields.png) · [专业检查与原始审核意见](images/industry-quality.png) · [手机登记](images/quality-mobile.png)

用运营账号打开「内容库」，在「东区手册」进入「版本、许可与审核」。三个阶段的记录都对应同一份原稿。展开「登记新稿或退回后的修订版本」，点击「带入类型和业务字段」。核对旧信息，选择本次文件并填写本次许可。此操作不会沿用原审核结果。

| 时点 | 销售手册与案例 | 教育试卷 | 缺少依据时 |
| --- | --- | --- | --- |
| 登记草稿或填写需求 | 产品线、适用地区 | 年级、教材版次 | 不能登记或提交需求 |
| 送审 | 销售审核编号，如 `SALE-0001` | 教研审核编号，如 `EDU-0001` | 缺失或格式错误会拦截，补全后登记新稿 |
| 人工批准 | 核对实际对客审核记录 | 核对实际教研记录 | 审核人必须独立核对行业审核项，可退回补正 |
| 入库 | 来源说明 | 来源说明 | 缺失时阻止入库。制作单在批准时提前检查，便于退回补齐 |

审核编号对应 `review_code`，来源说明对应 `source_note`。两者在有权查看该版本或制作单的成员间可见，不参与关键词检索、计划条件和业务明细值导出。不要把敏感凭据写入这些字段。示例只核对编号格式，编号的真实性由审核人确认。

从计划缺口派单时，原匹配条件只读。制作人补充其余字段并逐项举证，返工生成新稿。制作单保存送审和批准记录，入库后在正式版本查看入库记录。对应的资产版本接口为 `GET /api/v1/workspaces/{workspaceId}/assets/{assetId}/versions/{versionId}/quality-checks`，按原版本读取权限返回，普通版本返回空数组。阻断性问题随 409 返回，事务回滚，不产生成功记录。

### 示例字段

| 工程 | 类型与需求条件 | 正式版还要提供的业务证据 |
| --- | --- | --- |
| [教育](../extensions/education/Education.java) | `education-demo.paper`，年级 `grade=G8`，版次 `edition=E2` | v1 核对 `answers=true`，v2 增加 `proofread=true` |
| [销售](../extensions/sales/Sales.java) | `sales-demo.brochure` 或 `sales-demo.case`，产品线 `product=P1`，地区 `region=EAST` | v1 核对 `approved=true`，v2 增加 `verified=true` |

在需求中只填需要精确匹配的条件。规则读取能力清单中列出的业务字段。缺少附加业务证据记作待核验，明确填入不满足条件的值记作不符。两种情况都不增加合格份数。示例标记来自合成元数据，仅用于演示判定过程，不能取代审核人的签字、许可核验或真实资料证明。样例不读取原文，不接入外部服务。

## 携带二进制套件独立构建

平台维护者从已经构建并核验的社区包和同一次生产网页构建中生成本地套件。生成目录和项目输出目录必须尚不存在。以下命令从平台仓库根目录开始。

~~~bash
set -euo pipefail
work="$(mktemp -d)"
python3 scripts/package_extension_kit.py --with-web --out "$work/kit"
cp -R extensions/sales "$work/project"
cd "$work"
kit_hash="$(sha256sum kit/platform.lock.json | cut -d' ' -f1)"
python3 -I kit/assemble.py --project project --out first --platform-sha256 "$kit_hash"
python3 -I kit/assemble.py --project project --out second --platform-sha256 "$kit_hash" \
  --locked first/assembly.lock.json
cmp first/assembly.lock.json second/assembly.lock.json
~~~

上述摘要来自本机刚生成的套件。接收别人分发的套件时，先通过受信渠道核对锁摘要、脚本和制品来源。摘要只能发现字节差异，不能证明发布者身份。生产前还需完成第三方许可、制品签名和版本维护策略审查。

- `lib/sdk-api.jar` 只含公开接口和只读数据类型。编译行业实现的类路径仅有此包。测试另加 `sdk-testkit.jar`，检查重复、倒序及跨空间调用，运行包不带测试套件。
- `platform-starter.jar` 是项目的显式启动入口。`platform-runtime.jar` 包含宿主业务实现。`core-migrations.jar` 单独包含数据库脚本。套件带上运行依赖、OpenAPI 和平台锁，附网页时还带静态资源、行业接口类型及前端依赖锁。
- 每个项目保留自己的 `project.json`、`manifest.json`、装配入口、规则实现、契约测试和首个已核准的 `assembly.lock.json`。锁记录精确的平台摘要、清单摘要和输出文件摘要。在相同工具链下用原锁复建，若制品变化，构建拒绝输出。公开示例没有行业私表。
- 独立工程的启动命令为 `java -jar first/application.jar`。必须保留旁边的 `lib/`。请先按[部署说明](../README.md#本地启动)给每个工程配置独立数据库、身份和存储根目录，避免使用同一默认库或文件卷。静态目录 `first/web-shell/` 交给同源 Web 服务托管，按[代理示例](../web/nginx.conf)将 `/api/` 转到本项目的后端。使用共享宿主页面，不需要配套网页时可以省略打包参数 `--with-web`。

### 新增第三个行业

复制一个示例工程到自己的仓库，更改包名、实现类、装配入口和项目标识。在清单中使用独占的小写命名空间、唯一迁移名称和明确的字段白名单。清单应与代码中的提供者键和版本完全一致。以[销售清单](../extensions/sales/manifest.json)为例，`platform_min` 包含下界，`platform_max_exclusive` 不含上界。SDK 世代为 1，当前本地套件平台版本为 0.1.2。版本范围只做装配校验，已验证的组合以实测锁文件为准。

实现 [CoverageRuleProvider](../server/src/main/java/com/contentaiops/sdk/CoverageRuleProvider.java) 并在 [Application.java](../extensions/sales/Application.java) 中显式装配。规则应是可重复的纯函数。输入只使用已授权的需求条件、候选版本指针、允许字段和宿主提供的时点。不要访问数据库、网络、凭据、随机数或系统时钟。输出使用 MATCH、NO_MATCH 或 REVIEW，附稳定原因码和输入中存在的字段名。改变判定含义时增加新的行为版本，保留仍在使用的旧实现。修改本工程的固定正反样例，再运行锁定构建与独立实例验收。

### 接入字段与专业检查

- 纯覆盖工程可继续只注册 `coverage_rules`。增加行业字段时，清单还要声明 `asset_schemas` 和 `quality_rules`，并声明 `asset.read`、`asset.write`、`review.perform` 和 `coverage.read`。一个模块提供一个覆盖判断、一个专业检查和每个类型对应的一份表单，各项行为版本列表一致。应用只接受构建时显式提供的实现。
- [字段接口](../server/src/main/java/com/contentaiops/sdk/AssetSchemaProvider.java)接受 `text`、`decimal`、`date`、`boolean` 和 `enum`。当前只支持 `extension_data` 和随原业务对象的读写范围，`allowModel` 必须为 false。字段须在 `input_fields` 白名单中。`draft` 必填项也用于需求，必须允许筛选。`submit-review` 和 `publish` 分别表示送审和入库前必填。可按示例实现 `IndustryModule.labels` 提供中文名称，未提供时显示字段编码。修改在用定义或名称须保留原版本兼容性。
- [专业检查接口](../server/src/main/java/com/contentaiops/sdk/QualityRuleProvider.java)接收规范化字段、类型编码和只读上下文。返回最多 20 项。`BLOCK` 拦截，`REVIEW` 提醒审核人，`INFO` 提供背景。证据须指向本次提交的字段名，修正建议只写安全的操作说明。所有行业版本均要人工确认 `INDUSTRY_REVIEW`。当前通过一项人工签字覆盖本版的专业提示，未提供逐条问题签字。规则异常或超过三秒返回 503，业务动作不提交。
- 升级仅覆盖的工程时，先核对旧需求、旧稿与在途制作单。原绑定不会自动补写字段与检查历史。安装新模块后，管理员需确认切换版本或停用再启用，才能创建行业类型。请在原模块仍可执行时完成在途制作，或取消后按新修订重新派单。旧稿可读，新版本按新规则登记。旧需求要采用新字段约束须显式追加修订。

### 声明统计、只读工具和报告

在 [销售模块](../extensions/sales/Sales.java) 和 [教育模块](../extensions/education/Education.java) 中查看实际实现。清单的能力键必须带本模块前缀，行为版本列表保持一致。按需声明下列扩展。

| 能力与权限 | 当前边界 |
| --- | --- |
| [MetricProvider](../server/src/main/java/com/contentaiops/sdk/MetricProvider.java) · `metrics`、`metric.read` | 事实集为 `core.coverage_line`，时间字段 `as_of`，权限 `coverage.read`，无值策略 `NULL_WITH_REASON`。最多 12 项指标，共用最多 4 个维度。每个类型均须允许这些字段筛选和导出 |
| [AIToolProvider](../server/src/main/java/com/contentaiops/sdk/AIToolProvider.java) · `ai_tools`、`ai.use` | 基于上述统计，最多 4 个工具。协议为 `core.coverage_status.v1` 和 `core.revision_ids.v1`，只接受 MISSING 或 PENDING。每次只查询一次，最多 10 条，等待 1 至 3000 毫秒。modelVisibleFields 必须为空 |
| [ReportTemplateProvider](../server/src/main/java/com/contentaiops/sdk/ReportTemplateProvider.java) · `report_templates`、`report.generate` | 最多 8 个模板。按顺序声明 plan_id、run_id、binding_epoch，引用同一模块和行为版本的注册指标。导出格式限 HTML、MARKDOWN、CSV 的子集 |

COUNT 按需求项计数，COUNT_DISTINCT 按入选版本去重，SUM 按份数求和，RATIO 使用同一单位的分子和目标分母。不得提交 SQL、外部地址或脚本。各指标与模板必须提供显示名称。改动既有定义须添加新行为版本，保留原有实现及其名称、维度、格式和工具预算。启动及重新启用时会核对原快照中的定义。

### 复验旧模块兼容性

准备两份已核准的教育示例应用目录，来源为 V42 平台 0.1.0 或 V43 平台 0.1.1，目标为 V44 平台 0.1.2。每份目录需保留 application.jar、lib、项目锁及锁内其他文件。把路径写入下列环境变量，再从仓库根目录运行。输入目录不参与写入。

~~~bash
python3 scripts/run_industry_upgrade.py --previous "$EDUCATION_V42" --current "$EDUCATION_V44"
python3 scripts/run_industry_upgrade.py --previous "$EDUCATION_V43" --current "$EDUCATION_V44"
~~~

[演练脚本](../scripts/run_industry_upgrade.py)先逐份核对本机锁和文件。它在临时库中建立原版本的教育需求和已发布试卷，改用 V44 宿主与未经重新编译的原模块，再启用新版教育模块，复算旧需求并确认新修订。旧批次不补写行业统计。V42 试卷不补造检查，V43 试卷保留已有三阶段记录。旧需求采用新表单后须用通过检查的新卷覆盖。此演练只覆盖上述教育示例组合，不代表其他插件或版本已兼容。输入包须来自可信渠道，锁文件无法代替发布者签名。

### 运维与边界

- 运行 `python3 scripts/run_extension_acceptance.py --with-web`，检查同一平台套件在两个空目录分别构建、锁定复建、制品被改动时拒绝、独立启动和原生 HTTP 业务。不指定输出目录时自动清理，附加 `--artifacts` 和一个全新目录可留存本地日志与合成制品。测试的类路径和输入目录已隔离，未使用操作系统沙箱限制整个构建进程。
- 发现 EXT_INCOMPATIBLE 时由项目发布维护者检查候选是否缺少原有规则和依赖。恢复上一套已知兼容装配后重新验证。数据库迁移的回切需要[冻结备份](upgrade-and-rollback.md)。停用或回切不会自动恢复已撤销的许可和清单。管理员看到 EXT_PREVIEW_STALE 或 412 时须刷新预检，遇到 EXT_TIMEOUT 或 EXT_BAD_RESULT 时核对模块版本、请求追踪号及计算输入，旧结果保持不变。
- 目前六类接口已接通，指标与工具仅支持已登记的计划覆盖事实。当前没有私有档案、独立行业页面、模型自主调用、第三方投放或行业专用发布审批。反馈转需求入口尚不能指定行业版本，可从计划页手工录入。业务字段只适合原业务权限范围内可见的资料，不能作为独立保密字段。
- Java 模块与宿主在同一个 JVM 内，只接受经审查的可信代码。当前运行仍沿用应用启动时的 Flyway 迁移。完整的独立迁移作业、运行与迁移身份分离、跨宿主版本的二进制兼容矩阵及正式发布审核仍需验证。更多设计目标参见[行业扩展规范](内容资产与AI运营平台-五份研发文档-D1.1/04-extension-sdk.md)。
