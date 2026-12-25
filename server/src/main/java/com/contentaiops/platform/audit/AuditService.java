package com.contentaiops.platform.audit;

import java.util.UUID;
import com.contentaiops.platform.security.RequestContext;
import org.springframework.stereotype.Service;

@Service
public class AuditService {
    private final AuditEventRepository repository;

    public AuditService(AuditEventRepository repository) {
        this.repository = repository;
    }

    public void record(UUID workspaceId, UUID actorUserId, String subject, String action, String objectType,
            UUID objectId, String outcome) {
        repository.record(workspaceId, actorUserId, subject, action, objectType, objectId, outcome,
                RequestContext.requestId(), RequestContext.traceId());
    }
}

