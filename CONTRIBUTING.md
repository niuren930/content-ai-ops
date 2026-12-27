# 贡献指南

感谢你对 Content AI Ops 的关注！本文说明如何参与开发。

## 开发环境

- JDK 21、Maven 3.9+、Node.js 22.13+、Docker Desktop
- 本地启动：复制 `.env.example` 为 `.env`，然后 `docker compose up --build`

## 提交流程

1. Fork 仓库并创建特性分支（`feat/xxx` 或 `fix/xxx`）；
2. 修改代码后运行 `mvn -f server/pom.xml -Pintegration verify`，确保单元测试、格式检查、架构规则和 PostgreSQL 集成测试全部通过；
3. 提交 Pull Request，描述清楚动机、变更内容和验证方式。

## 代码约定

- 遵循六边形架构：`interfaces → application → domain`，`infrastructure` 实现端口；新增依赖方向请先确认 `ArchitectureTest` 是否允许；
- 领域层不引入任何框架注解；应用层不得依赖 `common`、`interfaces` 或 `infrastructure`；
- 应用用例显式接收 `RequestMetadata`，租户访问从 `WorkspaceContext` 取 `workspaceId`，审计使用 `AuditContext`；
- 多租户资源按 ID 查询时，Repository 方法必须同时携带 `workspaceId`；
- 审计成功事件随业务事务提交，拒绝事件使用 `REQUIRES_NEW` 独立提交；
- 新增 API 需同步更新 `contracts/openapi.yaml`，并在 PR 中说明契约变更；
- 接口文档统一使用中文，包含标题、分组、摘要、操作规则、参数、响应、模型及字段说明；路径、字段名、`operationId`、枚举与实际返回示例保留技术标识。`npm run lint:openapi` 同时检查中文覆盖和 OpenAPI 格式，纯英文说明或缺少字段说明会失败；
- 工作空间资源统一放在 `/api/v1/workspaces/{workspaceId}/...`，列表接口统一使用 `page/size/hasMore`；
- 数据库只新增 Flyway 迁移，不修改已经发布的迁移文件；
- 所有新建表、字段及 `ALTER TABLE ... ADD COLUMN` 必须在同一 SQL 迁移中提供有业务含义的中文 `COMMENT ON TABLE` / `COMMENT ON COLUMN`；状态须说明取值，数量和时间须说明单位或时区，JSON 字段须说明内容；历史遗漏通过新迁移补齐；
- 所有 YAML/YML 配置须有中文注释，说明配置用途、默认值、单位和必要的取值边界；环境变量覆盖、存储路径、权限和安全选项须明确说明，新增配置时同步补注释；OpenAPI 契约同时使用 `summary` / `description` 记录接口语义；
- 提交前执行 `mvn -f server/pom.xml spotless:apply`，并运行 `npm run lint && npm run typecheck && npm run test && npm run lint:openapi`。

## 浏览器与恢复验收

涉及跨页面业务流程、权限或表单状态的变更，在 API 构建通过后执行 `cd web && npm ci && npx playwright install --with-deps chromium && npm run test:browser`。默认桌面与 320 像素窄屏均须通过，不使用跳过或自动重试掩盖失败。该入口仅创建新隔离环境；操作和证据边界见[浏览器验收手册](docs/browser-acceptance.md)。备份恢复变更另运行 `python3 -m unittest discover -s scripts/tests -v` 与 `python3 scripts/run_acceptance.py`，见[恢复操作手册](docs/backup-and-acceptance.md)。

## 报告安全问题

请勿公开提交安全漏洞。参见 [SECURITY.md](SECURITY.md)。
