-- 覆盖资格变更水位与截止履约留档。历史证据不足保留待核验，禁止迟到补录改写。
CREATE TABLE qualification_change (
    id BIGSERIAL PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    changed_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
COMMENT ON TABLE qualification_change IS '覆盖资格变更事实，只追加；用于输入过时判断和截止前证据核对';
COMMENT ON COLUMN qualification_change.id IS '全局递增的输入变更水位，单位为次';
COMMENT ON COLUMN qualification_change.workspace_id IS '资格变化所属工作空间';
COMMENT ON COLUMN qualification_change.changed_at IS '资格变化发生时间，使用 UTC 时刻，不以补录业务日期代替';
CREATE INDEX qualification_change_workspace ON qualification_change(workspace_id,id);
COMMENT ON INDEX qualification_change_workspace IS '空间内资格水位查询';
CREATE FUNCTION record_qualification_change() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE wid UUID;
BEGIN
    wid := CASE WHEN TG_OP = 'DELETE' THEN OLD.workspace_id ELSE NEW.workspace_id END;
    PERFORM id FROM workspace WHERE id = wid FOR NO KEY UPDATE;
    INSERT INTO qualification_change(workspace_id) VALUES(wid);
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;
CREATE TRIGGER asset_qualification_change BEFORE INSERT OR UPDATE OR DELETE ON asset
    FOR EACH ROW EXECUTE FUNCTION record_qualification_change();
CREATE TRIGGER asset_version_qualification_change BEFORE INSERT OR UPDATE OR DELETE ON asset_version
    FOR EACH ROW EXECUTE FUNCTION record_qualification_change();
CREATE TRIGGER asset_version_file_qualification_change BEFORE INSERT OR UPDATE OR DELETE ON asset_version_file
    FOR EACH ROW EXECUTE FUNCTION record_qualification_change();
CREATE TRIGGER file_object_qualification_change BEFORE INSERT OR UPDATE OR DELETE ON file_object
    FOR EACH ROW EXECUTE FUNCTION record_qualification_change();
CREATE TRIGGER planning_plan_qualification_change BEFORE INSERT OR UPDATE OR DELETE ON planning_plan
    FOR EACH ROW EXECUTE FUNCTION record_qualification_change();
CREATE TRIGGER planning_requirement_qualification_change BEFORE INSERT OR UPDATE OR DELETE ON planning_requirement
    FOR EACH ROW EXECUTE FUNCTION record_qualification_change();
CREATE TRIGGER planning_requirement_revision_qualification_change BEFORE INSERT OR UPDATE OR DELETE ON planning_requirement_revision
    FOR EACH ROW EXECUTE FUNCTION record_qualification_change();
CREATE TRIGGER content_release_qualification_change BEFORE INSERT OR UPDATE OR DELETE ON content_release
    FOR EACH ROW EXECUTE FUNCTION record_qualification_change();
CREATE TRIGGER release_revision_qualification_change BEFORE INSERT OR UPDATE OR DELETE ON release_revision
    FOR EACH ROW EXECUTE FUNCTION record_qualification_change();
CREATE TRIGGER release_item_qualification_change BEFORE INSERT OR UPDATE OR DELETE ON release_item
    FOR EACH ROW EXECUTE FUNCTION record_qualification_change();
CREATE TRIGGER channel_receipt_qualification_change BEFORE INSERT OR UPDATE OR DELETE ON channel_receipt
    FOR EACH ROW EXECUTE FUNCTION record_qualification_change();

CREATE TABLE coverage_deadline_snapshot (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    plan_id UUID NOT NULL,
    requirement_id UUID NOT NULL,
    requirement_revision_id UUID NOT NULL,
    stable_key VARCHAR(100) NOT NULL,
    required_quantity INTEGER NOT NULL CHECK(required_quantity > 0),
    deadline_at TIMESTAMPTZ NOT NULL,
    after_baseline BOOLEAN NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','VERIFIED','UNVERIFIED')),
    ready_quantity INTEGER CHECK(ready_quantity >= 0 AND ready_quantity <= required_quantity),
    evidence_run_id UUID,
    frozen_at TIMESTAMPTZ,
    PRIMARY KEY(workspace_id,plan_id,requirement_id),
    FOREIGN KEY(workspace_id,plan_id) REFERENCES planning_plan(workspace_id,id),
    FOREIGN KEY(workspace_id,requirement_revision_id) REFERENCES planning_requirement_revision(workspace_id,id),
    FOREIGN KEY(workspace_id,evidence_run_id) REFERENCES coverage_run(workspace_id,id)
);
COMMENT ON TABLE coverage_deadline_snapshot IS '首次启用时冻结必需需求分母和截止时间；截止后结果仅写入一次，后增需求不改变原基线';
COMMENT ON COLUMN coverage_deadline_snapshot.workspace_id IS '履约留档所属工作空间';
COMMENT ON COLUMN coverage_deadline_snapshot.plan_id IS '冻结需求所属准备计划';
COMMENT ON COLUMN coverage_deadline_snapshot.requirement_id IS '持续需求稳定身份';
COMMENT ON COLUMN coverage_deadline_snapshot.requirement_revision_id IS '进入留档基线时冻结的需求修订';
COMMENT ON COLUMN coverage_deadline_snapshot.stable_key IS '用于展示与追溯的需求稳定编码';
COMMENT ON COLUMN coverage_deadline_snapshot.required_quantity IS '冻结需求数量，单位为份，后续修订不覆盖';
COMMENT ON COLUMN coverage_deadline_snapshot.deadline_at IS '冻结的备齐截止时刻，UTC，恰好在该时刻完成计为迟到';
COMMENT ON COLUMN coverage_deadline_snapshot.after_baseline IS '是否首次启用后新增需求；为真时不计入原计划履约分母';
COMMENT ON COLUMN coverage_deadline_snapshot.status IS 'PENDING 未到截止；VERIFIED 有完整截止前证据；UNVERIFIED 截止证据不足待核验';
COMMENT ON COLUMN coverage_deadline_snapshot.ready_quantity IS '已核实的截止就绪数量，单位为份；证据不足时为空';
COMMENT ON COLUMN coverage_deadline_snapshot.evidence_run_id IS '证明截止状态的不可变覆盖批次，无可核实证据时为空';
COMMENT ON COLUMN coverage_deadline_snapshot.frozen_at IS '截止结果实际冻结时间，UTC；截止后补录不会更改既有冻结';

-- 升级前已启用计划以当前需求登记留档；没有新规则截止前证据的到期项保持待核验。
INSERT INTO coverage_deadline_snapshot(workspace_id,plan_id,requirement_id,requirement_revision_id,
    stable_key,required_quantity,deadline_at,after_baseline)
SELECT r.workspace_id,r.plan_id,r.id,v.id,r.stable_key,v.quantity,v.deadline_at,false
FROM planning_requirement r JOIN planning_plan p ON p.workspace_id=r.workspace_id AND p.id=r.plan_id
JOIN planning_requirement_revision v ON v.workspace_id=r.workspace_id AND v.requirement_id=r.id AND v.revision_no=r.current_revision_no
WHERE p.status='ACTIVE' AND r.status='ACTIVE' AND v.required;
