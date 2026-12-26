-- D3：内容准备计划、不可变需求修订、覆盖批次、缺口和制作单交付闭环。
CREATE TABLE planning_plan (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    title VARCHAR(512) NOT NULL,
    purpose VARCHAR(32) NOT NULL CHECK (purpose IN ('INTERNAL','EXTERNAL','RESTRICTED')),
    audience VARCHAR(160) NOT NULL,
    channel VARCHAR(160) NOT NULL,
    region VARCHAR(160) NOT NULL,
    timezone VARCHAR(64) NOT NULL,
    use_from TIMESTAMPTZ NOT NULL,
    use_until TIMESTAMPTZ NOT NULL,
    preparation_deadline TIMESTAMPTZ NOT NULL,
    owner_id UUID NOT NULL REFERENCES user_account(id),
    status VARCHAR(32) NOT NULL CHECK (status IN ('DRAFT','ACTIVE','ENDED','CANCELLED')),
    revision_no INTEGER NOT NULL DEFAULT 1 CHECK (revision_no > 0),
    request_key UUID NOT NULL,
    created_by UUID NOT NULL REFERENCES user_account(id),
    created_at TIMESTAMPTZ NOT NULL,
    updated_by UUID NOT NULL REFERENCES user_account(id),
    updated_at TIMESTAMPTZ NOT NULL,
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, created_by, request_key),
    CHECK (use_from < use_until),
    CHECK (preparation_deadline <= use_from)
);

CREATE TABLE planning_requirement (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    plan_id UUID NOT NULL,
    stable_key VARCHAR(100) NOT NULL,
    current_revision_no INTEGER NOT NULL DEFAULT 1 CHECK (current_revision_no > 0),
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE','INACTIVE')),
    created_by UUID NOT NULL REFERENCES user_account(id),
    created_at TIMESTAMPTZ NOT NULL,
    updated_by UUID NOT NULL REFERENCES user_account(id),
    updated_at TIMESTAMPTZ NOT NULL,
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, plan_id, stable_key),
    FOREIGN KEY (workspace_id, plan_id) REFERENCES planning_plan(workspace_id, id)
);

CREATE TABLE planning_requirement_revision (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    requirement_id UUID NOT NULL,
    revision_no INTEGER NOT NULL CHECK (revision_no > 0),
    title VARCHAR(512) NOT NULL,
    type_code VARCHAR(64) NOT NULL,
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    required BOOLEAN NOT NULL,
    deadline_at TIMESTAMPTZ NOT NULL,
    acceptance_items JSONB NOT NULL,
    change_reason VARCHAR(1000) NOT NULL,
    created_by UUID NOT NULL REFERENCES user_account(id),
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, requirement_id, revision_no),
    FOREIGN KEY (workspace_id, requirement_id) REFERENCES planning_requirement(workspace_id, id)
);

CREATE TABLE coverage_run (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    plan_id UUID NOT NULL,
    plan_revision_no INTEGER NOT NULL CHECK (plan_revision_no > 0),
    run_number INTEGER NOT NULL CHECK (run_number > 0),
    rules_version VARCHAR(32) NOT NULL,
    as_of TIMESTAMPTZ NOT NULL,
    input_watermark JSONB NOT NULL,
    channel_readiness_status VARCHAR(32) NOT NULL CHECK (channel_readiness_status IN ('NOT_CONNECTED','READY')),
    summary JSONB NOT NULL,
    plan_snapshot JSONB NOT NULL,
    request_key UUID NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('COMPLETED','FAILED')),
    created_by UUID NOT NULL REFERENCES user_account(id),
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, plan_id, run_number),
    UNIQUE (workspace_id, created_by, request_key),
    FOREIGN KEY (workspace_id, plan_id) REFERENCES planning_plan(workspace_id, id)
);

