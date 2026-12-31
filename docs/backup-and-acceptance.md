# 业务闭环与离线备份恢复

本文对应 MVP 第五节、QA-001/005/006、OPS-005 和 CORE-020。所有验收数据均为自制合成文本和虚构身份。备份工具属于实例管理员的离线运维入口，包含全部空间及账户数据，不能替代按成员权限裁剪的 `/exports/business`，也不通过普通成员 REST 接口开放。

## 一键验收

依赖 JDK 21、Maven、Python 3.11 或更新版本及可用的 Docker。不增加 Python 第三方依赖；本机须已有或允许 Docker 拉取 `postgres:16-alpine`。

在 Linux 或 WSL 终端的仓库根目录执行：

```bash
mvn -f server/pom.xml -Pintegration verify
python3 -m unittest discover -s scripts/tests -v
python3 scripts/run_acceptance.py --artifacts /tmp/content-ai-ops-acceptance-demo
```

产物目录必须不存在。脚本只创建本轮随机命名的两个 PostgreSQL 容器和两个先后运行的 API 进程；不查找、重置或清理现有业务容器。数据库和 HTTP 端口只绑定本机回环地址。验收请求绕过宿主机代理。API 使用真实后台扫描与全部 Flyway 迁移，不用 SQL 将文件标为安全或将业务对象改为已发布。

脚本在成功和失败时都保留 `report.json`、源 API 日志和已启动的恢复 API 日志；报告记录阶段、断言数、HTTP 状态、request_id 与 trace_id，不写登录令牌、密码或业务正文。`backupSeconds` 和 `restoreSeconds` 分别记录备份生成及含核对的恢复耗时，单位为秒，不作为容量或恢复时间承诺。容器和进程自动清理；报告、合成备份及文件留在指定产物目录，便于复查。退出码为零且报告 `status=PASSED` 才表示本轮验收通过。

| 阶段 | 独立验收真值 |
| --- | --- |
| 初始化 | A/B 两空间，每空间所有者、运营、制作、审核、发布、使用者六种独立身份；A 成员不能读取 B |
| 上传与登记 | 准备、开始、真实字节传输与扫描；空文件失败、单项重试和原失败历史；异名同文重复提示；跨空间同摘要身份隔离 |
| CSV | 中文表头映射；三行固定为新建一、待补证据一、失败一；重复确认不改变行级结果和对象身份 |
| 版本 | 同一指南 v1/v2 独立留存，审核与许可核验由独立身份完成；另有内部答案、授权未知案例和不能覆盖计划窗口的政策 |
| 覆盖 | 必需两份独立指南与一份案例；初始合格二、内容缺口一；内部用途和许可期限不足保留排除原因，旧计算批次留存 |
| 制作 | 从案例缺口派单；制作人不能自审；v1 退回、不同内容的 v2 通过并入库，两个稿件与原因可追踪 |
| 发布领取 | 锁定三项具体版本；未开放不能领取、缺回执不能开放；逐项核验后 ready 为三；新稿不改变已锁版本；受众收回后旧领取下载拒绝 |
| 撤回反馈 | 撤回案例版本阻断旧领取和旧文件入口，失效整包并登记三个外部处置；反馈转下一轮需求后保持未关闭，空结论不能关闭 |
| 任务监控 | 按替换上传的传输链路查到中继和扫描完成，保留原失败记录与一次上传重试，容量处于有效配额内，普通运营账号被拒绝。恢复后核对重试与拒绝审计指标 |
| 业务明细与邀请 | 运营下载的业务明细包含三项清单、一张制作单和一份反馈，不包含成员、审计及另一空间的资产。另保留一份 A 发给 B 账号的待接受邀请，接受前仍无法读取 A 的内容 |
| 备份恢复 | 停止源 API 后生成数据库和完整文件备份；恢复到第二个 PostgreSQL 实例、新文件目录；全表行数、行摘要、按空间数量、迁移、对象摘要逐项相同 |
| 恢复复查 | 旧会话失效；重新登录后核对当前正式版指针、实际下载字节、返工历史、撤回、反馈、归档、停用成员、纯管理身份与跨空间拒绝。复查待接受邀请保留原签发标识且不产生访问权限，显式拒绝导出仍阻断明细下载 |

