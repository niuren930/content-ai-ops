-- 只记录新批次实际启用的行业统计，不以当前模板回填历史。
CREATE TABLE industry_snapshot (
    workspace_id UUID NOT NULL,
    run_id UUID NOT NULL,
    payload JSONB NOT NULL CHECK (jsonb_typeof(payload) = 'array' AND jsonb_array_length(payload) > 0),
    PRIMARY KEY (workspace_id, run_id),
    FOREIGN KEY (workspace_id, run_id) REFERENCES coverage_run(workspace_id, id)
);
COMMENT ON TABLE industry_snapshot IS '与覆盖批次同事务冻结的行业统计，按空间与批次唯一定位，观察时间沿用批次的 UTC 时间';
COMMENT ON COLUMN industry_snapshot.workspace_id IS '所属工作空间标识，禁止跨空间读取其他行业结果';
COMMENT ON COLUMN industry_snapshot.run_id IS '已完成覆盖批次标识，与原需求修订、观察时间和输入水位对应';
COMMENT ON COLUMN industry_snapshot.payload IS '按模块、行为版本与配置代次分组的 JSON 数组，含指标定义、模板、可筛选且可导出的维度、汇总和分组值、证据修订标识，数量单位为项或份，百分比保留一位小数';
COMMENT ON COLUMN report_snapshot.template IS '报告模板稳定键，core.readiness 准备、core.production 制作、core.usage 使用，行业模板采用模块键加点和模板名';
