package com.contentaiops.platform.domain.asset;

import com.contentaiops.platform.domain.workspace.WorkspaceMembership;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.util.List;
import java.util.UUID;

/**
 * 团队共享的两级目录。可见性只作用于目录，不增加资产权限。
 * @param id 目录标识
 * @param parentId 父级标识，仅顶层为空
 * @param name 同级唯一的显示名称
 * @param audience 顶层的受众组限制，空表示所有可读成员
 * @param lockVersion 配置版本
 */
public record TeamFolder(UUID id, UUID parentId, String name, String audience, long lockVersion) {
    /** 复用个人目录的名称约束，子级不能另设受众。 */
    public TeamFolder {
        name = AssetFolder.normalize(name);
        if (audience != null) {
            audience = audience.strip();
            if (audience.isEmpty()) audience = null;
            else if (parentId != null
                    || audience.length() > 160
                    || audience.contains(",")
                    || audience.chars().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("仅顶层目录可指定一个有效受众组");
        }
    }

    /** 子目录和父目录必须同时可见，成员管理者可维护受限目录。 */
    public boolean visibleTo(WorkspaceMembership member, List<TeamFolder> tree) {
        if (parentId != null)
            return tree.stream()
                    .anyMatch(p -> p.id().equals(parentId) && p.parentId() == null && p.visibleTo(member, tree));
        return audience == null
                || member.allows(WorkspacePermission.WORKSPACE_MANAGE_MEMBERS)
                || member.belongsToAudience(audience);
    }

    /** 标签统一去掉首尾空白，不允许分隔符和控制字符。 */
    public static String label(String raw) {
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty()
                || value.length() > 32
                || value.contains(",")
                || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("标签应为 1 到 32 个字符，不能含英文逗号或控制字符");
        return value;
    }
}
