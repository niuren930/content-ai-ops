package com.contentaiops.platform.command;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.contentaiops.platform.application.command.CommandIdempotencyService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.command.CommandReceiptRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.command.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** 命令回执只复用相同参数的成功身份，失败不提前占用键。 */
class CommandIdempotencyServiceTest {
    /** 嵌套映射换序仍是同一命令，改值返回冲突且不再次执行。 */
    @Test
    void normalizesNestedMapsAndRejectsParameterChanges() {
        var receipts = mock(CommandReceiptRepository.class);
        var space = mock(WorkspaceRepository.class);
        var service = new CommandIdempotencyService(receipts, space, new ObjectMapper(), Clock.systemUTC());
        UUID ws = UUID.randomUUID(), actor = UUID.randomUUID(), key = UUID.randomUUID(), result = UUID.randomUUID();
        var saved = new AtomicReference<CommandReceipt>();
        when(receipts.find(ws, actor, CommandOperation.IMPORT_PREVIEW_CREATE, key))
                .thenAnswer(call -> Optional.ofNullable(saved.get()));
        doAnswer(call -> {
                    saved.set(call.getArgument(0));
                    return null;
                })
                .when(receipts)
                .save(any());
        var request = new RequestMetadata("command-request", "command-trace");
        var mapping = new LinkedHashMap<String, String>();
        mapping.put("title", "标题");
        mapping.put("type_code", "类型");
        assertThat(service.execute(
                        ws,
                        actor,
                        CommandOperation.IMPORT_PREVIEW_CREATE,
                        key,
                        Map.of("mapping", mapping),
                        request,
                        () -> result))
                .isEqualTo(result);
        var reverse = new LinkedHashMap<String, String>();
        reverse.put("type_code", "类型");
        reverse.put("title", "标题");
        assertThat(service.execute(
                        ws,
                        actor,
                        CommandOperation.IMPORT_PREVIEW_CREATE,
                        key,
                        Map.of("mapping", reverse),
                        request,
                        () -> {
                            throw new AssertionError("禁止重复写入");
                        }))
                .isEqualTo(result);
        assertThatThrownBy(() -> service.execute(
                        ws,
                        actor,
                        CommandOperation.IMPORT_PREVIEW_CREATE,
                        key,
                        Map.of("mapping", Map.of("title", "新列")),
                        request,
                        () -> result))
                .isInstanceOf(ApplicationExceptions.Conflict.class);
        verify(receipts, times(1)).save(any());
        assertThat(saved.get().requestId()).isEqualTo("command-request");
        assertThat(saved.get().traceId()).isEqualTo("command-trace");
    }
    /** 业务抛错不保存回执，调用方可用原键重试。 */
    @Test
    void doesNotSaveReceiptWhenBusinessFails() {
        var receipts = mock(CommandReceiptRepository.class);
        var service = new CommandIdempotencyService(
                receipts, mock(WorkspaceRepository.class), new ObjectMapper(), Clock.systemUTC());
        when(receipts.find(any(), any(), any(), any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.execute(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        CommandOperation.ASSET_CREATE,
                        UUID.randomUUID(),
                        Map.of(),
                        new RequestMetadata("r", "t"),
                        () -> {
                            throw new IllegalStateException("事务失败");
                        }))
                .isInstanceOf(IllegalStateException.class);
        verify(receipts, never()).save(any());
    }
    /** 历史事件和任务缺失追踪时使用稳定自身身份，不把空值冒充原请求。 */
    @Test
    void oldProcessingDataGetsStableFallbackIdentities() {
        var now = java.time.OffsetDateTime.now();
        var event = com.contentaiops.platform.domain.processing.OutboxEvent.fileUploaded(
                UUID.randomUUID(), UUID.randomUUID(), now);
        assertThat(event.requestId()).isEqualTo("event-" + event.id());
        assertThat(event.traceId()).isEqualTo(event.requestId());
        var task = com.contentaiops.platform.domain.processing.ProcessingTask.securityScan(
                        event.workspaceId(), event.aggregateId(), now, 3)
                .withTrace(event.requestId(), event.traceId());
        assertThat(task.traceId()).isEqualTo(event.traceId());
    }
}