CREATE TABLE coverage_line (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    run_id UUID NOT NULL,
    requirement_id UUID NOT NULL,
    requirement_revision_id UUID NOT NULL,
    stable_key VARCHAR(100) NOT NULL,
    title VARCHAR(512) NOT NULL,
    type_code VARCHAR(64) NOT NULL,
    required_item BOOLEAN NOT NULL,
    deadline_at TIMESTAMPTZ NOT NULL,
    required_quantity INTEGER NOT NULL CHECK (required_quantity > 0),
    eligible_quantity INTEGER NOT NULL CHECK (eligible_quantity >= 0),
    ready_quantity INTEGER NOT NULL CHECK (ready_quantity >= 0),
    missing_quantity INTEGER NOT NULL CHECK (missing_quantity >= 0),
    pending_listing_quantity INTEGER NOT NULL CHECK (pending_listing_quantity >= 0),
    exclusions JSONB NOT NULL,
    selected_version_ids JSONB NOT NULL,
    selected_asset_ids JSONB NOT NULL,
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, run_id, requirement_id),
    FOREIGN KEY (workspace_id, run_id) REFERENCES coverage_run(workspace_id, id),
    FOREIGN KEY (workspace_id, requirement_id) REFERENCES planning_requirement(workspace_id, id),
    FOREIGN KEY (workspace_id, requirement_revision_id) REFERENCES planning_requirement_revision(workspace_id, id),
    CHECK (eligible_quantity <= required_quantity),
    CHECK (ready_quantity <= eligible_quantity),
    CHECK (missing_quantity = required_quantity - eligible_quantity),
    CHECK (pending_listing_quantity = eligible_quantity - ready_quantity)
);

CREATE TABLE gap (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    plan_id UUID NOT NULL,
    requirement_id UUID NOT NULL,
    requirement_revision_id UUID NOT NULL,
    latest_run_id UUID NOT NULL,
    stable_key VARCHAR(100) NOT NULL,
    audience VARCHAR(160) NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('OPEN','CLOSED')),
    episode INTEGER NOT NULL DEFAULT 1 CHECK (episode > 0),
    missing_quantity INTEGER NOT NULL CHECK (missing_quantity >= 0),
    reserved_quantity INTEGER NOT NULL DEFAULT 0 CHECK (reserved_quantity >= 0),
    fulfilled_quantity INTEGER NOT NULL DEFAULT 0 CHECK (fulfilled_quantity >= 0),
    last_closed_at TIMESTAMPTZ,
    closed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, plan_id, requirement_id, audience),
    FOREIGN KEY (workspace_id, plan_id) REFERENCES planning_plan(workspace_id, id),
    FOREIGN KEY (workspace_id, requirement_id) REFERENCES planning_requirement(workspace_id, id),
    FOREIGN KEY (workspace_id, requirement_revision_id) REFERENCES planning_requirement_revision(workspace_id, id),
    FOREIGN KEY (workspace_id, latest_run_id) REFERENCES coverage_run(workspace_id, id)
);

CREATE TABLE work_order (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    plan_id UUID NOT NULL,
    requirement_id UUID NOT NULL,
    requirement_revision_id UUID NOT NULL,
    coverage_run_id UUID NOT NULL,
    gap_id UUID NOT NULL,
    request_key UUID NOT NULL,
    path VARCHAR(16) NOT NULL CHECK (path IN ('CREATE','REVISE','SOURCE')),
    title VARCHAR(512) NOT NULL,
    type_code VARCHAR(64) NOT NULL,
    format_spec VARCHAR(1000) NOT NULL,
    quantity INTEGER NOT NULL CHECK (quantity = 1),
    purpose VARCHAR(32) NOT NULL CHECK (purpose IN ('INTERNAL','EXTERNAL','RESTRICTED')),
    audience VARCHAR(160) NOT NULL,
    channel VARCHAR(160) NOT NULL,
    region VARCHAR(160) NOT NULL,
    use_from TIMESTAMPTZ NOT NULL,
    use_until TIMESTAMPTZ NOT NULL,
    assignee_id UUID REFERENCES user_account(id),
    reviewer_id UUID NOT NULL REFERENCES user_account(id),
    due_at TIMESTAMPTZ NOT NULL,
    requirement_deadline_at TIMESTAMPTZ NOT NULL,
    acceptance_items JSONB NOT NULL,
    staging_asset_id UUID NOT NULL,
    target_asset_id UUID,
    status VARCHAR(32) NOT NULL CHECK (status IN ('UNASSIGNED','ASSIGNED','IN_PROGRESS','IN_REVIEW','CHANGES_REQUESTED','APPROVED','CANCELLED','PUBLISHED')),
    current_deliverable_id UUID,
    approved_deliverable_id UUID,
    published_version_id UUID,
    rejected_reason VARCHAR(1000),
    cancel_reason VARCHAR(1000),
    accepted_at TIMESTAMPTZ,
    submitted_at TIMESTAMPTZ,
    approved_at TIMESTAMPTZ,
    published_at TIMESTAMPTZ,
    created_by UUID NOT NULL REFERENCES user_account(id),
    created_at TIMESTAMPTZ NOT NULL,
    updated_by UUID NOT NULL REFERENCES user_account(id),
    updated_at TIMESTAMPTZ NOT NULL,
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, created_by, request_key),
    FOREIGN KEY (workspace_id, plan_id) REFERENCES planning_plan(workspace_id, id),
    FOREIGN KEY (workspace_id, requirement_id) REFERENCES planning_requirement(workspace_id, id),
    FOREIGN KEY (workspace_id, requirement_revision_id) REFERENCES planning_requirement_revision(workspace_id, id),
    FOREIGN KEY (workspace_id, coverage_run_id) REFERENCES coverage_run(workspace_id, id),
    FOREIGN KEY (workspace_id, gap_id) REFERENCES gap(workspace_id, id),
    FOREIGN KEY (workspace_id, staging_asset_id) REFERENCES asset(workspace_id, id),
    FOREIGN KEY (workspace_id, target_asset_id) REFERENCES asset(workspace_id, id),
    CHECK (use_from < use_until),
    CHECK (due_at <= requirement_deadline_at),
    CHECK (assignee_id IS NULL OR assignee_id <> reviewer_id)
);

