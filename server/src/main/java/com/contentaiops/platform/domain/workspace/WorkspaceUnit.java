package com.contentaiops.platform.domain.workspace;

import java.util.Objects;
import java.util.UUID;

/**
 * 空间内的单层组织归属，受众组单独控制发放范围。
 * @param workspaceId 所属空间
 * @param id 稳定单位标识
 * @param name 显示名，改名不更换标识
 * @param enabled 是否可接收新成员
 * @param lockVersion 单位设置的并发版本
 */
public record WorkspaceUnit(UUID workspaceId, UUID id, String name, boolean enabled, long lockVersion) {
    /** 只允许可读的短名称，数据库在本空间内校验重名。 */
    public WorkspaceUnit {
        Objects.requireNonNull(workspaceId);
        Objects.requireNonNull(id);
        name = name == null ? "" : name.strip();
        if (name.isBlank()
                || name.codePointCount(0, name.length()) > 64
                || name.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("单位名称须为 1 至 64 字的单行文本");
        if (lockVersion < 0) throw new IllegalArgumentException("单位版本不正确");
    }

    /** 只允许停用空单位，避免隐式解除成员归属。 */
    public WorkspaceUnit revise(String newName, boolean active, boolean occupied) {
        if (!active && occupied) throw new IllegalStateException("请先移出全部成员再停用单位");
        return new WorkspaceUnit(workspaceId, id, newName, active, lockVersion + 1);
    }

    /** 加入只接受未分配的有效成员，移出允许处理已停用成员，不能覆盖其他单位。 */
    public void checkChange(WorkspaceMembership member, boolean assign) {
        if (!workspaceId.equals(member.workspaceId())) throw new IllegalArgumentException("成员不属于该空间");
        if (assign && (!enabled || !member.isActive() || member.unitId() != null))
            throw new IllegalStateException("只能将未分配的有效成员加入已启用单位");
        if (!assign && !id.equals(member.unitId())) throw new IllegalStateException("成员已不属于该单位，请刷新名单");
    }
}
