package com.contentaiops.platform.application.port.out.report;

import com.contentaiops.platform.domain.insights.ReportJob;
import com.contentaiops.platform.domain.insights.ReportJob.*;
import java.time.OffsetDateTime;
import java.util.*;

/** 报告持久化端口，只有调度领取和过期清理跨空间执行。 */
public interface ReportRepository {
    /** 序列化不可变数据和确认状态。
     * @param workspaceId 空间标识
     * @param id 预览及版本标识
     * @param ownerId 报告创建者
     * @param reportId 所属报告
     * @param template 模板键
     * @param payload 仅供应用解析的快照
     * @param expiresAt 预览期限
     * @param versionNo 未确认时为空
     */
    record Snapshot(
            UUID workspaceId,
            UUID id,
            UUID ownerId,
            UUID reportId,
            String template,
            String payload,
            OffsetDateTime expiresAt,
            Integer versionNo) {}
    /** 目录仅提供本人作业信息，打开版本时另行验证完整范围。
     * @param reportId 报告标识
     * @param versionId 版本标识
     * @param template 模板键
     * @param versionNo 版本序号
     * @param jobId 生成作业标识
     * @param status 作业状态
     * @param createdAt 确认时间
     * @param finishedAt 完成或失败时间
     */
    record Entry(
            UUID reportId,
            UUID versionId,
            String template,
            int versionNo,
            UUID jobId,
            Status status,
            OffsetDateTime createdAt,
            OffsetDateTime finishedAt) {}
    /** 分享只允许访问固定版本。
     * @param id 分享标识
     * @param versionId 获准版本
     * @param recipientId 指定收件人
     * @param recipient 收件人账号
     * @param expiresAt 截止时刻
     * @param revokedAt 主动撤销时刻
     * @param feedback 最新处理状态
     */
    record Share(
            UUID id,
            UUID versionId,
            UUID recipientId,
            String recipient,
            OffsetDateTime expiresAt,
            OffsetDateTime revokedAt,
            Feedback feedback) {
        /** 左闭右开，撤销即失效。 */
        public boolean active(OffsetDateTime now) {
            return revokedAt == null && expiresAt.isAfter(now);
        }
    }
    /** 修订反馈汇总。
     * @param total 总条数
     * @param closed 已关闭条数
     * @param rejected 不采纳条数
     */
    record Counts(long total, long closed, long rejected) {}
    /** 保存仅本人可确认的快照。 */
    void preview(Snapshot row);
    /** 精确读取本空间快照。 */
    Optional<Snapshot> snapshot(UUID ws, UUID id);
    /** 锁内只允许确认一次，版本号在报告内连续分配。 */
    int confirm(UUID ws, UUID id, OffsetDateTime now);
    /** 定期清除未确认且已到期的预览，不影响成功快照。 */
    void clean(OffsetDateTime now);
    /** 仅列出本人确认的版本索引，不取快照正文，未指定报告时每份只保留最近一版。 */
    List<Entry> list(UUID ws, UUID owner, UUID report, long offset, int limit);
    /** 在确认事务内排队。 */
    void enqueue(UUID ws, UUID owner, UUID id, UUID version, Kind kind, OffsetDateTime now);
    /** 仅按作业本人查状态。 */
    Optional<ReportJob> job(UUID ws, UUID owner, UUID id);
    /** 查询版本唯一的生成作业。 */
    Optional<ReportJob> generation(UUID ws, UUID version);
    /** 后台原子领取并回收失联执行者的租约，按空间与标识成对更新。 */
    Optional<ReportJob> take(OffsetDateTime now, OffsetDateTime until);
    /** 同一尝试才允许提交，过期执行者不能覆盖最新结果。 */
    int finish(UUID ws, UUID id, int attempt, Status status, OffsetDateTime now, byte[] content);
    /** 仅将失败作业按原参数重新排队。 */
    int retry(UUID ws, UUID id, int attempt);
    /** 单行文件结果，禁止把字节数组误映射为多行数字。
     * @param content 原始附件字节
     */
    record ReportBytes(byte[] content) {}
    /** 仅已完成的本人导出提供内容。 */
    ReportBytes content(UUID ws, UUID id, UUID owner);
    /** 核对所有参与统计的制作单当前访问范围。 */
    int visible(UUID ws, UUID actorId, String readScope, List<UUID> ids);
    /** 只统计绑定该修订领取记录的反馈，不读取原文和反馈人。 */
    Counts counts(UUID ws, UUID revision);
    /** 创建指定接收者的只读授权。 */
    void share(UUID ws, UUID id, UUID version, UUID recipient, OffsetDateTime expires);
    /** 读取单个分享以校验访问与撤销资格。 */
    Optional<Share> link(UUID ws, UUID id);
    /** 本人版本的分享记录，或本人收到的仍有效分享。 */
    List<Share> shares(UUID ws, UUID version, UUID recipient, OffsetDateTime now, long offset, int limit);
    /** 撤销立即生效，重发不会改变首次撤销时间。 */
    void revoke(UUID ws, UUID id, OffsetDateTime now);
    /** 条件写避免覆盖并发反馈或对失效链接提交反馈。 */
    int feedback(UUID ws, UUID id, Feedback previous, Feedback next, OffsetDateTime now);
}