时间均以本轮 UTC 时刻为基准生成，业务数量与合成文本固定；与数据库重读比较响应时，时间按 PostgreSQL 微秒精度规范化，其余业务字段逐项比较。报告里的固定真值不是从恢复库反推得到。

该入口覆盖真实 HTTP 业务链路与后台任务，不包含浏览器逐表单操作、人工读屏、性能容量基线或正式版本回切验收。CI 在后端 `verify` 后运行同一入口，任一失败会使后端任务失败。

真实 Chromium 表单操作另由 `python3 scripts/run_browser_acceptance.py` 验证桌面与 320 像素窄屏，覆盖六种职责、上传/CSV、审核、覆盖制作、整包领取、撤回反馈、双空间拒绝和通用交互。安装、断言矩阵、报告及边界见[浏览器全链路操作手册](browser-acceptance.md)。固定规模并发读取使用[独立性能脚本](performance-and-monitoring.md)。三个入口均已接入 CI，报告保留三天；本地通过不代表远端 CI 已执行。

另可使用[升级与回切演练](upgrade-and-rollback.md)验证 V28 → V29、只读核对、模拟切换失败和重新写入。该演练有独立的旧版应用包和三个依次运行的数据库实例。

## 备份内容与一致性边界

完整备份目录只有三项：

- `database.dump`：PostgreSQL 自定义格式转储，包含全部业务表、历史、账户、成员角色、显式受众、拒绝策略、审计、后台任务、幂等回执和 Flyway 历史。
- `objects/`：整个本地文件根目录的字节，包括归档文件及尚未关联的对象；已物理删除墓碑不要求存在字节。
- `manifest.json`：格式版本、UTC 生成时刻、PostgreSQL 主版本、迁移记录、每表行数与稳定行摘要、各空间数量（无空间归属的全局审计以 `workspaceId=null` 单独分组）、完整文件登记及每个文件的字节数和 SHA-256、数据库转储摘要。

工具必须在所有 API、Worker 及其他数据库客户端停止后运行。它会拒绝存在其他客户端的数据库，并在备份期间持有所有现有公共表的共享锁，阻止后来发起的业务写入或清理；文件复制前后再次盘点，不一致就放弃发布。操作者仍须确保没有其他进程直接改写文件或运行数据库 DDL。备份先写入同一文件系统的临时目录，全部验证成功后再发布最终目录。

工具在备份前及恢复清单核对时检查 `.pending-purge`，只有不存在或为空目录时才能继续。如果有遗留副本，保留原卷和对应数据库现场，在隔离流量的单实例上执行启动对账，核对原件、墓碑与空间用量，再停止服务并备份。对账阻断时禁止跳过目录或直接删除副本，应按空间和文件标识核查数据库、原件和副本摘要。旧版本系统临时目录里的副本没有新协议标识，升级前须单独清点。

全表行摘要按 1 MiB 分块读取 PostgreSQL 排序后的 COPY 输出。原始字节和换行计数规则不变，可继续核对原格式清单。读取部分记录后进程异常退出也会使验收失败。分块只限制客户端对单表行数据的缓冲，数据库排序、文件登记集合、空间计数和文件清单仍要预留磁盘及内存。

工具仅支持当前公共 `public` 模式与本地文件存储，不包含 PostgreSQL 集群角色、宿主机 `.env`、扫描器配置、镜像或外部渠道副本；这些部署配置应按各环境的凭证管理方式另外保管。含其他业务模式时拒绝备份，不能静默遗漏。当前是离线冷备份，不承诺在线时间点恢复或无停机切换。

备份目录默认仅当前用户可访问，清单权限为 `0600`。应存放在受控目录，推荐仓库外或已忽略的 `backups/`。摘要用于识别传输损坏和恢复差异，不等同于来源签名；只对受信任的管理备份执行 `pg_restore`。

## 主机文件目录的管理命令

三个命令都必须明确指定 PostgreSQL 容器、数据库、数据库用户、主机文件根目录与备份目录。使用该 PostgreSQL 容器内的 `psql`、`pg_dump` 和 `pg_restore`，不要求在主机安装数据库客户端，也不通过命令行传递数据库密码。用户须能在容器内通过本地套接字登录；工具不更改数据库认证配置。

停止源 API 和 Worker 后创建备份：

```bash
python3 scripts/backup_restore.py backup \
  --postgres-container source-postgres \
  --database content_ai_ops --db-user content_ai_ops \
  --storage-root /srv/content-ai-ops/files \
  --bundle /srv/controlled-backups/content-ai-ops-cold-001
```

