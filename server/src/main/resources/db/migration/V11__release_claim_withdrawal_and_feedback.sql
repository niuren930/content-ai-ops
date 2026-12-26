-- D4：显式成员受众、发布清单、渠道回执、受控领取、撤回处置和反馈闭环。
CREATE TABLE membership_audience (
    workspace_id UUID NOT NULL,
    user_id UUID NOT NULL,
    audience VARCHAR(160) NOT NULL,
    PRIMARY KEY (workspace_id, user_id, audience),
    CONSTRAINT membership_audience_member_fk FOREIGN KEY (workspace_id, user_id)
        REFERENCES membership(workspace_id, user_id),
    CONSTRAINT membership_audience_not_blank CHECK (length(trim(audience)) > 0)
);

CREATE TABLE content_release (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    plan_id UUID NOT NULL,
    status VARCHAR(32) NOT NULL CHECK (status IN ('DRAFT','LOCKED','OPEN','CLOSED','INVALIDATED')),
    current_revision_no INTEGER NOT NULL CHECK (current_revision_no > 0),
    request_key UUID NOT NULL,
    created_by UUID NOT NULL REFERENCES user_account(id),
    created_at TIMESTAMPTZ NOT NULL,
    updated_by UUID NOT NULL REFERENCES user_account(id),
    updated_at TIMESTAMPTZ NOT NULL,
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, created_by, request_key),
    FOREIGN KEY (workspace_id, plan_id) REFERENCES planning_plan(workspace_id, id)
);

CREATE TABLE release_revision (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    release_id UUID NOT NULL,
    revision_no INTEGER NOT NULL CHECK (revision_no > 0),
    title VARCHAR(512) NOT NULL,
    purpose VARCHAR(32) NOT NULL CHECK (purpose IN ('INTERNAL','EXTERNAL','RESTRICTED')),
    audience VARCHAR(160) NOT NULL,
    channel VARCHAR(160) NOT NULL,
    region VARCHAR(160) NOT NULL,
    timezone VARCHAR(64) NOT NULL,
    use_from TIMESTAMPTZ NOT NULL,
    use_until TIMESTAMPTZ NOT NULL,
    open_from TIMESTAMPTZ NOT NULL,
    open_until TIMESTAMPTZ NOT NULL,
    note VARCHAR(2000) NOT NULL,
    created_by UUID NOT NULL REFERENCES user_account(id),
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, release_id, revision_no),
    FOREIGN KEY (workspace_id, release_id) REFERENCES content_release(workspace_id, id),
    CHECK (use_from < use_until),
    CHECK (open_from < open_until),
    CHECK (open_until <= use_until)
);

CREATE TABLE release_item (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    release_revision_id UUID NOT NULL,
    asset_id UUID NOT NULL,
    asset_version_id UUID NOT NULL,
    title VARCHAR(512) NOT NULL,
    type_code VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, release_revision_id, asset_version_id),
    FOREIGN KEY (workspace_id, release_revision_id) REFERENCES release_revision(workspace_id, id),
    FOREIGN KEY (workspace_id, asset_id) REFERENCES asset(workspace_id, id),
    FOREIGN KEY (workspace_id, asset_version_id) REFERENCES asset_version(workspace_id, id)
);

CREATE TABLE channel_receipt (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    release_id UUID NOT NULL,
    release_revision_id UUID NOT NULL,
    release_item_id UUID NOT NULL,
    asset_version_id UUID NOT NULL,
    target_identity VARCHAR(512) NOT NULL,
    entry_url VARCHAR(2000) NOT NULL,
    evidence VARCHAR(2000) NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('VERIFIED','REJECTED')),
    verifier_id UUID NOT NULL REFERENCES user_account(id),
    verified_at TIMESTAMPTZ NOT NULL,
    note VARCHAR(2000) NOT NULL,
    request_key UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, verifier_id, request_key),
    FOREIGN KEY (workspace_id, release_id) REFERENCES content_release(workspace_id, id),
    FOREIGN KEY (workspace_id, release_revision_id) REFERENCES release_revision(workspace_id, id),
    FOREIGN KEY (workspace_id, release_item_id) REFERENCES release_item(workspace_id, id),
    FOREIGN KEY (workspace_id, asset_version_id) REFERENCES asset_version(workspace_id, id)
);

