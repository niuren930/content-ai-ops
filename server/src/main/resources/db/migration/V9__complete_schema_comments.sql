-- 仅补充历史表遗漏的字段注释，不修改已发布迁移的 Flyway 校验和，也不改变表结构或业务数据。
COMMENT ON COLUMN outbox_event.id IS '事务性 Outbox 事件主键，由数据库或应用生成 UUID';
COMMENT ON COLUMN file_processing_task.id IS '文件异步处理任务主键，由数据库或应用生成 UUID';
