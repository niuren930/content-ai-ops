package com.contentaiops.platform.application.planning;

import com.contentaiops.platform.application.port.out.planning.PlanningRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 复用后台任务开关，每分钟将到期需求证据固定下来，单个失败留待下一轮。 */
@Component
@ConditionalOnProperty(
        name = "content-ai-ops.processing.scheduling-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class DeadlineScheduler {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(DeadlineScheduler.class);
    private final PlanningRepository planning;
    private final PlanningApplicationService service;
    /** 注入计划查询与逐计划事务用例。 */
    public DeadlineScheduler(PlanningRepository planning, PlanningApplicationService service) {
        this.planning = planning;
        this.service = service;
    }
    /** 每轮最多处理一百个到期计划，失败不会中断其他空间。 */
    @Scheduled(fixedDelay = 60000)
    public void freezeDue() {
        for (var plan : planning.dueDeadlinePlans()) {
            try {
                service.freezeDeadlines(plan.workspaceId(), plan.id());
            } catch (RuntimeException error) {
                LOG.error(
                        "计划截止留档失败 {} error_type={}", plan.id(), error.getClass().getSimpleName());
            }
        }
    }
}