CREATE TABLE content_claim (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    release_id UUID NOT NULL,
    release_revision_id UUID NOT NULL,
    release_item_id UUID NOT NULL,
    asset_version_id UUID NOT NULL,
    audience VARCHAR(160) NOT NULL,
    consumer_id UUID NOT NULL REFERENCES user_account(id),
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE','INVALIDATED')),
    request_key UUID NOT NULL,
    claimed_at TIMESTAMPTZ NOT NULL,
    invalidated_at TIMESTAMPTZ,
    invalidation_reason VARCHAR(1000) NOT NULL,
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, consumer_id, request_key),
    FOREIGN KEY (workspace_id, release_id) REFERENCES content_release(workspace_id, id),
    FOREIGN KEY (workspace_id, release_revision_id) REFERENCES release_revision(workspace_id, id),
    FOREIGN KEY (workspace_id, release_item_id) REFERENCES release_item(workspace_id, id),
    FOREIGN KEY (workspace_id, asset_version_id) REFERENCES asset_version(workspace_id, id)
);

CREATE TABLE claim_access_event (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    claim_id UUID NOT NULL,
    actor_id UUID NOT NULL REFERENCES user_account(id),
    event_type VARCHAR(32) NOT NULL CHECK (event_type IN ('CLAIMED','VIEWED','DOWNLOADED','CONFIRMED_USE')),
    file_id UUID,
    detail VARCHAR(1000) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (workspace_id, claim_id) REFERENCES content_claim(workspace_id, id)
);

CREATE TABLE external_copy_disposition (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    release_id UUID NOT NULL,
    release_item_id UUID NOT NULL,
    asset_version_id UUID NOT NULL,
    target_identity VARCHAR(512) NOT NULL,
    entry_url VARCHAR(2000) NOT NULL,
    status VARCHAR(32) NOT NULL CHECK (status IN ('PENDING_DISPOSITION','VERIFIED')),
    note VARCHAR(2000) NOT NULL,
    recorded_by UUID NOT NULL REFERENCES user_account(id),
    recorded_at TIMESTAMPTZ NOT NULL,
    resolved_by UUID REFERENCES user_account(id),
    resolved_at TIMESTAMPTZ,
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, release_item_id, target_identity, asset_version_id),
    FOREIGN KEY (workspace_id, release_id) REFERENCES content_release(workspace_id, id),
    FOREIGN KEY (workspace_id, release_item_id) REFERENCES release_item(workspace_id, id),
    FOREIGN KEY (workspace_id, asset_version_id) REFERENCES asset_version(workspace_id, id)
);

CREATE TABLE feedback (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    asset_id UUID NOT NULL,
    asset_version_id UUID NOT NULL,
    release_id UUID,
    claim_id UUID,
    scenario VARCHAR(512) NOT NULL,
    content VARCHAR(4000) NOT NULL,
    reporter_id UUID NOT NULL REFERENCES user_account(id),
    status VARCHAR(16) NOT NULL CHECK (status IN ('OPEN','TRIAGED','ACTIONED','CLOSED','REJECTED')),
    resolution VARCHAR(4000) NOT NULL,
    request_key UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_by UUID NOT NULL REFERENCES user_account(id),
    updated_at TIMESTAMPTZ NOT NULL,
    closed_at TIMESTAMPTZ,
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    UNIQUE (workspace_id, id),
    UNIQUE (workspace_id, reporter_id, request_key),
    FOREIGN KEY (workspace_id, asset_id) REFERENCES asset(workspace_id, id),
    FOREIGN KEY (workspace_id, asset_version_id) REFERENCES asset_version(workspace_id, id),
    FOREIGN KEY (workspace_id, release_id) REFERENCES content_release(workspace_id, id),
    FOREIGN KEY (workspace_id, claim_id) REFERENCES content_claim(workspace_id, id)
);

CREATE TABLE feedback_action (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    feedback_id UUID NOT NULL,
    action_type VARCHAR(16) NOT NULL CHECK (action_type IN ('REVISION','NEXT_ROUND','NO_ACTION')),
    summary VARCHAR(2000) NOT NULL,
    target_asset_id UUID,
    plan_id UUID,
    requirement_id UUID,
    created_by UUID NOT NULL REFERENCES user_account(id),
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (workspace_id, id),
    FOREIGN KEY (workspace_id, feedback_id) REFERENCES feedback(workspace_id, id),
    FOREIGN KEY (workspace_id, target_asset_id) REFERENCES asset(workspace_id, id),
    FOREIGN KEY (workspace_id, plan_id) REFERENCES planning_plan(workspace_id, id),
    FOREIGN KEY (workspace_id, requirement_id) REFERENCES planning_requirement(workspace_id, id)
);

