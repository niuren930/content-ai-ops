package com.contentaiops.platform.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.domain.importing.ImportRow;
import com.contentaiops.platform.domain.importing.ImportRowResult;
import com.contentaiops.platform.domain.importing.ImportSuggestion;
import com.contentaiops.platform.infrastructure.mapper.ImportJobMapper;
import com.contentaiops.platform.infrastructure.mapper.UploadJobMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.ImportRowRow;
import com.contentaiops.platform.infrastructure.persistence.repository.ImportJobRepositoryImpl;
import com.contentaiops.platform.infrastructure.persistence.repository.UploadJobRepositoryImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 校验导入行持久化的语句数量和行数不匹配保护，真实字段映射由 PostgreSQL 集成测试覆盖。 */
class ImportRowBatchTest {
    /** 只模拟持久化所需状态，避免把测试耦合到预览规则。 */
    private ImportRow sample() {
        var row = mock(ImportRow.class);
        when(row.resultStatus()).thenReturn(ImportRowResult.PENDING);
        when(row.suggestedResult()).thenReturn(ImportSuggestion.FAILED);
        return row;
    }

    /** 千行应分十次提交给 Mapper，尾批只绑定剩余的行，空批次不生成无效 SQL。 */
    @Test
    void batchesAreBoundedAndRetainTheTail() {
        var mapper = mock(ImportJobMapper.class);
        var repository = new ImportJobRepositoryImpl(mapper, new ObjectMapper());
        var sizes = new ArrayList<Integer>();
        when(mapper.insertRows(anyList())).thenAnswer(call -> {
            List<ImportRowRow> batch = call.getArgument(0);
            sizes.add(batch.size());
            return batch.size();
        });
        repository.createRows(List.of());
        repository.createRows(Collections.nCopies(1000, sample()));
        assertThat(sizes).containsExactlyElementsOf(Collections.nCopies(10, 100));
        sizes.clear();
        repository.createRows(Collections.nCopies(101, sample()));
        assertThat(sizes).containsExactly(100, 1);
    }

    /** 写入数量不符立即向应用层抛出冲突，由调用事务回滚，不再尝试余下批次。 */
    @Test
    void shortInsertStopsBeforeNextBatch() {
        var mapper = mock(ImportJobMapper.class);
        var repository = new ImportJobRepositoryImpl(mapper, new ObjectMapper());
        when(mapper.insertRows(anyList())).thenReturn(99);
        assertThatThrownBy(() -> repository.createRows(Collections.nCopies(101, sample())))
                .isInstanceOf(ApplicationExceptions.Conflict.class);
        verify(mapper).insertRows(anyList());
    }

    /** 锁顺序跨越 UUID 的符号位与分批边界时仍须和 PostgreSQL、批次取消保持一致。 */
    @Test
    void locksJobsInDatabaseOrderAcrossBatches() {
        var mapper = mock(UploadJobMapper.class);
        var repository = new UploadJobRepositoryImpl(mapper);
        var workspace = UUID.randomUUID();
        var batches = new ArrayList<List<UUID>>();
        when(mapper.lockJobs(org.mockito.ArgumentMatchers.eq(workspace), anyList()))
                .thenAnswer(call -> {
                    batches.add(List.copyOf(call.getArgument(1)));
                    return List.of();
                });
        var ids = new java.util.HashSet<UUID>();
        repository.lockByIds(workspace, ids);
        assertThat(batches).isEmpty();
        var last = new UUID(Long.MIN_VALUE, 0);
        ids.add(last);
        for (int i = 999; i >= 0; i--) ids.add(new UUID(0, i));
        repository.lockByIds(workspace, ids);
        assertThat(batches).hasSize(2);
        assertThat(batches.get(0)).hasSize(1000).isSorted();
        assertThat(batches.get(1)).containsExactly(last);
        verify(mapper, org.mockito.Mockito.times(2)).lockJobs(org.mockito.ArgumentMatchers.eq(workspace), anyList());
    }

    /** 确认仅需更新处置结果，禁止为了回填状态重新读取原始 CSV 和候选集合。 */
    @Test
    void confirmationDoesNotReserializePreview() {
        var mapper = mock(ImportJobMapper.class);
        var repository = new ImportJobRepositoryImpl(mapper, new ObjectMapper());
        var row = sample();
        when(mapper.updateRow(org.mockito.ArgumentMatchers.any())).thenReturn(1);
        repository.updateRows(List.of(row));
        verify(row, never()).rawData();
        verify(row, never()).duplicateCandidates();
    }
}
