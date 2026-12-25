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

后端采用模块化单体分层：`interfaces/rest` 负责 HTTP DTO，`application` 编排用例和事务，`domain` 保存业务模型，`application/port/out` 定义持久化端口，`infrastructure/persistence` 使用 MyBatis-Plus 实现数据库适配器。Controller 不得直接依赖 Mapper 或持久化实体，架构规则由 ArchUnit 测试持续校验。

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

