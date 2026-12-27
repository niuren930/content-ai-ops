package com.contentaiops.platform.processing;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.contentaiops.platform.application.port.out.processing.*;
import com.contentaiops.platform.application.processing.*;
import com.contentaiops.platform.domain.processing.*;
import java.time.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Outbox 发布先匹配当前领取；重复或迟到事件不重置任务和追踪来源。 */
class OutboxEventDispatchServiceTest {
    /** 已发布或过期领取不能触碰任务，即使旧任务已失败。 */
    @Test
    void stalePublicationDoesNotCreateOrResetTask() {
        var outbox = mock(OutboxEventRepository.class);
        var tasks = mock(ProcessingTaskRepository.class);
        var now = OffsetDateTime.now();
        var event = OutboxEvent.fileUploaded(UUID.randomUUID(), UUID.randomUUID(), now)
                .withTrace("old-request", "old-trace");
        var service = new OutboxEventDispatchService(
                outbox, tasks, new ProcessingPolicy(3, 3, Duration.ofMinutes(1)), Clock.systemUTC());
        service.publish(event);
        verify(outbox).markPublished(eq(event), any());
        verifyNoInteractions(tasks);
    }
    /** 成功领取先做条件更新，再按当前事件来源创建任务，事务失败由真实数据库回归验证。 */
    @Test
    void currentPublicationPreservesOriginAndChecksOwnershipFirst() {
        var outbox = mock(OutboxEventRepository.class);
        var tasks = mock(ProcessingTaskRepository.class);
        var event = OutboxEvent.fileUploaded(UUID.randomUUID(), UUID.randomUUID(), OffsetDateTime.now())
                .withTrace("request-origin", "trace-origin");
        when(outbox.markPublished(eq(event), any())).thenReturn(true);
        new OutboxEventDispatchService(
                        outbox, tasks, new ProcessingPolicy(3, 3, Duration.ofMinutes(1)), Clock.systemUTC())
                .publish(event);
        var order = inOrder(outbox, tasks);
        order.verify(outbox).markPublished(eq(event), any());
        var capture = ArgumentCaptor.forClass(ProcessingTask.class);
        order.verify(tasks).createOrGet(capture.capture());
        assertThat(capture.getValue().requestId()).isEqualTo("request-origin");
        assertThat(capture.getValue().traceId()).isEqualTo("trace-origin");
    }
}