CREATE TABLE deliverable_version (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    work_order_id UUID NOT NULL,
    submission_number INTEGER NOT NULL CHECK (submission_number > 0),
    request_key UUID NOT NULL,
    title VARCHAR(512) NOT NULL,
    file_ids JSONB NOT NULL,
    file_digests JSONB NOT NULL,
    source_license JSONB NOT NULL,
    evidence JSONB NOT NULL,
    notes VARCHAR(2000) NOT NULL,
    status VARCHAR(32) NOT NULL CHECK (status IN ('SUBMITTED','CHANGES_REQUESTED','APPROVED')),
    submitted_by UUID NOT NULL REFERENCES user_account(id),
    submitted_at TIMESTAMPTZ NOT NULL,
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, work_order_id, submission_number),
    UNIQUE (workspace_id, work_order_id, submitted_by, request_key),
    FOREIGN KEY (workspace_id, work_order_id) REFERENCES work_order(workspace_id, id)
);

ALTER TABLE work_order
    ADD CONSTRAINT work_order_current_deliverable_fk
        FOREIGN KEY (workspace_id, current_deliverable_id) REFERENCES deliverable_version(workspace_id, id),
    ADD CONSTRAINT work_order_approved_deliverable_fk
        FOREIGN KEY (workspace_id, approved_deliverable_id) REFERENCES deliverable_version(workspace_id, id),
    ADD CONSTRAINT work_order_published_version_fk
        FOREIGN KEY (workspace_id, published_version_id) REFERENCES asset_version(workspace_id, id);

CREATE TABLE deliverable_review (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    work_order_id UUID NOT NULL,
    deliverable_id UUID NOT NULL,
    reviewer_id UUID NOT NULL REFERENCES user_account(id),
    approved BOOLEAN NOT NULL,
    reason VARCHAR(2000) NOT NULL,
    checks JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, deliverable_id),
    FOREIGN KEY (workspace_id, work_order_id) REFERENCES work_order(workspace_id, id),
    FOREIGN KEY (workspace_id, deliverable_id) REFERENCES deliverable_version(workspace_id, id)
);

CREATE TABLE work_order_event (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    work_order_id UUID NOT NULL,
    actor_id UUID NOT NULL REFERENCES user_account(id),
    event_type VARCHAR(64) NOT NULL,
    detail VARCHAR(1000) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (workspace_id, work_order_id) REFERENCES work_order(workspace_id, id)
);

CREATE INDEX idx_planning_plan_workspace_status ON planning_plan(workspace_id, status, created_at DESC);
CREATE INDEX idx_requirement_plan ON planning_requirement(workspace_id, plan_id, stable_key);
CREATE INDEX idx_requirement_revision_requirement ON planning_requirement_revision(workspace_id, requirement_id, revision_no DESC);
CREATE INDEX idx_coverage_run_plan ON coverage_run(workspace_id, plan_id, run_number DESC);
CREATE INDEX idx_gap_plan_status ON gap(workspace_id, plan_id, status, missing_quantity DESC);
CREATE INDEX idx_work_order_workspace_status ON work_order(workspace_id, status, due_at, id);
CREATE INDEX idx_work_order_assignee ON work_order(workspace_id, assignee_id, status);
CREATE INDEX idx_work_order_reviewer ON work_order(workspace_id, reviewer_id, status);
CREATE INDEX idx_work_order_staging_asset ON work_order(workspace_id, staging_asset_id);
CREATE INDEX idx_deliverable_order ON deliverable_version(workspace_id, work_order_id, submission_number DESC);
CREATE INDEX idx_work_order_event_order ON work_order_event(workspace_id, work_order_id, created_at, id);
COMMENT ON INDEX idx_work_order_staging_asset IS '制作单暂存资产索引：按工作空间和暂存资产判断草稿文件隔离';