最终备份目录必须不存在，且不能位于源文件根目录内部。

在**新建、尚未启动 API** 的 PostgreSQL 实例恢复，目标文件根目录必须不存在：

```bash
python3 scripts/backup_restore.py restore \
  --postgres-container recovery-postgres \
  --database content_ai_ops --db-user content_ai_ops \
  --storage-root /srv/content-ai-ops-recovery/files \
  --bundle /srv/controlled-backups/content-ai-ops-cold-001

python3 scripts/backup_restore.py verify \
  --postgres-container recovery-postgres \
  --database content_ai_ops --db-user content_ai_ops \
  --storage-root /srv/content-ai-ops-recovery/files \
  --bundle /srv/controlled-backups/content-ai-ops-cold-001
```

恢复前检查转储和全部文件，缺失、额外文件、摘要不一致、符号链接或路径穿越都会拒绝。目标 PostgreSQL 主版本必须与清单相同，目标不能有业务表、视图、序列、函数或自定义类型；工具不清空现有数据库。转储通过单事务恢复，SQL 失败整体回滚。全部行与字节核对成功才发布文件目录并返回 `RESTORE_VERIFIED`。

恢复中断或后续核对失败不应被当作成功：数据库可能已经完成转储但文件目录尚未发布，应保留失败日志并检查这个新目标，必要时重新新建恢复实例；不得为重试删除原业务库或源文件。原备份始终只读。恢复后按实际运行账户配置文件目录权限，再启动匹配版本的 API。

`verify` 应在 API 启动前执行。登录和读取本身会产生新审计，业务运行后全表摘要正常变化，不能再要求与旧备份逐字一致。恢复不会重建内存会话，用户须重新登录；恢复后的权限以数据库中的当前成员配置为准。角色、受众、显式拒绝与成员停用均参与恢复复查。

## 默认 Compose 文件卷的衔接

默认 Compose 将文件放在 API 容器的 `/app/data/files`。若配置过 `CONTENT_AI_OPS_STORAGE_ROOT`，应使用实际路径。冷备份时先停止 API，再从已停止的容器复制文件到一个新主机目录：

```bash
docker compose stop api
backup_stage=$(mktemp -d)
source_postgres=$(docker compose ps -q postgres)
source_api=$(docker compose ps -aq api)
docker cp "${source_api}:/app/data/files" "${backup_stage}/files"

python3 scripts/backup_restore.py backup \
  --postgres-container "$source_postgres" \
  --database content_ai_ops --db-user content_ai_ops \
  --storage-root "${backup_stage}/files" \
  --bundle ./backups/compose-cold-001
```

示例数据库名和用户为仓库默认值；覆盖过 `.env` 时须使用实际值。完成并确认备份有效后，原环境可执行 `docker compose start api`。不要在复制文件期间恢复写入。

恢复应使用新的 Compose 工程与新卷，先只启动 PostgreSQL 并创建但不启动 API。为新工程分配不同的主机端口，避免与源环境冲突。先按上一节恢复到新主机文件目录，再复制到该新 API 的空文件卷；`docker cp` 不会自动为应用调整属主，须只对**新恢复卷**设置与镜像 `app` 用户一致的所有权和权限。禁止向含已有数据的卷合并复制。

文件卷复制及权限调整完成后，再从已停止的新 API 容器复制一份到新的核对目录，针对新 PostgreSQL 执行 `verify`，证明实际卷中的字节与备份一致；随后启动新 API 并执行权限与业务复查。工具本身不自动停止、重启或覆盖 Compose 服务，不把检查用的主机副本误当作已经写入容器卷的证据。

## 失败回归

文件边界回归拒绝损坏转储、归档文件缺失、同大小内容变化、额外字节、路径穿越、符号链接、墓碑复活、登记摘要不一致、已有目标及向源目录递归备份。真实恢复演练另外检查运行中 API 拒绝冷备份、损坏备份不触碰空目标、已有业务库与仅有视图的数据库拒绝覆盖、恢复后文件损坏，以及行数不变但内容改变时必须核对失败。额外截断转储并更新其传输摘要，强制进入真实 `pg_restore` 失败路径，核对单事务回滚后没有残留对象，再恢复有效备份，防止只验证外层文件校验而遗漏 SQL 失败边界。
