## 变更内容

- 

## 验证

- [ ] `mvn -B -Pintegration verify`（后端单测、架构规则、PostgreSQL 集成测试）
- [ ] `npm ci && npm run lint && npm run typecheck && npm run test && npm run build`
- [ ] `npm run lint:openapi`
- [ ] 涉及数据库变更时新增 Flyway 迁移，不修改历史迁移

## 影响

- [ ] API 契约已同步更新 `contracts/openapi.yaml`
- [ ] 权限与多租户边界已覆盖测试
- [ ] 文档或 ADR 已同步更新
