package com.contentaiops.platform.application.port.out.extension;

import com.contentaiops.platform.domain.extension.CoverageBinding;
import com.contentaiops.platform.domain.extension.CoverageBinding.Action;
import java.time.OffsetDateTime;
import java.util.*;

/** 行业能力预检、启停与版本绑定的持久化端口。 */
public interface ExtensionRepository {
    /** 一次性预检记录。
     * @param workspaceId 所属空间
     * @param id 预检标识
     * @param actorId 操作成员
     * @param module 目标扩展
     * @param action 变更操作
     * @param behavior 目标行为
     * @param expectedEpoch 预期配置代次
     * @param fingerprint 受影响对象和权限的摘要
     * @param expiresAt 失效时刻
     * @param confirmedEpoch 成功回执对应代次
     */
    public record Preview(
            UUID workspaceId,
            UUID id,
            UUID actorId,
            String module,
            Action action,
            int behavior,
            long expectedEpoch,
            String fingerprint,
            OffsetDateTime expiresAt,
            Long confirmedEpoch) {}
    /** 当前启用记录及受约束类型。
     * @param module 模块键
     * @param epoch 最新代次
     * @param version 装配版本
     * @param digest 模块摘要
     * @param rule 稳定能力键
     * @param behavior 行为版本
     * @param enabled 当前是否启用
     * @param typesJson 受约束类型数组
     * @param changedAt 最后变更时间
     */
    public record Current(
            String module,
            long epoch,
            String version,
            String digest,
            String rule,
            int behavior,
            boolean enabled,
            String typesJson,
            OffsetDateTime changedAt) {
        /** 只根据调用方当前空间还原绑定。 */
        public CoverageBinding binding(UUID ws) {
            return new CoverageBinding(ws, module, epoch, version, digest, rule, behavior, enabled);
        }
    }
    /** 已签收的需求和精确绑定。
     * @param revisionId 需求修订标识
     * @param workspaceId 归属空间
     * @param module 扩展键
     * @param epoch 绑定代次
     * @param version 绑定时代码版本
     * @param digest 绑定时模块摘要
     * @param rule 规则键
     * @param behavior 行为版本
     */
    public record Linked(
            UUID revisionId,
            UUID workspaceId,
            String module,
            long epoch,
            String version,
            String digest,
            String rule,
            int behavior) {
        /** 不按管理员当前默认值重建旧配置。 */
        public CoverageBinding binding() {
            return new CoverageBinding(workspaceId, module, epoch, version, digest, rule, behavior, true);
        }
    }
    /** 预检统计不得透露业务标题或正文。
     * @param requirements 关联的生效需求
     * @param orders 尚未发布或取消的制作单
     * @param releases 依赖该规则的开放或待开放清单
     * @param unbound 未绑定的同名有效需求
     * @param watermark 受影响订单状态和修订摘要
     */
    public record Impact(long requirements, long orders, long releases, long unbound, String watermark) {}

    /** 重新启用前核对历史口径，历史数据不回写。
     * @param behavior 原行为版本
     * @param policy 冻结指标与模板 JSON，不包含业务值
     */
    record OriginalPolicy(int behavior, String policy) {}
    /** 限定当前空间和本次操作的模块。 */
    List<OriginalPolicy> originalPolicies(UUID ws, String module);
    /** 当前空间每个模块最新的配置。 */
    List<Current> current(UUID ws);
    /** 按类型查找曾经管理此需求的模块。 */
    Optional<String> owner(UUID ws, String type);
    /** 固定配置修订，不覆盖旧记录。 */
    void append(CoverageBinding b, String types, UUID actor, OffsetDateTime now);
    /** 保留预检，不改变当前绑定。 */
    void save(Preview row);
    /** 仅本人和当前空间能确认。 */
    Optional<Preview> preview(UUID ws, UUID actor, UUID id);
    /** 确认成功前检查过期时间和一次性消费。 */
    int consume(UUID ws, UUID actor, UUID id, long epoch, OffsetDateTime now);
    /** 清除本空间已失效且未确认的预检。 */
    void clean(UUID ws, OffsetDateTime now);
    /** 需求修订和配置修订在同一事务绑定。 */
    void bind(UUID ws, UUID revision, String module, long epoch);
    /** 按本计划生效修订批量获取绑定，不能逐候选读库。 */
    List<Linked> requirements(UUID ws, UUID plan);
    /** 检查在制任务的原始绑定，不追随需求的新修订。 */
    Optional<CoverageBinding> order(UUID ws, UUID revision);
    /** 开放时复制原计划的所有生效绑定。 */
    void bindRelease(UUID ws, UUID plan, UUID revision);
    /** 领取时复核清单开放时的全部依赖。 */
    List<CoverageBinding> release(UUID ws, UUID revision);
    /** 聚合本空间受影响的需求、制作单与清单，按稳定序列核对在途单据的版本。 */
    Impact impact(UUID ws, String module, String types);
}
