-- 团队目录与个人归类独立，所有关联使用同空间联合外键。
CREATE TABLE team_folder (
    workspace_id UUID NOT NULL REFERENCES workspace(id),
    id UUID NOT NULL,
    parent_id UUID,
    name VARCHAR(64) NOT NULL CHECK (btrim(name) <> ''),
    audience VARCHAR(160),
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    PRIMARY KEY (workspace_id,id),
    FOREIGN KEY (workspace_id,parent_id) REFERENCES team_folder(workspace_id,id),
    CHECK (parent_id IS NULL OR (parent_id <> id AND audience IS NULL))
);
CREATE UNIQUE INDEX team_folder_sibling ON team_folder(workspace_id,parent_id,lower(name)) NULLS NOT DISTINCT;
COMMENT ON TABLE team_folder IS '共享目录，子目录继承根目录受众，独立于资产与文件授权';
COMMENT ON COLUMN team_folder.workspace_id IS '目录所属工作空间标识';
COMMENT ON COLUMN team_folder.id IS '团队目录稳定标识';
COMMENT ON COLUMN team_folder.parent_id IS '父目录标识，空表示顶层目录';
COMMENT ON COLUMN team_folder.name IS '目录名，同一层级内忽略大小写唯一，最多64个字符';
COMMENT ON COLUMN team_folder.audience IS '根目录可见受众组名称，空表示不限组，子目录沿用父级';
COMMENT ON COLUMN team_folder.lock_version IS '从零递增的目录配置并发版本号';

CREATE TABLE team_folder_item (
    workspace_id UUID NOT NULL,
    asset_id UUID NOT NULL,
    folder_id UUID NOT NULL,
    PRIMARY KEY (workspace_id,asset_id),
    FOREIGN KEY (workspace_id,asset_id) REFERENCES asset(workspace_id,id) ON DELETE CASCADE,
    FOREIGN KEY (workspace_id,folder_id) REFERENCES team_folder(workspace_id,id) ON DELETE CASCADE
);
CREATE INDEX team_folder_contents ON team_folder_item(workspace_id,folder_id);
COMMENT ON TABLE team_folder_item IS '团队归类，删除目录只解除归类，不删除内容或个人整理记录';
COMMENT ON COLUMN team_folder_item.workspace_id IS '目录与资产共同所属的工作空间标识';
COMMENT ON COLUMN team_folder_item.asset_id IS '被归类的资产标识，每份资产最多一处团队归类';
COMMENT ON COLUMN team_folder_item.folder_id IS '所属的团队目录标识';

CREATE TABLE asset_label (
    workspace_id UUID NOT NULL,
    asset_id UUID NOT NULL,
    label VARCHAR(32) NOT NULL CHECK (btrim(label) <> '' AND strpos(label, ',')=0),
    PRIMARY KEY (workspace_id,asset_id,label),
    FOREIGN KEY (workspace_id,asset_id) REFERENCES asset(workspace_id,id) ON DELETE CASCADE
);
CREATE INDEX asset_label_lookup ON asset_label(workspace_id,label,asset_id);
COMMENT ON TABLE asset_label IS '团队内容分类标签，不覆盖版本快照中的标签';
COMMENT ON COLUMN asset_label.workspace_id IS '标签所属的工作空间标识';
COMMENT ON COLUMN asset_label.asset_id IS '使用该标签的资产标识';
COMMENT ON COLUMN asset_label.label IS '标签文字，最多32个字符，禁止逗号，区分大小写';

CREATE TABLE asset_bookmark (
    workspace_id UUID NOT NULL,
    owner_id UUID NOT NULL,
    asset_id UUID NOT NULL,
    favorite BOOLEAN NOT NULL DEFAULT false,
    visited_at TIMESTAMPTZ,
    PRIMARY KEY (workspace_id,owner_id,asset_id),
    FOREIGN KEY (workspace_id,owner_id) REFERENCES membership(workspace_id,user_id),
    FOREIGN KEY (workspace_id,asset_id) REFERENCES asset(workspace_id,id) ON DELETE CASCADE
);
CREATE INDEX asset_recent ON asset_bookmark(workspace_id,owner_id,visited_at DESC) WHERE visited_at IS NOT NULL;
COMMENT ON TABLE asset_bookmark IS '成员个人收藏和最近访问，操作时仍须核验当前可见范围';
COMMENT ON COLUMN asset_bookmark.workspace_id IS '工作空间标识';
COMMENT ON COLUMN asset_bookmark.owner_id IS '记录所属账号标识';
COMMENT ON COLUMN asset_bookmark.asset_id IS '被访问或收藏的资产标识';
COMMENT ON COLUMN asset_bookmark.favorite IS '是否已收藏，默认为否';
COMMENT ON COLUMN asset_bookmark.visited_at IS '最近一次成功打开详情的时间点，按UTC记录，未打开时为空';
