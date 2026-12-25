# Content AI Ops

开源内容资产 AI 运营平台。当前已完成 D0 基础骨架和 D1 身份、工作空间、权限隔离、资产边界与审计基线。

## D0 已包含

- `server/`：Spring Boot 3.4、Java 21 API 骨架；
- `web/`：Vue 3 + Vite 前端壳；
- `contracts/openapi.yaml`：v1 基础 API 契约；
- `server/src/main/resources/db/migration/`：PostgreSQL/Flyway 基线迁移唯一来源；
- `docker-compose.yml`：PostgreSQL、API 和 Web 本地环境；
- `.github/workflows/ci.yml`：后端测试、前端构建和 Compose 配置检查；
- `scripts/reset-test-db.ps1` / `scripts/reset-test-db.sh`：测试库重置和迁移入口。
- D1：Sa-Token 登录、注册、工作空间、成员角色、资产空间隔离和审计记录。

## 本地启动

要求：Docker Desktop、JDK 21、Maven 3.9+、Node.js 22+。

```powershell
Copy-Item .env.example .env
docker compose up --build
```

启动后：

- API 健康检查：`http://localhost:8080/api/v1/health`
- API Actuator：`http://localhost:8080/actuator/health`
- Web：`http://localhost:5173`
- PostgreSQL：`localhost:5432`

API 成功响应统一为 `{ code, message, data, requestId }`，业务结果位于 `data`；错误响应使用统一的 `type/title/status/detail/requestId` 结构。

## 后端开发

```powershell
Set-Location server
mvn test
mvn spring-boot:run
```

后端采用模块化单体、六边形架构（端口与适配器）：

- `interfaces/rest` — HTTP 适配器：`*Controller` + `dto`，只做协议转换，不含业务逻辑；
- `application` — 应用层：`*Service` 编排用例与事务边界；
  - `application/port/in` — 入站端口：`CurrentUser`、`RequestContext`，由接口层/基础设施实现；
  - `application/port/out` — 出站端口：`*Repository`、`SessionPort`，由基础设施层实现；
- `domain` — 领域层：聚合根（如 `Asset` 含状态机）、值对象、枚举，不依赖任何框架；
- `infrastructure` — 基础设施层：
  - `persistence/entity` — MyBatis-Plus 持久化实体（`*Entity`）；
  - `mapper` — MyBatis-Plus `*Mapper` 接口；
  - `persistence/repository` — 出站端口实现（`*RepositoryImpl`）；
  - `security` — Sa-Token 适配器（`SaTokenCurrentUser`、`SaTokenSessionAdapter`）与请求上下文过滤器。

依赖方向只能向内：`interfaces → application → domain`，`infrastructure` 实现端口后注入。Controller 不得直接依赖 Mapper 或持久化实体。上述规则由 `ArchitectureTest` 中的 ArchUnit 规则强制校验（显式调用 `rule.check()`，不依赖 ArchUnit 的 JUnit 引擎）。

权限矩阵集中在 `domain/workspace/WorkspaceRole`：新增资源类型时，在 `WorkspacePermission` 登记权限并在对应角色上声明即可，无需复制角色集合。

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
npm run dev
```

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

D1 仍不包含文件上传实现、AI 解析、向量索引、教育规则或真实渠道连接器。后续开发以 `contracts/openapi.yaml` 和 MVP 需求规格书为准。

