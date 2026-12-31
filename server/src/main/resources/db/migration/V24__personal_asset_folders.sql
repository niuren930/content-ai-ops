-- 个人目录与共享资产分离，跨空间、跨账号的目录关联由联合外键阻止。
CREATE TABLE asset_folder (
    workspace_id UUID NOT NULL,
    owner_id UUID NOT NULL,
    id UUID NOT NULL,
    name VARCHAR(64) NOT NULL CHECK (btrim(name) <> ''),
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    PRIMARY KEY (workspace_id, owner_id, id),
    FOREIGN KEY (workspace_id, owner_id) REFERENCES membership(workspace_id, user_id)
);
CREATE UNIQUE INDEX asset_folder_unique_name ON asset_folder(workspace_id, owner_id, lower(name));
COMMENT ON TABLE asset_folder IS '成员在单个工作空间的个人文件夹，不改变共享内容的访问权限';
COMMENT ON COLUMN asset_folder.workspace_id IS '工作空间标识';
COMMENT ON COLUMN asset_folder.owner_id IS '个人文件夹所属账号标识';
COMMENT ON COLUMN asset_folder.id IS '服务端生成的文件夹标识，改名保持不变';
COMMENT ON COLUMN asset_folder.name IS '文件夹名称，空间内按所属账号忽略大小写去重，最多 64 个字符';
COMMENT ON COLUMN asset_folder.lock_version IS '文件夹配置并发版本，从零开始，改名时递增';

CREATE TABLE asset_folder_item (
    workspace_id UUID NOT NULL,
    owner_id UUID NOT NULL,
    asset_id UUID NOT NULL,
    folder_id UUID NOT NULL,
    PRIMARY KEY (workspace_id, owner_id, asset_id),
    FOREIGN KEY (workspace_id, asset_id) REFERENCES asset(workspace_id, id) ON DELETE CASCADE,
    FOREIGN KEY (workspace_id, owner_id, folder_id) REFERENCES asset_folder(workspace_id, owner_id, id) ON DELETE CASCADE
);
CREATE INDEX asset_folder_item_folder ON asset_folder_item(workspace_id, owner_id, folder_id);
COMMENT ON TABLE asset_folder_item IS '个人资产归类关系，每个成员可独立归类；删除文件夹时只解除归类';
COMMENT ON COLUMN asset_folder_item.workspace_id IS '资产与文件夹共同所属的工作空间标识';
COMMENT ON COLUMN asset_folder_item.owner_id IS '本次个人归类所属成员的账号标识';
COMMENT ON COLUMN asset_folder_item.asset_id IS '共享资产标识，同一成员对同一资产只能指定一个文件夹';
COMMENT ON COLUMN asset_folder_item.folder_id IS '该成员的个人文件夹标识，没有关联行表示未归类';