CREATE TABLE feedback_event (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    feedback_id UUID NOT NULL,
    actor_id UUID NOT NULL REFERENCES user_account(id),
    event_type VARCHAR(16) NOT NULL CHECK (event_type IN ('CREATED','TRIAGED','ACTIONED','CLOSED','REJECTED','REOPENED')),
    detail VARCHAR(2000) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (workspace_id, feedback_id) REFERENCES feedback(workspace_id, id)
);

CREATE INDEX idx_release_plan_status ON content_release(workspace_id, plan_id, status, updated_at DESC);
CREATE INDEX idx_release_revision_release ON release_revision(workspace_id, release_id, revision_no DESC);
CREATE INDEX idx_release_item_revision ON release_item(workspace_id, release_revision_id);
CREATE INDEX idx_channel_receipt_item ON channel_receipt(workspace_id, release_item_id, created_at DESC);
CREATE INDEX idx_claim_consumer ON content_claim(workspace_id, consumer_id, claimed_at DESC);
CREATE INDEX idx_claim_release ON content_claim(workspace_id, release_id, status);
CREATE INDEX idx_claim_event_claim ON claim_access_event(workspace_id, claim_id, occurred_at, id);
CREATE INDEX idx_external_copy_release ON external_copy_disposition(workspace_id, release_id, status);
CREATE INDEX idx_feedback_reporter ON feedback(workspace_id, reporter_id, created_at DESC);
CREATE INDEX idx_feedback_status ON feedback(workspace_id, status, updated_at DESC);
CREATE INDEX idx_feedback_action_feedback ON feedback_action(workspace_id, feedback_id, created_at, id);
CREATE INDEX idx_feedback_event_feedback ON feedback_event(workspace_id, feedback_id, created_at, id);

COMMENT ON TABLE membership_audience IS '成员显式受众组：只有分配到发布受众标识的成员才能领取该受众版本';
COMMENT ON COLUMN membership_audience.workspace_id IS '所属工作空间 ID，与用户 ID 共同关联同空间成员';
COMMENT ON COLUMN membership_audience.user_id IS '被分配受众组的用户账户 ID';
COMMENT ON COLUMN membership_audience.audience IS '明确分配的受众组稳定标识，最多 160 个字符，区分大小写';

COMMENT ON TABLE content_release IS '发布清单：从已启用计划锁定具体资产版本、用途范围、渠道和开放窗口，锁定后以新修订保留历史';
COMMENT ON COLUMN content_release.id IS '发布清单主键，由应用生成 UUID';
COMMENT ON COLUMN content_release.workspace_id IS '所属工作空间 ID，所有清单及子对象查询必须限定该空间';
COMMENT ON COLUMN content_release.plan_id IS '清单来源内容准备计划 ID，受众、渠道、用途和使用窗口以该计划为基线';
COMMENT ON COLUMN content_release.status IS '清单状态：DRAFT 草稿、LOCKED 已锁定、OPEN 已开放、CLOSED 已关闭、INVALIDATED 已撤回失效';
COMMENT ON COLUMN content_release.current_revision_no IS '当前修订号，从 1 开始递增；锁定后修改清单内容必须新建清单';
COMMENT ON COLUMN content_release.request_key IS '清单创建幂等键，同一工作空间、创建人和键不重复创建清单';
COMMENT ON COLUMN content_release.created_by IS '清单创建人用户账户 ID';
COMMENT ON COLUMN content_release.created_at IS '清单创建时间，带时区并以 UTC 保存';
COMMENT ON COLUMN content_release.updated_by IS '最近更新清单状态或修订的用户账户 ID';
COMMENT ON COLUMN content_release.updated_at IS '清单最近更新时间，带时区并以 UTC 保存';
COMMENT ON COLUMN content_release.lock_version IS '清单状态与当前修订的乐观锁版本号，每次成功操作递增';

