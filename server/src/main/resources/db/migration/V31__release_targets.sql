-- 仅为新开放的清单冻结应领成员。表头区分历史清单无数据和已核对后确实无人可领。
CREATE TABLE release_target_snapshot (
    workspace_id UUID NOT NULL,
    revision_id UUID NOT NULL,
    captured_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (workspace_id, revision_id),
    FOREIGN KEY (workspace_id, revision_id) REFERENCES release_revision(workspace_id, id)
);
COMMENT ON TABLE release_target_snapshot IS '发布清单开放时的应领名单快照，历史清单不假定当时受众';
COMMENT ON COLUMN release_target_snapshot.workspace_id IS '清单所属工作空间标识';
COMMENT ON COLUMN release_target_snapshot.revision_id IS '开放时冻结的清单修订标识，每个修订只登记一次';
COMMENT ON COLUMN release_target_snapshot.captured_at IS '开放操作核对名单的时刻，使用带时区时间戳，按 UTC 记录';

CREATE TABLE release_target_member (
    workspace_id UUID NOT NULL,
    revision_id UUID NOT NULL,
    user_id UUID NOT NULL,
    PRIMARY KEY (workspace_id, revision_id, user_id),
    FOREIGN KEY (workspace_id, revision_id) REFERENCES release_target_snapshot(workspace_id, revision_id),
    FOREIGN KEY (workspace_id, user_id) REFERENCES membership(workspace_id, user_id)
);
COMMENT ON TABLE release_target_member IS '开放时同时满足受众与领取权限的成员，仅供历史统计，不能授予实时访问权限';
COMMENT ON COLUMN release_target_member.workspace_id IS '清单和受众成员共同所属的工作空间标识';
COMMENT ON COLUMN release_target_member.revision_id IS '应领名单对应的清单修订标识';
COMMENT ON COLUMN release_target_member.user_id IS '应领成员的账号标识，按账号去重，后续移组和停用不改写历史';
