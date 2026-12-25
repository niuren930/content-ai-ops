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
- 工作空间资源统一放在 `/api/v1/workspaces/{workspaceId}/...`，列表接口统一使用 `page/size/hasMore`；
- 数据库只新增 Flyway 迁移，不修改已经发布的迁移文件；
- 提交前执行 `mvn -f server/pom.xml spotless:apply`，并运行 `npm run lint && npm run typecheck && npm run test && npm run lint:openapi`。

## 报告安全问题

请勿公开提交安全漏洞。参见 [SECURITY.md](SECURITY.md)。