COMMENT ON TABLE planning_plan IS '内容准备计划：固化发放用途、受众、渠道、地域、时间窗口和责任人';
COMMENT ON COLUMN planning_plan.id IS '计划主键，由应用生成 UUID';
COMMENT ON COLUMN planning_plan.workspace_id IS '所属工作空间 ID，所有计划和子对象查询必须限定该空间';
COMMENT ON COLUMN planning_plan.title IS '计划标题，最多 512 个字符';
COMMENT ON COLUMN planning_plan.purpose IS '允许用途取值：INTERNAL 内部、EXTERNAL 对外、RESTRICTED 受限使用';
COMMENT ON COLUMN planning_plan.audience IS '计划目标受众或受众组稳定标识';
COMMENT ON COLUMN planning_plan.channel IS '计划使用的发放或受控领取渠道标识';
COMMENT ON COLUMN planning_plan.region IS '内容使用地域标识，用于许可覆盖判断';
COMMENT ON COLUMN planning_plan.timezone IS '计划解释和展示时间使用的 IANA 时区名，数据库时间仍保存为 UTC';
COMMENT ON COLUMN planning_plan.use_from IS '发放或使用窗口开始时间，带时区并以 UTC 保存，区间为左闭';
COMMENT ON COLUMN planning_plan.use_until IS '发放或使用窗口结束时间，带时区并以 UTC 保存，区间为右开';
COMMENT ON COLUMN planning_plan.preparation_deadline IS '发放前准备截止时间，带时区并以 UTC 保存，不得晚于使用窗口开始时间';
COMMENT ON COLUMN planning_plan.owner_id IS '计划负责人用户账户 ID，必须为有效空间成员';
COMMENT ON COLUMN planning_plan.status IS '计划状态：DRAFT 草稿、ACTIVE 已启用、ENDED 已结束、CANCELLED 已取消';
COMMENT ON COLUMN planning_plan.revision_no IS '计划及需求配置修订号，从 1 开始递增；覆盖批次冻结引用该修订';
COMMENT ON COLUMN planning_plan.request_key IS '计划创建幂等键，同一工作空间、创建人和键不重复创建计划';
COMMENT ON COLUMN planning_plan.created_by IS '计划创建人用户账户 ID';
COMMENT ON COLUMN planning_plan.created_at IS '计划创建时间，带时区并以 UTC 保存';
COMMENT ON COLUMN planning_plan.updated_by IS '最近修改计划配置的用户账户 ID';
COMMENT ON COLUMN planning_plan.updated_at IS '最近修改计划配置的时间，带时区并以 UTC 保存';
COMMENT ON COLUMN planning_plan.lock_version IS '计划配置乐观锁版本号，每次成功修改递增';

COMMENT ON TABLE planning_requirement IS '计划需求稳定身份：同一计划内以稳定键关联持续缺口，当前修订号指向只追加的需求修订';
COMMENT ON COLUMN planning_requirement.id IS '需求稳定身份主键，由应用生成 UUID';
COMMENT ON COLUMN planning_requirement.workspace_id IS '所属工作空间 ID，与计划关联时共同校验空间隔离';
COMMENT ON COLUMN planning_requirement.plan_id IS '所属内容准备计划 ID';
COMMENT ON COLUMN planning_requirement.stable_key IS '计划内需求稳定键，最多 100 个字符；重算和重开缺口沿用它';
COMMENT ON COLUMN planning_requirement.current_revision_no IS '当前生效需求修订号，从 1 开始递增；历史批次仍引用旧修订 ID';
COMMENT ON COLUMN planning_requirement.status IS '需求启用状态：ACTIVE 启用计入覆盖、INACTIVE 停用不计入分母';
COMMENT ON COLUMN planning_requirement.created_by IS '需求稳定身份创建人用户账户 ID';
COMMENT ON COLUMN planning_requirement.created_at IS '需求稳定身份创建时间，带时区并以 UTC 保存';
COMMENT ON COLUMN planning_requirement.updated_by IS '最近修改需求状态或修订的用户账户 ID';
COMMENT ON COLUMN planning_requirement.updated_at IS '最近修改需求状态或修订的时间，带时区并以 UTC 保存';
COMMENT ON COLUMN planning_requirement.lock_version IS '需求配置乐观锁版本号，每次成功修改递增';

