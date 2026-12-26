# 开发约定

- 优先复用，最小改动。避免过度设计、无关重构，不擅改行为或契约。
- DDD 单体，REST → 应用 → 纯 Java 领域，禁止循环依赖。领域管规则与状态流转，应用管授权、事务、审计，基础设施实现端口。按 workspaceId 隔离。
- 按业务命名，避免魔法值。类型、方法、函数、业务字段均须写中文注释，说明职责、边界和原因。
- Flyway 已发布脚本不改，遗漏另补迁移。新表、新列（含 ADD COLUMN）须在同一迁移写中文 COMMENT ON TABLE/COLUMN，注明含义、状态值、单位、时区、JSON 内容。
- YAML 变更用中文注明用途、默认值、单位、边界和环境变量覆盖方式。
- 接口变更同步 contracts/openapi.yaml，含 summary、description。文档全中文，保留协议标识、枚举和真实示例。在 web/ 执行 npm run lint:openapi。
- 补回归测试，报告结果。禁止以删测试、弱化断言或跳过检查掩盖失败。按需查[架构](docs/architecture.md)和[贡献指南](CONTRIBUTING.md)。
