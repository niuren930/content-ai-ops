# 扩展行业模板

模板配置位于 [workspace-templates.json](../server/src/main/resources/workspace-templates.json)。增加一个场景时，向数组追加一项，重新构建并部署服务即可。前端按目录顺序渲染，不需要修改行业判断或菜单。

以下示例适用于一个只需分工编写和审校的出版团队。

```json
{
  "code": "PUBLISHING",
  "name": "图书出版",
  "summary": "安排章节编写，逐章审校书稿。",
  "features": ["PLANNING", "WORK_ORDERS"],
  "roles": [
    { "name": "责任编辑", "preset": "OPERATOR", "scope": "WORKSPACE", "description": "制定计划和安排交稿" },
    { "name": "撰稿作者", "preset": "PRODUCER", "scope": "RELATED", "description": "上传章节稿件" },
    { "name": "文字校对", "preset": "REVIEWER", "scope": "RELATED", "description": "审核分派的书稿" }
  ],
  "audiences": ["文学组", "科普组"],
  "folders": [
    { "name": "章节稿件", "children": ["初稿", "校样"] },
    { "name": "封面素材", "children": [] }
  ],
  "samples": ["[示例] 第一章初稿"]
}
```

## 配置约束

- `code` 使用大写字母开头的 1 至 48 位大写字母、数字和下划线，在目录中唯一。已有代码不要改作其他行业。名称和用途不能为空。
- `features` 可选 `PLANNING`、`WORK_ORDERS`、`DISTRIBUTION`、`FEEDBACK`、`EXPORT`。制作和分发依赖计划。功能开关只限制已授予的权限。
- `roles` 可为空。原型和名称在同一场景内均不可重复。名称遵守自定义角色保留字与长度限制，职责不能为空。每个原型复制当前内置权限，排除成员管理、审计和导出。内置角色仍然可用。
- `OPERATOR` 和 `PUBLISHER` 需要 `WORKSPACE` 范围。`PRODUCER`、`REVIEWER` 和 `CONSUMER` 建议使用 `RELATED`，使可见范围限于本人相关或受派的数据。
- 可选字段 `folders` 在创建空间时自动生成团队目录。每项提供顶层名称 `name` 和直接子目录名称数组 `children`。顶层及每个分支最多 20 项，每个名称最多 64 个字符，同级忽略大小写唯一。省略时不创建目录。初始目录不限受众，后续由具备成员管理权限的资产读者设置。
- `audiences` 是分组建议。不要填写账号或个人信息。`samples` 最多五个不重复的标题，每个以 `[示例] ` 开头，含前缀最多 120 个字符。无需示例或建议时传空数组。
- 服务启动时校验目录。无效的模块依赖、角色、未知字段或重复场景代码会导致启动失败。提交前在 `server/` 执行 `mvn -Pintegration verify`，并在 `web/` 执行 `npm run lint:openapi`。

## 创建与升级

登录后通过 `GET /api/v1/workspaces/templates` 查看模板。向 `POST /api/v1/workspaces` 提交以下请求可只复制其中两个业务角色，创建者仍仅负责管理。

```json
{
  "name": "自然科普编辑室",
  "timezone": "Asia/Shanghai",
  "templateCode": "PUBLISHING",
  "templateRoles": ["OPERATOR", "REVIEWER"]
}
```

省略 `templateRoles` 会复制全部预设角色，传空数组不复制。可选 `enabledFeatures` 替换推荐组合。只有同时提供 `joinAsProducer: true` 和 `includeSamples: true` 才会创建示例草稿。任何步骤失败都会回滚该次创建。

空间保存原始场景代码，用于首页提示。模板的角色、目录和功能只在创建时复制，修改或移除目录项不会覆盖旧空间的业务数据、角色或权限。移除后相应空间不再展示该行业引导，浏览器会隐藏引用失效模板的本机组合。