COMMENT ON TABLE planning_requirement_revision IS '不可变需求修订：目标数量、资料类型、必需性、截止时间和验收项按次冻结';
COMMENT ON COLUMN planning_requirement_revision.id IS '需求修订主键，由应用生成 UUID；旧修订不原地覆盖';
COMMENT ON COLUMN planning_requirement_revision.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN planning_requirement_revision.requirement_id IS '所属计划需求稳定身份 ID';
COMMENT ON COLUMN planning_requirement_revision.revision_no IS '需求修订号，在同一需求内从 1 开始递增';
COMMENT ON COLUMN planning_requirement_revision.title IS '需求项标题或资料说明，最多 512 个字符';
COMMENT ON COLUMN planning_requirement_revision.type_code IS '期望资产资料类型编码，只允许 1 至 64 位字母、数字或 ._-';
COMMENT ON COLUMN planning_requirement_revision.quantity IS '目标内容份数，必须为正整数';
COMMENT ON COLUMN planning_requirement_revision.required IS '是否为必需项；必需项计入缺口和分母，可选项仅列示';
COMMENT ON COLUMN planning_requirement_revision.deadline_at IS '该需求项计划交付截止时间，带时区并以 UTC 保存';
COMMENT ON COLUMN planning_requirement_revision.acceptance_items IS '冻结验收项编码数组 JSON，元素为 1 至 40 位大写编码，供稿件逐项举证和审核';
COMMENT ON COLUMN planning_requirement_revision.change_reason IS '创建或修改需求修订的原因，最多 1000 个字符';
COMMENT ON COLUMN planning_requirement_revision.created_by IS '创建该需求修订的用户账户 ID';
COMMENT ON COLUMN planning_requirement_revision.created_at IS '需求修订创建时间，带时区并以 UTC 保存';

COMMENT ON TABLE coverage_run IS '覆盖计算批次：按计划修订、规则版本、数据水位和计算时间冻结一次完整结果';
COMMENT ON COLUMN coverage_run.id IS '覆盖批次主键，由应用生成 UUID；成功后只读不可覆盖';
COMMENT ON COLUMN coverage_run.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN coverage_run.plan_id IS '计划覆盖的内容准备计划 ID';
COMMENT ON COLUMN coverage_run.plan_revision_no IS '计算时冻结的计划配置修订号';
COMMENT ON COLUMN coverage_run.run_number IS '同一计划内覆盖批次序号，从 1 开始递增';
COMMENT ON COLUMN coverage_run.rules_version IS '覆盖计算规则版本代码，用于区分算法语义变化';
COMMENT ON COLUMN coverage_run.as_of IS '本次计算采用的业务时点，带时区并以 UTC 保存';
COMMENT ON COLUMN coverage_run.input_watermark IS '输入数据水位 JSON：波次、计划修订、需求修订及候选版本数量摘要';
COMMENT ON COLUMN coverage_run.channel_readiness_status IS '渠道就绪能力状态：NOT_CONNECTED 渠道回执尚未接入、READY 已接入';
COMMENT ON COLUMN coverage_run.summary IS '覆盖汇总 JSON：目标数、合格数、就绪数、缺件数、待上架数及整包是否齐备';
COMMENT ON COLUMN coverage_run.plan_snapshot IS '计算时计划快照 JSON：用途、受众、渠道、地域、窗口、负责人和截止时间';
COMMENT ON COLUMN coverage_run.request_key IS '覆盖计算幂等键，同一创建人与键重试返回同一批次';
COMMENT ON COLUMN coverage_run.status IS '计算状态：COMPLETED 完整成功、FAILED 失败且不得覆盖上一完整批次';
COMMENT ON COLUMN coverage_run.created_by IS '发起计算的用户账户 ID';
COMMENT ON COLUMN coverage_run.created_at IS '覆盖批次创建时间，带时区并以 UTC 保存';

