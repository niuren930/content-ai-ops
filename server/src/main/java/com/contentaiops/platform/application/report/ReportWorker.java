package com.contentaiops.platform.application.report;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.port.out.report.ReportRepository;
import com.contentaiops.platform.application.processing.ProcessingPolicy;
import com.contentaiops.platform.domain.insights.*;
import com.contentaiops.platform.domain.insights.ReportJob.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;

/** 领取、复鉴权并交付报告作业。 */
@Service
public class ReportWorker {
    /** 作业与快照。 */
    private final ReportRepository data;
    /** 当前资格。 */
    private final ReportAccess access;
    /** 导出时效提示。 */
    private final ReportSources sources;
    /** 复用现有作业租期。 */
    private final ProcessingPolicy policy;
    /** 服务端时间。 */
    private final Clock clock;
    /** 注入领取、复鉴权并交付报告作业所需依赖。 */
    public ReportWorker(
            ReportRepository data, ReportAccess access, ReportSources sources, ProcessingPolicy policy, Clock clock) {
        this.data = data;
        this.access = access;
        this.sources = sources;
        this.policy = policy;
        this.clock = clock;
    }
    /** 领取独立提交，失败后可手动重试，进程中断则由租约回收。 */
    public boolean runOne() {
        var now = OffsetDateTime.now(clock);
        var next = data.take(now, now.plus(policy.taskLease()));
        if (next.isEmpty()) return false;
        var j = next.get();
        try {
            var bytes = process(j);
            data.finish(j.workspaceId(), j.id(), j.attempt(), Status.SUCCEEDED, OffsetDateTime.now(clock), bytes);
        } catch (RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger(ReportWorker.class)
                    .warn(
                            "event=report_failed job={} error_type={}",
                            j.id(),
                            failure.getClass().getSimpleName());
            data.finish(j.workspaceId(), j.id(), j.attempt(), Status.FAILED, OffsetDateTime.now(clock), null);
        }
        return true;
    }
    /** 生成作业核准整个预览，导出作业只读取生成已成功的原版本。 */
    private byte[] process(ReportJob j) {
        var s = data.snapshot(j.workspaceId(), j.versionId()).orElseThrow();
        var trace = j.id().toString();
        var c = AuditContext.actor(j.workspaceId(), s.ownerId(), new RequestMetadata(trace, trace));
        var doc = access.open(c, s, j.kind() != Kind.GENERATE);
        access.requireFormat(c, doc, j.kind());
        if (j.kind() == Kind.GENERATE) return null;
        var generated = access.generated(s);
        return ReportFile.encode(
                j.kind(), s.id(), s.versionNo(), generated.finishedAt(), doc, sources.warning(j.workspaceId(), doc));
    }
    /** 仅删除未确认且已过期的预览。 */
    public void clean() {
        data.clean(OffsetDateTime.now(clock));
    }
}
