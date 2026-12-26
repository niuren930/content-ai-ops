# 项目开发约定

- 新建表和所有字段（包括 `ALTER TABLE ... ADD COLUMN`）必须在同一 SQL 迁移中提供中文 `COMMENT ON TABLE` / `COMMENT ON COLUMN`，说明业务含义；状态说明取值，数量和时间说明单位或时区，JSON 说明内容。不得仅以 Java 注释代替数据库注释。
- 已发布的 Flyway 迁移不可修改；历史缺失注释通过新迁移补齐。尚未发布的新脚本须在提交前补齐本文件内的表、字段注释。
- YAML/YML 配置新增或修改时必须同步维护中文注释，说明用途、默认值、单位、取值边界和环境变量覆盖方式。OpenAPI 契约同时使用 `summary` / `description` 表达接口语义。
- 接口文档必须使用中文：标题、分组、摘要、操作说明、参数、响应及模型字段说明均须中文。路径、字段名、`operationId`、枚举值和真实协议示例保留技术标识，不做翻译。新增或修改接口后执行 `web` 目录下的 `npm run lint:openapi`，其中包含中文文案检查。
- 其他开发规则见 [贡献指南](CONTRIBUTING.md) 和 [架构说明](docs/architecture.md)。
