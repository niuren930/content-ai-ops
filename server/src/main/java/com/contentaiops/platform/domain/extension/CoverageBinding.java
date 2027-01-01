package com.contentaiops.platform.domain.extension;

import java.util.*;

/** 按空间追加的行业覆盖规则绑定，停用不改写已签收需求。
 * @param workspaceId 当前空间
 * @param module 扩展稳定键
 * @param epoch 空间内该模块第几次变更
 * @param version 创建绑定的代码版本
 * @param digest 装配时的模块摘要
 * @param rule 能力稳定键
 * @param behavior 行为版本
 * @param enabled 本次变更是否启用
 */
public record CoverageBinding(
        UUID workspaceId,
        String module,
        long epoch,
        String version,
        String digest,
        String rule,
        int behavior,
        boolean enabled) {
    /** 任何旧绑定都必须能在当前注册表中精确解析。 */
    public CoverageBinding {
        Objects.requireNonNull(workspaceId);
        if (epoch < 1 || behavior < 1 || !rule.startsWith(module + ".")) throw new IllegalArgumentException("行业规则绑定无效");
    }
    /** 仅直接的状态变化可产生新修订。 */
    public enum Action {
        /** 首次启用或恢复。 */
        ENABLE,
        /** 选择新默认行为。 */
        CONFIGURE,
        /** 暂停后续执行。 */
        DISABLE;
        /** 拒绝重复变更，原请求重放由成功回执处理。 */
        public boolean allowed(CoverageBinding current, int next) {
            boolean on = current != null && current.enabled();
            return switch (this) {
                case ENABLE -> !on;
                case DISABLE -> on && current.behavior() == next;
                case CONFIGURE -> on && current.behavior() != next;
            };
        }
    }
}