COMMENT ON TABLE coverage_line IS '覆盖批次需求行：冻结每项 q/a/r、缺口、待上架、排除原因及入选版本';
COMMENT ON COLUMN coverage_line.id IS '覆盖需求行主键，由应用生成 UUID';
COMMENT ON COLUMN coverage_line.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN coverage_line.run_id IS '所属覆盖计算批次 ID';
COMMENT ON COLUMN coverage_line.requirement_id IS '对应的计划需求稳定身份 ID';
COMMENT ON COLUMN coverage_line.requirement_revision_id IS '本次计算冻结的需求修订 ID';
COMMENT ON COLUMN coverage_line.stable_key IS '计算时需求稳定键快照';
COMMENT ON COLUMN coverage_line.title IS '计算时需求标题快照';
COMMENT ON COLUMN coverage_line.type_code IS '计算时期望资料类型编码快照';
COMMENT ON COLUMN coverage_line.required_item IS '计算时是否为必需项的布尔快照';
COMMENT ON COLUMN coverage_line.deadline_at IS '计算时该需求交付截止时间，带时区并以 UTC 保存';
COMMENT ON COLUMN coverage_line.required_quantity IS '需求目标份数 q，必须为正整数';
COMMENT ON COLUMN coverage_line.eligible_quantity IS '合格独立资产份数 a，封顶不超过 q；表示当前内容覆盖';
COMMENT ON COLUMN coverage_line.ready_quantity IS '内容就绪份数 r；未接入渠道回执时与合格数一致但不得解释为渠道已就绪';
COMMENT ON COLUMN coverage_line.missing_quantity IS '内容缺件份数 q-a；必需项大于零时形成或重开缺口';
COMMENT ON COLUMN coverage_line.pending_listing_quantity IS '待上架份数 a-r；渠道回执未接入时为零';
COMMENT ON COLUMN coverage_line.exclusions IS '排除原因摘要 JSON 数组，每项包含 reason 原因码与 count 资产数量';
COMMENT ON COLUMN coverage_line.selected_version_ids IS '入选的具体资产版本 ID 数组 JSON，最多等于目标份数，供页面跳转与后续派单';
COMMENT ON COLUMN coverage_line.selected_asset_ids IS '入选合格资产 ID 数组 JSON，与 selected_version_ids 按位置对应，供页面直接打开资产';

COMMENT ON TABLE gap IS '持续缺口：同一计划、需求和受众场景复用同一记录，重开后保留上一关闭时间';
COMMENT ON COLUMN gap.id IS '缺口主键，由应用生成 UUID';
COMMENT ON COLUMN gap.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN gap.plan_id IS '缺口所属内容准备计划 ID';
COMMENT ON COLUMN gap.requirement_id IS '缺口对应的计划需求稳定身份 ID';
COMMENT ON COLUMN gap.requirement_revision_id IS '最近一次完整覆盖批次使用的需求修订 ID';
COMMENT ON COLUMN gap.latest_run_id IS '最近一次确认或重开该缺口的完整覆盖批次 ID';
COMMENT ON COLUMN gap.stable_key IS '缺口对应需求稳定键快照';
COMMENT ON COLUMN gap.audience IS '缺口对应受众场景标识，与计划受众快照一致';
COMMENT ON COLUMN gap.status IS '缺口状态：OPEN 未满足、CLOSED 最近批次已满足';
COMMENT ON COLUMN gap.episode IS '缺口重开轮次，从 1 开始；补齐后再次缺件时递增并保留上一关闭时间';
COMMENT ON COLUMN gap.missing_quantity IS '最近完整批次的缺件份数，不等于扣除制作单预占后的可派数量';
COMMENT ON COLUMN gap.reserved_quantity IS '活动制作单预占份数；取消释放，发布时转入已履行数量';
COMMENT ON COLUMN gap.fulfilled_quantity IS '本轮覆盖批次之后已发布入库份数；重算生成新批次时清零';
COMMENT ON COLUMN gap.last_closed_at IS '上一次缺口关闭时间，重开时保留，带时区并以 UTC 保存';
COMMENT ON COLUMN gap.closed_at IS '当前这一轮缺口关闭时间；状态为 OPEN 时为空，带时区并以 UTC 保存';
COMMENT ON COLUMN gap.created_at IS '缺口首次创建时间，带时区并以 UTC 保存';
COMMENT ON COLUMN gap.updated_at IS '缺口最近状态或数量更新时间，带时区并以 UTC 保存';
COMMENT ON COLUMN gap.lock_version IS '缺口预占、释放或重算更新的乐观锁版本号';