COMMENT ON TABLE release_revision IS '不可变发布清单修订：冻结标题、用途、受众、渠道、地域、使用窗口和领取开放窗口';
COMMENT ON COLUMN release_revision.id IS '清单修订主键，由应用生成 UUID；旧修订不原地覆盖';
COMMENT ON COLUMN release_revision.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN release_revision.release_id IS '所属发布清单 ID';
COMMENT ON COLUMN release_revision.revision_no IS '同一清单内修订号，从 1 开始递增';
COMMENT ON COLUMN release_revision.title IS '清单修订标题，最多 512 个字符';
COMMENT ON COLUMN release_revision.purpose IS '清单冻结的允许用途：INTERNAL 内部、EXTERNAL 对外、RESTRICTED 受限使用';
COMMENT ON COLUMN release_revision.audience IS '清单目标受众组稳定标识，内容使用者必须显式属于该受众组';
COMMENT ON COLUMN release_revision.channel IS '清单发布或受控领取渠道标识';
COMMENT ON COLUMN release_revision.region IS '内容使用地域标识，用于许可覆盖复核';
COMMENT ON COLUMN release_revision.timezone IS '清单解释和展示时间使用的 IANA 时区名，数据库时间仍以 UTC 保存';
COMMENT ON COLUMN release_revision.use_from IS '许可覆盖和使用窗口开始时间，带时区并以 UTC 保存，区间左闭';
COMMENT ON COLUMN release_revision.use_until IS '许可覆盖和使用窗口结束时间，带时区并以 UTC 保存，区间右开';
COMMENT ON COLUMN release_revision.open_from IS '受控领取开放开始时间，带时区并以 UTC 保存，区间左闭';
COMMENT ON COLUMN release_revision.open_until IS '受控领取开放结束时间，带时区并以 UTC 保存，区间右开且不得晚于使用窗口结束';
COMMENT ON COLUMN release_revision.note IS '本次清单修订说明，最多 2000 个字符';
COMMENT ON COLUMN release_revision.created_by IS '创建该清单修订的用户账户 ID';
COMMENT ON COLUMN release_revision.created_at IS '清单修订创建时间，带时区并以 UTC 保存';

COMMENT ON TABLE release_item IS '发布清单内容项：每个修订锁定一个具体资产版本，新版本不会替换旧清单中的版本';
COMMENT ON COLUMN release_item.id IS '清单内容项主键，由应用生成 UUID';
COMMENT ON COLUMN release_item.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN release_item.release_revision_id IS '所属不可变清单修订 ID';
COMMENT ON COLUMN release_item.asset_id IS '锁定内容所属资产稳定身份 ID';
COMMENT ON COLUMN release_item.asset_version_id IS '锁定的具体资产版本 ID，领取和下载始终校验该版本';
COMMENT ON COLUMN release_item.title IS '清单锁定时版本内容标题快照，最多 512 个字符';
COMMENT ON COLUMN release_item.type_code IS '清单锁定时资料类型编码快照';
COMMENT ON COLUMN release_item.created_at IS '内容项创建时间，带时区并以 UTC 保存';

COMMENT ON TABLE channel_receipt IS '人工渠道回执：记录目标身份、入口、版本、证据和核验结论，每个内容项最新回执必须通过才能开放清单';
COMMENT ON COLUMN channel_receipt.id IS '渠道回执主键，由应用生成 UUID';
COMMENT ON COLUMN channel_receipt.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN channel_receipt.release_id IS '所属发布清单 ID';
COMMENT ON COLUMN channel_receipt.release_revision_id IS '被核验的清单修订 ID，旧修订回执不用于当前修订';
COMMENT ON COLUMN channel_receipt.release_item_id IS '被核验的清单内容项 ID';
COMMENT ON COLUMN channel_receipt.asset_version_id IS '回执指向的具体资产版本 ID';
COMMENT ON COLUMN channel_receipt.target_identity IS '渠道目标身份或发布位置稳定标识，最多 512 个字符';
COMMENT ON COLUMN channel_receipt.entry_url IS '渠道入口地址，最多 2000 个字符；仅作业务证据不得包含访问凭证';
COMMENT ON COLUMN channel_receipt.evidence IS '人工核验证据说明或证据引用，最多 2000 个字符';
COMMENT ON COLUMN channel_receipt.status IS '核验结论：VERIFIED 已核验通过、REJECTED 核验拒绝';
COMMENT ON COLUMN channel_receipt.verifier_id IS '实际核验人用户账户 ID';
COMMENT ON COLUMN channel_receipt.verified_at IS '核验发生时间，带时区并以 UTC 保存';
COMMENT ON COLUMN channel_receipt.note IS '回执补充说明或拒绝原因，最多 2000 个字符';
COMMENT ON COLUMN channel_receipt.request_key IS '回执录入幂等键，同一核验人重复提交返回原回执';
COMMENT ON COLUMN channel_receipt.created_at IS '回执记录创建时间，带时区并以 UTC 保存';

