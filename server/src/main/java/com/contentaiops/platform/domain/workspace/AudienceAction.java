package com.contentaiops.platform.domain.workspace;

import java.util.Set;

/** 对单个受众组的增量调整，不以旧名单覆盖成员的其他受众。 */
public enum AudienceAction {
    /** 将成员加入指定组。 */
    ADD,
    /** 将成员移出指定组。 */
    REMOVE;

    /** 组名区分大小写，沿用单成员分配的存储约束。 */
    public static String normalize(String value) {
        return WorkspaceMembership.normalizeAudiences(Set.of(value)).iterator().next();
    }

    /** 未变化的成员无需更新版本，加入前检查最终组数。 */
    public boolean changes(WorkspaceMembership member, String audience) {
        boolean present = member.belongsToAudience(audience);
        if (this == REMOVE) return present;
        if (present) return false;
        if (member.audienceGroups().size() >= WorkspaceMembership.MAX_AUDIENCES)
            throw new IllegalArgumentException("所选成员中有人已达到 100 个受众组的上限");
        return true;
    }
}
