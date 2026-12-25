# Content AI Ops

开源内容资产 AI 运营平台。当前已完成 D0 基础骨架、D1 身份/工作空间/权限/审计基线，以及 D2 资产文件上传与存储基线。

## D0 已包含

- `server/`：Spring Boot 3.4、Java 21 API 骨架；
- `web/`：Vue 3 + Vite 前端壳；
- `contracts/openapi.yaml`：v1 基础 API 契约；
- `server/src/main/resources/db/migration/`：PostgreSQL/Flyway 基线迁移唯一来源；
- `docker-compose.yml`：PostgreSQL、API 和 Web 本地环境；
- `.github/workflows/ci.yml`：后端单测与 PostgreSQL 集成测试、前端 lint/类型检查/测试/构建、OpenAPI 校验和容器构建；
- `scripts/reset-test-db.ps1` / `scripts/reset-test-db.sh`：测试库重置和迁移入口。
- D1：Sa-Token 登录、注册、工作空间、成员角色、资产空间隔离和审计记录。
- D2：工作空间内文件上传、SHA-256 自动去重、资产文件关联、租户隔离下载、权限与审计，以及本地文件存储适配器。

## 本地启动

要求：Docker Desktop、JDK 21、Maven 3.9+、Node.js 22.13+。

```powershell
Copy-Item .env.example .env
docker compose up --build
```

启动后：

- API 健康检查：`http://localhost:8080/api/v1/health`
- API Actuator：`http://localhost:8080/actuator/health`
- Web：`http://localhost:5173`
- PostgreSQL：`localhost:5432`
- API 文件存储：Docker 数据卷 `api-data` 挂载到 `/app/data`，默认对象目录为 `/app/data/files`

本地直接运行 API 时，可通过以下环境变量调整文件存储：

- `CONTENT_AI_OPS_STORAGE_ROOT`：对象目录，默认 `./data/files`；
- `CONTENT_AI_OPS_MAX_FILE_SIZE`：单文件上限，默认 `25MB`；
- `CONTENT_AI_OPS_MAX_REQUEST_SIZE`：multipart 请求上限，默认 `26MB`。
- `NGINX_CLIENT_MAX_BODY_SIZE`：Web 容器 Nginx 请求体上限，默认 `26m`，不得小于 `CONTENT_AI_OPS_MAX_REQUEST_SIZE`。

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

权限矩阵集中在 `domain/workspace/WorkspaceRole`：新增资源类型时，在 `WorkspacePermission` 登记权限并在对应角色上声明即可，无需复制角色集合。

### API 约定

- 工作空间资源统一嵌套在 `/api/v1/workspaces/{workspaceId}/...` 下；
- 所有列表接口统一接收 `page`（从 0 开始）与 `size`（1–100），返回 `{ items, page, size, hasMore }`；
- 业务错误统一返回 RFC 9457 Problem Details，错误码位于 `code` 字段；
- 修改 API 时必须同步更新 `contracts/openapi.yaml`，CI 会执行 Redocly 校验。

### D2 文件接口

- `POST /api/v1/workspaces/{workspaceId}/assets/{assetId}/files`：`multipart/form-data` 上传单个文件并幂等关联到资产；
- `GET /api/v1/workspaces/{workspaceId}/assets/{assetId}/files`：分页查询资产关联文件；
- `GET /api/v1/workspaces/{workspaceId}/files/{fileId}/content`：鉴权下载文件，强制以附件和 `nosniff` 返回；
- 同一工作空间内文件按 SHA-256 去重；同一资产重复关联同一文件保持幂等；
- 文件对象暂时只保存内容元数据与存储状态，安全扫描、内容解析和向量处理状态保持初始值，供后续阶段推进。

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

D2 仍不包含恶意文件扫描、AI 解析、向量索引、教育规则或真实渠道连接器；本地文件存储面向单实例部署，后续可经 `FileStorage` 端口替换为对象存储。后续开发以 `contracts/openapi.yaml`、`docs/architecture.md` 和 ADR 为准。

