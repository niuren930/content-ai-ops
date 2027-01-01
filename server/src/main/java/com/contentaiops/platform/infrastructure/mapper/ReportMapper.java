package com.contentaiops.platform.infrastructure.mapper;

import com.contentaiops.platform.application.port.out.report.ReportRepository;
import com.contentaiops.platform.domain.insights.ReportJob;
import com.contentaiops.platform.domain.insights.ReportJob.*;
import java.time.OffsetDateTime;
import java.util.*;
import org.apache.ibatis.annotations.*;

/** 快照与队列全部按复合键关联，防止跨空间引用。 */
@Mapper
public interface ReportMapper extends ReportRepository {
    /** 查询进度时避免载入文件。 */
    String JOB = "id,workspace_id,version_id,kind,status,attempt,created_at,finished_at";
    /** 分享不携带报告内容。 */
    String SHARE = "h.id,h.version_id,h.recipient_id,u.username AS recipient,h.expires_at,h.revoked_at,h.feedback";
    /** 保存仅本人可确认的快照。 */
    @Override
    @Insert(
            "INSERT INTO report_snapshot(workspace_id,id,owner_id,report_id,template,payload,expires_at) VALUES (#{workspaceId},#{id},#{ownerId},#{reportId},#{template},CAST(#{payload} AS jsonb),#{expiresAt})")
    void preview(Snapshot row);
    /** 精确读取本空间快照。 */
    @Override
    @Select(
            "SELECT workspace_id,id,owner_id,report_id,template,payload::text,expires_at,version_no FROM report_snapshot WHERE workspace_id=#{ws} AND id=#{id}")
    Optional<Snapshot> snapshot(@Param("ws") UUID ws, @Param("id") UUID id);
    /** 锁内只允许确认一次，版本号在报告内连续分配。 */
    @Override
    @Update(
            "UPDATE report_snapshot s SET version_no=1+coalesce((SELECT max(version_no) FROM report_snapshot WHERE workspace_id=#{ws} AND report_id=s.report_id),0) WHERE workspace_id=#{ws} AND id=#{id} AND version_no IS NULL AND expires_at>#{now}")
    int confirm(@Param("ws") UUID ws, @Param("id") UUID id, @Param("now") OffsetDateTime now);
    /** 定期清除未确认且已到期的预览，不影响成功快照。 */
    @Override
    @Delete("DELETE FROM report_snapshot WHERE version_no IS NULL AND expires_at<=#{now}")
    void clean(@Param("now") OffsetDateTime now);
    /** 仅列出本人确认的版本索引，不取快照正文，未指定报告时每份只保留最近一版。 */
    @Override
    @Select(
            """
<script>
 SELECT s.report_id,s.id AS version_id,s.template,s.version_no,j.id AS job_id,j.status,j.created_at,j.finished_at
 FROM report_snapshot s JOIN report_job j ON j.workspace_id=s.workspace_id AND j.version_id=s.id AND j.kind='GENERATE'
 WHERE s.workspace_id=#{ws} AND s.owner_id=#{owner}
 <choose><when test="report!=null">AND s.report_id=#{report}</when><otherwise>
 AND NOT EXISTS (SELECT 1 FROM report_snapshot n WHERE n.workspace_id=s.workspace_id AND n.report_id=s.report_id AND n.version_no>s.version_no)
 </otherwise></choose>
 ORDER BY j.created_at DESC,s.version_no DESC,s.id LIMIT #{limit} OFFSET #{offset}
 </script>
""")
    List<Entry> list(
            @Param("ws") UUID ws,
            @Param("owner") UUID owner,
            @Param("report") UUID report,
            @Param("offset") long offset,
            @Param("limit") int limit);
    /** 在确认事务内排队。 */
    @Override
    @Insert(
            "INSERT INTO report_job(workspace_id,owner_id,id,version_id,kind,status,created_at) VALUES (#{ws},#{owner},#{id},#{version},#{kind},'QUEUED',#{now})")
    void enqueue(
            @Param("ws") UUID ws,
            @Param("owner") UUID owner,
            @Param("id") UUID id,
            @Param("version") UUID version,
            @Param("kind") Kind kind,
            @Param("now") OffsetDateTime now);
    /** 仅按作业本人查状态。 */
    @Override
    @Select("SELECT " + JOB + " FROM report_job WHERE workspace_id=#{ws} AND owner_id=#{owner} AND id=#{id}")
    Optional<ReportJob> job(@Param("ws") UUID ws, @Param("owner") UUID owner, @Param("id") UUID id);
    /** 查询版本唯一的生成作业。 */
    @Override
    @Select("SELECT " + JOB + " FROM report_job WHERE workspace_id=#{ws} AND version_id=#{version} AND kind='GENERATE'")
    Optional<ReportJob> generation(@Param("ws") UUID ws, @Param("version") UUID version);
    /** 后台原子领取并回收失联执行者的租约，按空间与标识成对更新。 */
    @Override
    @Select(
            value =
                    """
UPDATE report_job SET status='RUNNING',attempt=attempt+1,lease_until=#{until}
 WHERE (workspace_id,id)=(SELECT workspace_id,id FROM report_job WHERE status='QUEUED' OR (status='RUNNING' AND lease_until<=#{now}) ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED) RETURNING
"""
                            + JOB,
            affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    Optional<ReportJob> take(@Param("now") OffsetDateTime now, @Param("until") OffsetDateTime until);
    /** 同一尝试才允许提交，过期执行者不能覆盖最新结果。 */
    @Override
    @Update(
            "UPDATE report_job SET status=#{status},finished_at=#{now},content=#{content,jdbcType=BINARY},lease_until=NULL WHERE workspace_id=#{ws} AND id=#{id} AND attempt=#{attempt} AND status='RUNNING' AND lease_until>#{now}")
    int finish(
            @Param("ws") UUID ws,
            @Param("id") UUID id,
            @Param("attempt") int attempt,
            @Param("status") Status status,
            @Param("now") OffsetDateTime now,
            @Param("content") byte[] content);
    /** 仅将失败作业按原参数重新排队。 */
    @Override
    @Update(
            "UPDATE report_job SET status='QUEUED',finished_at=NULL WHERE workspace_id=#{ws} AND id=#{id} AND status='FAILED' AND attempt=#{attempt}")
    int retry(@Param("ws") UUID ws, @Param("id") UUID id, @Param("attempt") int attempt);
    /** 仅已完成的本人导出提供内容。 */
    @Override
    @Select(
            "SELECT content FROM report_job WHERE workspace_id=#{ws} AND id=#{id} AND owner_id=#{owner} AND status='SUCCEEDED' AND kind!='GENERATE'")
    ReportBytes content(@Param("ws") UUID ws, @Param("id") UUID id, @Param("owner") UUID owner);
    /** 核对所有参与统计的制作单当前访问范围。 */
    @Override
    @Select(
            """
<script>SELECT count(*) FROM work_order WHERE workspace_id=#{ws} AND id IN <foreach collection="ids" item="id" open="(" close=")" separator=",">#{id}</foreach>
"""
                    + WorkOrderMapper.READ_SCOPE + """
 </script>
""")
    int visible(
            @Param("ws") UUID ws,
            @Param("actorId") UUID actorId,
            @Param("readScope") String readScope,
            @Param("ids") List<UUID> ids);
    /** 只统计绑定该修订领取记录的反馈，不读取原文和反馈人。 */
    @Override
    @Select(
            "SELECT count(*) AS total,count(*) FILTER (WHERE f.status='CLOSED') AS closed,count(*) FILTER (WHERE f.status='REJECTED') AS rejected FROM feedback f JOIN content_claim c ON c.workspace_id=f.workspace_id AND c.id=f.claim_id WHERE f.workspace_id=#{ws} AND c.release_revision_id=#{revision}")
    Counts counts(@Param("ws") UUID ws, @Param("revision") UUID revision);
    /** 创建指定接收者的只读授权。 */
    @Override
    @Insert(
            "INSERT INTO report_share(workspace_id,id,version_id,recipient_id,expires_at) VALUES(#{ws},#{id},#{version},#{recipient},#{expires})")
    void share(
            @Param("ws") UUID ws,
            @Param("id") UUID id,
            @Param("version") UUID version,
            @Param("recipient") UUID recipient,
            @Param("expires") OffsetDateTime expires);
    /** 读取单个分享以校验访问与撤销资格。 */
    @Override
    @Select(
            "SELECT " + SHARE
                    + " FROM report_share h JOIN user_account u ON u.id=h.recipient_id WHERE h.workspace_id=#{ws} AND h.id=#{id}")
    Optional<Share> link(@Param("ws") UUID ws, @Param("id") UUID id);
    /** 本人版本的分享记录，或本人收到的仍有效分享。 */
    @Override
    @Select(
            """
<script>SELECT
""" + SHARE
                    + """
 FROM report_share h JOIN user_account u ON u.id=h.recipient_id WHERE h.workspace_id=#{ws}
 <choose><when test="version!=null">AND h.version_id=#{version}</when><otherwise>AND h.recipient_id=#{recipient} AND h.expires_at>#{now} AND h.revoked_at IS NULL</otherwise></choose>
 ORDER BY h.expires_at DESC,h.id LIMIT #{limit} OFFSET #{offset}</script>
""")
    List<Share> shares(
            @Param("ws") UUID ws,
            @Param("version") UUID version,
            @Param("recipient") UUID recipient,
            @Param("now") OffsetDateTime now,
            @Param("offset") long offset,
            @Param("limit") int limit);
    /** 撤销立即生效，重发不会改变首次撤销时间。 */
    @Override
    @Update("UPDATE report_share SET revoked_at=#{now} WHERE workspace_id=#{ws} AND id=#{id} AND revoked_at IS NULL")
    void revoke(@Param("ws") UUID ws, @Param("id") UUID id, @Param("now") OffsetDateTime now);
    /** 条件写避免覆盖并发反馈或对失效链接提交反馈。 */
    @Override
    @Update(
            "UPDATE report_share SET feedback=#{next} WHERE workspace_id=#{ws} AND id=#{id} AND feedback IS NOT DISTINCT FROM CAST(#{previous} AS text) AND revoked_at IS NULL AND expires_at>#{now}")
    int feedback(
            @Param("ws") UUID ws,
            @Param("id") UUID id,
            @Param("previous") Feedback previous,
            @Param("next") Feedback next,
            @Param("now") OffsetDateTime now);
}
