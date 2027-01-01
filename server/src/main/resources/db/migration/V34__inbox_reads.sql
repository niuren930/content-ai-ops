-- 只保留本人已读的状态标识，消息标题与目标均由当前授权重新查询。
CREATE TABLE inbox_read (
    workspace_id UUID NOT NULL,
    user_id UUID NOT NULL,
    notice_key VARCHAR(128) NOT NULL CHECK (length(notice_key) > 0),
    read_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (workspace_id, user_id, notice_key),
    FOREIGN KEY (workspace_id, user_id) REFERENCES membership(workspace_id, user_id)
);
COMMENT ON TABLE inbox_read IS '工作空间成员站内提醒的已读回执，不存业务标题、原文或授权信息';
COMMENT ON COLUMN inbox_read.workspace_id IS '提醒业务对象所属工作空间标识';
COMMENT ON COLUMN inbox_read.user_id IS '标为已读的成员账号标识，只能操作本人提醒';
COMMENT ON COLUMN inbox_read.notice_key IS '当前提醒的状态标识，由动作、业务对象、修订和时效阶段组成，状态变化后独立提醒';
COMMENT ON COLUMN inbox_read.read_at IS '该状态首次标为已读的时刻，带时区时间戳，按 UTC 记录';
