-- 组织归属只用于协作统计，独立于受众授权。不给旧清单补推单位归属。
CREATE TABLE workspace_unit (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    id UUID NOT NULL,
    name VARCHAR(64) NOT NULL CHECK (length(btrim(name)) > 0),
    enabled BOOLEAN NOT NULL,
    lock_version BIGINT NOT NULL CHECK (lock_version >= 0),
    PRIMARY KEY (workspace_id, id)
);
CREATE UNIQUE INDEX uq_workspace_unit_name ON workspace_unit (workspace_id, lower(name));
COMMENT ON TABLE workspace_unit IS '空间内的组织单位，可代表部门、门店或校区，不具备授权能力';
COMMENT ON COLUMN workspace_unit.workspace_id IS '单位所属工作空间标识';
COMMENT ON COLUMN workspace_unit.id IS '单位稳定标识，改名不变';
COMMENT ON COLUMN workspace_unit.name IS '单位显示名称，同一空间内忽略大小写唯一，最多 64 个字符';
COMMENT ON COLUMN workspace_unit.enabled IS '是否启用，true 可分配成员，false 已停用且无成员，历史统计保留';
COMMENT ON COLUMN workspace_unit.lock_version IS '单位名称或启用状态的并发版本，从 0 开始，每次编辑加 1';

CREATE TABLE membership_unit (
    workspace_id UUID NOT NULL,
    user_id UUID NOT NULL,
    unit_id UUID NOT NULL,
    PRIMARY KEY (workspace_id, user_id),
    FOREIGN KEY (workspace_id, user_id) REFERENCES membership(workspace_id, user_id),
    FOREIGN KEY (workspace_id, unit_id) REFERENCES workspace_unit(workspace_id, id)
);
CREATE INDEX idx_membership_unit_members ON membership_unit(workspace_id, unit_id);
COMMENT ON TABLE membership_unit IS '成员在本空间的唯一组织归属，未分配时无行，与成员配置共用并发版本';
COMMENT ON COLUMN membership_unit.workspace_id IS '组织单位和成员共同所属空间标识';
COMMENT ON COLUMN membership_unit.user_id IS '当前归属成员的用户标识，停用成员保留归属';
COMMENT ON COLUMN membership_unit.unit_id IS '成员所属组织单位标识，不授予受众组或角色';

CREATE TABLE release_unit_capture (
    workspace_id UUID NOT NULL,
    revision_id UUID NOT NULL,
    PRIMARY KEY (workspace_id, revision_id),
    FOREIGN KEY (workspace_id, revision_id) REFERENCES release_target_snapshot(workspace_id, revision_id)
);
COMMENT ON TABLE release_unit_capture IS '开放时已核对单位归属的名单标记，区分历史未知与已核对但无人分配，冻结时刻沿用应领快照';
COMMENT ON COLUMN release_unit_capture.workspace_id IS '清单对应工作空间标识';
COMMENT ON COLUMN release_unit_capture.revision_id IS '已捕获单位归属的开放清单修订标识';

CREATE TABLE release_unit_member (
    workspace_id UUID NOT NULL,
    revision_id UUID NOT NULL,
    user_id UUID NOT NULL,
    unit_id UUID NOT NULL,
    unit_name VARCHAR(64) NOT NULL,
    PRIMARY KEY (workspace_id, revision_id, user_id),
    FOREIGN KEY (workspace_id, revision_id) REFERENCES release_unit_capture(workspace_id, revision_id),
    FOREIGN KEY (workspace_id, revision_id, user_id) REFERENCES release_target_member(workspace_id, revision_id, user_id),
    FOREIGN KEY (workspace_id, unit_id) REFERENCES workspace_unit(workspace_id, id)
);
COMMENT ON TABLE release_unit_member IS '开放时应领成员的组织归属快照，仅保存有单位的目标成员，后续调动或改名不影响历史';
COMMENT ON COLUMN release_unit_member.workspace_id IS '目标成员与清单的共同工作空间标识';
COMMENT ON COLUMN release_unit_member.revision_id IS '名单所属清单修订标识';
COMMENT ON COLUMN release_unit_member.user_id IS '开放时具备领取资格的成员标识';
COMMENT ON COLUMN release_unit_member.unit_id IS '开放时所属的单位标识，单位进度按此去重';
COMMENT ON COLUMN release_unit_member.unit_name IS '开放时冻结的单位显示名，最多 64 个字符';