COMMENT ON TABLE content_claim IS '受控领取记录：内容使用者在开放窗口内领取清单锁定版本，每次查看、下载和确认使用仍须重新鉴权';
COMMENT ON COLUMN content_claim.id IS '领取记录主键，由应用生成 UUID';
COMMENT ON COLUMN content_claim.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN content_claim.release_id IS '所属发布清单 ID';
COMMENT ON COLUMN content_claim.release_revision_id IS '领取时对应的清单修订 ID';
COMMENT ON COLUMN content_claim.release_item_id IS '领取的清单内容项 ID';
COMMENT ON COLUMN content_claim.asset_version_id IS '领取锁定的具体资产版本 ID';
COMMENT ON COLUMN content_claim.audience IS '领取时匹配的受众组标识快照';
COMMENT ON COLUMN content_claim.consumer_id IS '领取内容使用者用户账户 ID';
COMMENT ON COLUMN content_claim.status IS '领取状态：ACTIVE 有效、INVALIDATED 因清单或版本撤回永久失效';
COMMENT ON COLUMN content_claim.request_key IS '领取幂等键，同一使用者重复提交返回原领取记录';
COMMENT ON COLUMN content_claim.claimed_at IS '领取时间，带时区并以 UTC 保存';
COMMENT ON COLUMN content_claim.invalidated_at IS '领取失效时间，带时区并以 UTC 保存；有效状态为空';
COMMENT ON COLUMN content_claim.invalidation_reason IS '领取失效原因，最多 1000 个字符；有效状态为空字符串';
COMMENT ON COLUMN content_claim.lock_version IS '领取状态的乐观锁版本号，每次失效或状态更新递增';

COMMENT ON TABLE claim_access_event IS '领取访问证据：分别记录领取、查看、下载和确认使用，不得以领取代替使用确认';
COMMENT ON COLUMN claim_access_event.id IS '领取访问事件主键，由应用生成 UUID';
COMMENT ON COLUMN claim_access_event.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN claim_access_event.claim_id IS '所属受控领取记录 ID';
COMMENT ON COLUMN claim_access_event.actor_id IS '执行查看、下载或确认使用的用户账户 ID';
COMMENT ON COLUMN claim_access_event.event_type IS '事件类型：CLAIMED 领取、VIEWED 查看、DOWNLOADED 下载、CONFIRMED_USE 确认使用';
COMMENT ON COLUMN claim_access_event.file_id IS '下载事件对应的文件对象 ID；查看和确认使用可为空';
COMMENT ON COLUMN claim_access_event.detail IS '事件说明或确认使用备注，最多 1000 个字符';
COMMENT ON COLUMN claim_access_event.occurred_at IS '事件发生时间，带时区并以 UTC 保存';

COMMENT ON TABLE external_copy_disposition IS '外部副本处置：清单撤回时根据已核验渠道回执登记待处置副本，并保留已核实结果';
COMMENT ON COLUMN external_copy_disposition.id IS '外部副本处置记录主键，由应用生成 UUID';
COMMENT ON COLUMN external_copy_disposition.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN external_copy_disposition.release_id IS '被撤回的发布清单 ID';
COMMENT ON COLUMN external_copy_disposition.release_item_id IS '对应的清单内容项 ID';
COMMENT ON COLUMN external_copy_disposition.asset_version_id IS '被撤回的具体资产版本 ID';
COMMENT ON COLUMN external_copy_disposition.target_identity IS '外部副本所在目标身份或位置稳定标识，最多 512 个字符';
COMMENT ON COLUMN external_copy_disposition.entry_url IS '外部副本入口地址快照，最多 2000 个字符';
COMMENT ON COLUMN external_copy_disposition.status IS '处置状态：PENDING_DISPOSITION 待处置、VERIFIED 已核实停用或收回';
COMMENT ON COLUMN external_copy_disposition.note IS '待处置说明或已核实处置结果，最多 2000 个字符';
COMMENT ON COLUMN external_copy_disposition.recorded_by IS '登记待处置副本的用户账户 ID';
COMMENT ON COLUMN external_copy_disposition.recorded_at IS '登记待处置副本的时间，带时区并以 UTC 保存';
COMMENT ON COLUMN external_copy_disposition.resolved_by IS '核实处置结果的用户账户 ID；待处置状态为空';
COMMENT ON COLUMN external_copy_disposition.resolved_at IS '核实处置结果的时间，带时区并以 UTC 保存；待处置状态为空';
COMMENT ON COLUMN external_copy_disposition.lock_version IS '外部副本处置状态的乐观锁版本号';

