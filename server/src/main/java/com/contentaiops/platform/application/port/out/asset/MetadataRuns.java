package com.contentaiops.platform.application.port.out.asset;

import com.contentaiops.platform.domain.asset.MetadataAdvice;
import java.time.OffsetDateTime;
import java.util.*;

/** 只按准确版本与附件取用正文，运行历史不保存原文。 */
public interface MetadataRuns {
    /** 与存储和索引修订绑定的正文。
     * @param revision 文件存储修订
     * @param indexedAt 索引建立时间
     * @param body 受限的文字前缀
     * @param truncated 是否超出单次整理范围
     */
    record Source(int revision, OffsetDateTime indexedAt, String body, boolean truncated) {}
    /** 本人已完成、尚未采纳的建议来源。
     * @param versionId 原始版本
     * @param fileId 对应附件
     * @param revision 存储修订
     * @param indexedAt 提取时刻
     * @param sourceVersion 版本锁号
     */
    record Origin(UUID versionId, UUID fileId, int revision, OffsetDateTime indexedAt, long sourceVersion) {}
    /** 只返回当前修订已完整提取的结果，部分、失败或等待的正文不可用。 */
    Source source(UUID ws, UUID asset, UUID version, UUID file, boolean ocr, int limit);
    /** 空间资格锁内统计近一小时已预留的运行，失败也占额度。 */
    long recent(UUID ws);
    /** 出站之前预留调用并冻结操作者、参数及来源。 */
    void begin(
            UUID ws,
            UUID id,
            UUID actor,
            UUID asset,
            Origin origin,
            MetadataGenerator.Settings settings,
            int chars,
            String trace);
    /** 标记读取与校验失败，不记录异常正文。 */
    void fail(UUID ws, UUID id);
    /** 单次运行成功时只写入建议的原文定位。 */
    void success(UUID ws, UUID id, List<MetadataAdvice.Evidence> evidence);
    /** 仅在同一资产、本人、同一空间中查找未采纳的成功记录。 */
    Origin origin(UUID ws, UUID id, UUID actor, UUID asset);
    /** 与新版本写入同事务绑定运行，拒绝重复使用。 */
    int adopt(UUID ws, UUID id, UUID actor, UUID asset, UUID version);
}
