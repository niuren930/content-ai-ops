package com.contentaiops.platform.file;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.file.*;
import com.contentaiops.platform.application.port.out.file.WorkspaceUploadPolicyRepository;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.WorkspaceAccessService;
import com.contentaiops.platform.domain.file.WorkspaceUploadPolicy;
import java.util.*;
import org.junit.jupiter.api.Test;

/** 空间配置不能突破部署能力，环境收紧也不能反向扩大原白名单。 */
class WorkspaceUploadPolicyServiceTest {
    /** 旧配置与部署格式无交集时保持禁止上传，同时保留版本供管理员修复。 */
    @Test
    void deploymentChangesTightenExistingSettings() {
        var repository = mock(WorkspaceUploadPolicyRepository.class);
        var workspace = UUID.randomUUID();
        when(repository.find(workspace))
                .thenReturn(Optional.of(new WorkspaceUploadPolicy(Set.of("pdf"), 500, 1000, 2)));
        var service = new WorkspaceUploadPolicyService(
                repository,
                mock(WorkspaceRepository.class),
                mock(WorkspaceAccessService.class),
                mock(AuditService.class),
                new FileUploadPolicy(100),
                new UploadPolicy(Set.of("txt"), 200),
                new UploadPrechecker());
        var effective = service.effective(workspace);
        assertTrue(effective.allowedExtensions().isEmpty());
        assertEquals(100, effective.maxFileSizeBytes());
        assertEquals(200, effective.workspaceQuotaBytes());
        assertEquals(2, effective.lockVersion());
    }
    /** 超过部署上限的修改拒绝写入，合法配置递增版本且记录审计。 */
    @Test
    void administratorCannotExceedDeploymentCaps() {
        var repository = mock(WorkspaceUploadPolicyRepository.class);
        var workspace = UUID.randomUUID();
        var actor = UUID.randomUUID();
        var service = new WorkspaceUploadPolicyService(
                repository,
                mock(WorkspaceRepository.class),
                mock(WorkspaceAccessService.class),
                mock(AuditService.class),
                new FileUploadPolicy(100),
                new UploadPolicy(Set.of("txt"), 200),
                new UploadPrechecker());
        var request = new RequestMetadata("policy", "policy");
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> service.update(workspace, actor, new WorkspaceUploadPolicy(Set.of("txt"), 101, 200, 0), request));
        verify(repository, never()).save(any(), any(), any());
        var updated = service.update(workspace, actor, new WorkspaceUploadPolicy(Set.of(".TXT"), 100, 200, 0), request);
        assertEquals(1, updated.lockVersion());
        assertEquals(Set.of("txt"), updated.allowedExtensions());
        verify(repository).save(workspace, actor, updated);
    }
}