COMMENT ON TABLE feedback IS '内容使用反馈：绑定具体版本和可选清单、领取场景，保存处理结论和关闭历史';
COMMENT ON COLUMN feedback.id IS '反馈主键，由应用生成 UUID';
COMMENT ON COLUMN feedback.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN feedback.asset_id IS '反馈所指资产稳定身份 ID';
COMMENT ON COLUMN feedback.asset_version_id IS '反馈绑定的具体资产版本 ID';
COMMENT ON COLUMN feedback.release_id IS '反馈关联的发布清单 ID；未通过清单领取时可为空';
COMMENT ON COLUMN feedback.claim_id IS '反馈关联的受控领取记录 ID；未通过站内领取时可为空';
COMMENT ON COLUMN feedback.scenario IS '反馈使用场景说明，最多 512 个字符';
COMMENT ON COLUMN feedback.content IS '反馈正文，最多 4000 个字符';
COMMENT ON COLUMN feedback.reporter_id IS '反馈提交人用户账户 ID';
COMMENT ON COLUMN feedback.status IS '反馈状态：OPEN 待处理、TRIAGED 已分流、ACTIONED 已转行动、CLOSED 已关闭、REJECTED 不采纳';
COMMENT ON COLUMN feedback.resolution IS '分流说明、行动说明、关闭结果或不采纳理由，最多 4000 个字符';
COMMENT ON COLUMN feedback.request_key IS '反馈创建幂等键，同一提交人重复请求返回原反馈';
COMMENT ON COLUMN feedback.created_at IS '反馈创建时间，带时区并以 UTC 保存';
COMMENT ON COLUMN feedback.updated_by IS '最近更新反馈状态或结论的用户账户 ID';
COMMENT ON COLUMN feedback.updated_at IS '反馈最近更新时间，带时区并以 UTC 保存';
COMMENT ON COLUMN feedback.closed_at IS '最近关闭或不采纳时间，带时区并以 UTC 保存；重开后为空';
COMMENT ON COLUMN feedback.lock_version IS '反馈状态与结论的乐观锁版本号，每次成功操作递增';

COMMENT ON TABLE feedback_action IS '反馈后续行动：记录修订目标资产、下一轮计划需求或不处理结论';
COMMENT ON COLUMN feedback_action.id IS '反馈行动主键，由应用生成 UUID';
COMMENT ON COLUMN feedback_action.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN feedback_action.feedback_id IS '所属反馈 ID';
COMMENT ON COLUMN feedback_action.action_type IS '行动类型：REVISION 修订既有资产、NEXT_ROUND 转下一轮计划需求、NO_ACTION 不产生变更';
COMMENT ON COLUMN feedback_action.summary IS '行动说明或结论，最多 2000 个字符';
COMMENT ON COLUMN feedback_action.target_asset_id IS '修订行动的目标资产 ID；其他行动类型为空';
COMMENT ON COLUMN feedback_action.plan_id IS '下一轮需求所属计划 ID；仅 NEXT_ROUND 非空';
COMMENT ON COLUMN feedback_action.requirement_id IS '下一轮创建的计划需求稳定身份 ID；仅 NEXT_ROUND 非空';
COMMENT ON COLUMN feedback_action.created_by IS '登记反馈行动的用户账户 ID';
COMMENT ON COLUMN feedback_action.created_at IS '反馈行动创建时间，带时区并以 UTC 保存';

COMMENT ON TABLE feedback_event IS '反馈处理时间线：追加记录创建、分流、行动、关闭、不采纳和重开';
COMMENT ON COLUMN feedback_event.id IS '反馈事件主键，由应用生成 UUID';
COMMENT ON COLUMN feedback_event.workspace_id IS '所属工作空间 ID';
COMMENT ON COLUMN feedback_event.feedback_id IS '所属反馈 ID';
COMMENT ON COLUMN feedback_event.actor_id IS '执行反馈动作的用户账户 ID';
COMMENT ON COLUMN feedback_event.event_type IS '事件类型：CREATED、TRIAGED、ACTIONED、CLOSED、REJECTED、REOPENED';
COMMENT ON COLUMN feedback_event.detail IS '事件说明、理由或结果，最多 2000 个字符';
COMMENT ON COLUMN feedback_event.created_at IS '事件发生时间，带时区并以 UTC 保存';
