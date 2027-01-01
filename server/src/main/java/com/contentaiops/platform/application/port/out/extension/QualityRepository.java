package com.contentaiops.platform.application.port.out.extension;

import java.time.OffsetDateTime;
import java.util.*;

/** 行业版本、导入与质量检查的不可变证据。 */
public interface QualityRepository {
    /** 导入任务已冻结的类型。
     * @param typeCode 资料类型
     * @param epoch 配置代次
     */
    public record Selection(String typeCode, long epoch) {}

    /** 检查结果与执行身份。
     * @param workspaceId 所属空间
     * @param id 检查标识
     * @param versionId 资产版本
     * @param deliverableId 制作稿件
     * @param module 扩展键
     * @param epoch 规则代次
     * @param rule 质量规则键
     * @param action 本次阶段
     * @param actorId 触发人
     * @param checkedAt 记录时刻
     * @param inputDigest 规范输入摘要
     * @param moduleDigest 执行包摘要
     * @param findings 脱离业务正文保存的问题数组
     */
    public record Check(
            UUID workspaceId,
            UUID id,
            UUID versionId,
            UUID deliverableId,
            String module,
            long epoch,
            String rule,
            String action,
            UUID actorId,
            OffsetDateTime checkedAt,
            String inputDigest,
            String moduleDigest,
            String findings) {}

    /** 版本首次登记绑定到原配置。 */
    void bind(UUID ws, UUID asset, UUID version, String code, String module, long epoch, String rule);
    /** 识别已属于行业的资产，即使未传前置版本也不允许改成其他类型。 */
    Optional<String> ownedType(UUID ws, UUID asset);
    /** 同批次只按类型冻结一次。 */
    void capture(UUID ws, UUID job, String code, String module, long epoch);
    /** 批量读取导入预览的配置代次。 */
    List<Selection> selections(UUID ws, UUID job);
    /** 保存不可变稿件的补充字段。 */
    void delivery(UUID ws, UUID id, String fields);
    /** 记录本次检查的业务决定与证据。 */
    void record(Check entry);
    /** 仅在原版本读取授权通过后查询检查结果。 */
    List<Check> history(UUID ws, UUID version);
    /** 制作单已授权后，一次查询该单全部稿件的历史。 */
    List<Check> deliveries(UUID ws, UUID order);
}