COMMENT ON TABLE work_order IS '制作单：从缺口预占份额，冻结用途、时限、制作人、审核人和验收项并追踪交付';
COMMENT ON COLUMN work_order.id IS '制作单主键，由应用生成 UUID';
COMMENT ON COLUMN work_order.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN work_order.plan_id IS '制作单来源计划 ID';
COMMENT ON COLUMN work_order.requirement_id IS '制作单对应计划需求稳定身份 ID';
COMMENT ON COLUMN work_order.requirement_revision_id IS '制作单冻结引用的需求修订 ID，需求已修订时禁止用旧快照派单';
COMMENT ON COLUMN work_order.coverage_run_id IS '制作单来源覆盖批次 ID，用于复核缺口数量';
COMMENT ON COLUMN work_order.gap_id IS '制作单预占的持续缺口 ID';
COMMENT ON COLUMN work_order.request_key IS '制作单创建幂等键，同一创建人和键重复提交返回原单且不重复预占';
COMMENT ON COLUMN work_order.path IS '补缺路径：CREATE 新制、REVISE 修订、SOURCE 外部补充；REUSE 不创建制作单';
COMMENT ON COLUMN work_order.title IS '制作单标题与目标稿标题，最多 512 个字符';
COMMENT ON COLUMN work_order.type_code IS '目标资料类型编码，继承自冻结需求修订';
COMMENT ON COLUMN work_order.format_spec IS '可验收的交付格式说明，非空且最多 1000 个字符';
COMMENT ON COLUMN work_order.quantity IS '本单预占和交付份数；首期固定为 1，多份需求须拆成多张制作单';
COMMENT ON COLUMN work_order.purpose IS '制作单冻结的允许用途：INTERNAL、EXTERNAL 或 RESTRICTED';
COMMENT ON COLUMN work_order.audience IS '制作单冻结的目标受众标识';
COMMENT ON COLUMN work_order.channel IS '制作单冻结的渠道标识';
COMMENT ON COLUMN work_order.region IS '制作单冻结的使用地域标识';
COMMENT ON COLUMN work_order.use_from IS '制作单冻结的使用窗口开始时间，UTC 保存且左闭';
COMMENT ON COLUMN work_order.use_until IS '制作单冻结的使用窗口结束时间，UTC 保存且右开';
COMMENT ON COLUMN work_order.assignee_id IS '受派制作人用户账户 ID；待分派时为空，接单前不得提交稿件';
COMMENT ON COLUMN work_order.reviewer_id IS '独立审核人用户账户 ID，必须拥有审核权且不得等于制作人或稿件提交人';
COMMENT ON COLUMN work_order.due_at IS '制作稿交付截止时间，带时区并以 UTC 保存';
COMMENT ON COLUMN work_order.requirement_deadline_at IS '制作单冻结的需求修订截止时间，UTC 保存；交付截止不得晚于该时间';
COMMENT ON COLUMN work_order.acceptance_items IS '制作单冻结验收项编码数组 JSON，稿件须逐项提交证据并由审核人逐项判定';
COMMENT ON COLUMN work_order.staging_asset_id IS '为本单稿件上传创建的草稿暂存资产 ID，制作人通过既有文件上传入口关联文件';
COMMENT ON COLUMN work_order.target_asset_id IS '修订既有资产时的正式目标资产 ID；新制或外部补充为空，发布时落在新资产';
COMMENT ON COLUMN work_order.status IS '制作单状态：UNASSIGNED/ASSIGNED/IN_PROGRESS/IN_REVIEW/CHANGES_REQUESTED/APPROVED/CANCELLED/PUBLISHED';
COMMENT ON COLUMN work_order.current_deliverable_id IS '当前待审或最近提交的不可变稿件版本 ID';
COMMENT ON COLUMN work_order.approved_deliverable_id IS '最近审核通过的稿件版本 ID；退回不设置，发布只能使用该稿';
COMMENT ON COLUMN work_order.published_version_id IS '通过本单发布生成的正式资产版本 ID；发布完成后非空且不可再次发布';
COMMENT ON COLUMN work_order.rejected_reason IS '制作人最近一次拒接原因，重新分派后保留历史事件但当前字段可为空';
COMMENT ON COLUMN work_order.cancel_reason IS '取消原因，非取消状态为空';
COMMENT ON COLUMN work_order.accepted_at IS '制作人最近一次接单时间，UTC 保存';
COMMENT ON COLUMN work_order.submitted_at IS '当前稿件最近提交时间，UTC 保存';
COMMENT ON COLUMN work_order.approved_at IS '当前通过稿审核通过时间，UTC 保存';
COMMENT ON COLUMN work_order.published_at IS '通过稿正式入库时间，UTC 保存';
COMMENT ON COLUMN work_order.created_by IS '制作单创建人用户账户 ID，通常为运营负责人';
COMMENT ON COLUMN work_order.created_at IS '制作单创建时间，UTC 保存';
COMMENT ON COLUMN work_order.updated_by IS '最近更新制作单操作人用户账户 ID';
COMMENT ON COLUMN work_order.updated_at IS '制作单最近更新时间，UTC 保存';
COMMENT ON COLUMN work_order.lock_version IS '制作单状态和稿件指针的乐观锁版本号，每次成功操作递增';

COMMENT ON TABLE deliverable_version IS '不可变制作稿件：每次提交建立新版本并冻结文件、摘要、来源许可、证据与提交人';
COMMENT ON COLUMN deliverable_version.id IS '稿件版本主键，由应用生成 UUID';
COMMENT ON COLUMN deliverable_version.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN deliverable_version.work_order_id IS '所属制作单 ID';
COMMENT ON COLUMN deliverable_version.submission_number IS '同一制作单内稿件提交序号，从 1 开始递增';
COMMENT ON COLUMN deliverable_version.request_key IS '稿件提交幂等键，同一提交人、制作单和键不重复创建稿件版本';
COMMENT ON COLUMN deliverable_version.title IS '稿件版本标题，最多 512 个字符';
COMMENT ON COLUMN deliverable_version.file_ids IS '冻结引用文件 ID 数组 JSON，文件必须关联至本单暂存资产且由提交人上传';
COMMENT ON COLUMN deliverable_version.file_digests IS '提交时冻结的文件 SHA-256 摘要映射 JSON，键为文件 ID，值为摘要，发布前须复核';
COMMENT ON COLUMN deliverable_version.source_license IS '冻结来源许可声明 JSON，包含来源、证据、允许用途、受众、渠道、地域和有效期';
COMMENT ON COLUMN deliverable_version.evidence IS '冻结验收项举证映射 JSON，键必须完整覆盖制作单验收项，值为提交人说明';
COMMENT ON COLUMN deliverable_version.notes IS '提交说明或返工修订说明，最多 2000 个字符';
COMMENT ON COLUMN deliverable_version.status IS '稿件审核状态：SUBMITTED 待审核、CHANGES_REQUESTED 已退回、APPROVED 已通过';
COMMENT ON COLUMN deliverable_version.submitted_by IS '稿件提交人用户账户 ID，不能同时担任该稿件审核人';
COMMENT ON COLUMN deliverable_version.submitted_at IS '稿件提交时间，带时区并以 UTC 保存';
COMMENT ON COLUMN deliverable_version.lock_version IS '稿件审核状态的乐观锁版本号，每次审核变更递增但不修改冻结内容';

COMMENT ON TABLE deliverable_review IS '稿件逐项审核记录：每次稿件版本最多一条决定，退回和通过历史随稿件永久保留';
COMMENT ON COLUMN deliverable_review.id IS '稿件审核记录主键，由应用生成 UUID';
COMMENT ON COLUMN deliverable_review.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN deliverable_review.work_order_id IS '所属制作单 ID';
COMMENT ON COLUMN deliverable_review.deliverable_id IS '被审核的不可变稿件版本 ID，同一稿件最多一条审核决定';
COMMENT ON COLUMN deliverable_review.reviewer_id IS '实际审核人用户账户 ID，必须为受派审核人且不是稿件提交人';
COMMENT ON COLUMN deliverable_review.approved IS '审核结论：true 通过、false 退回修订';
COMMENT ON COLUMN deliverable_review.reason IS '审核说明；退回时必填，批准时可为空字符串但接口要求给出说明';
COMMENT ON COLUMN deliverable_review.checks IS '逐项审核结果 JSON，键必须完整覆盖验收项，值取 PASS 通过、ISSUE 有问题、NOT_APPLICABLE 不适用';
COMMENT ON COLUMN deliverable_review.created_at IS '审核决定发生时间，带时区并以 UTC 保存';

COMMENT ON TABLE work_order_event IS '制作单时间线：记录分派、接单、拒接、提交、审核、取消和发布的追加事件';
COMMENT ON COLUMN work_order_event.id IS '制作单事件主键，由应用生成 UUID';
COMMENT ON COLUMN work_order_event.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN work_order_event.work_order_id IS '所属制作单 ID';
COMMENT ON COLUMN work_order_event.actor_id IS '执行本次动作的用户账户 ID';
COMMENT ON COLUMN work_order_event.event_type IS '事件类型代码，如 CREATED、ASSIGNED、ACCEPTED、SUBMITTED、REVIEWED、CANCELLED、PUBLISHED';
COMMENT ON COLUMN work_order_event.detail IS '事件说明或原因，保留当时提交的文本，最多 1000 个字符';
COMMENT ON COLUMN work_order_event.created_at IS '事件发生时间，带时区并以 UTC 保存';
