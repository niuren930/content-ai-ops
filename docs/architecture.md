# Architecture Guide

## Runtime shape

Content AI Ops is a modular monolith. The API is a Spring Boot application, the web client is a Vue SPA, and PostgreSQL is the source of truth. Keep the monolith until a module has a concrete scaling, deployment, or ownership boundary; split modules with explicit contracts before considering microservices.

## Backend dependency rules

```text
interfaces.rest -> application -> domain
infrastructure -> application ports
common.context <- interfaces + infrastructure
```

`application` must not depend on `common`, `interfaces`, or `infrastructure`. `domain` must remain framework-free. `common` is a shared kernel and must not depend on inner or adapter layers. ArchUnit enforces these directions and rejects package cycles between application and domain slices.

Application use cases receive `RequestMetadata` explicitly. `WorkspaceAccessService.require(...)` returns a `WorkspaceContext`; repositories and audit events use the workspace and actor IDs from that context rather than re-reading a request header. Audit writes use `AuditContext`.

## Transactions and concurrency

- Success audit for writes joins the business transaction.
- Read audit uses `recordReadSuccess` in a separate transaction so a read-only query transaction never writes.
- Denied audit uses `REQUIRES_NEW` so a rejected permission check is still recorded.
- Aggregate updates carry the expected version from the loaded aggregate. Asset updates use an explicit `UPDATE ... WHERE id AND workspace_id AND lock_version`; zero affected rows become a conflict.
- File uploads stream through a bounded temporary file, compute SHA-256 while copying, and persist one file object per `(workspace_id, sha256, storage_revision)`.
- File content is written through the outbound `FileStorage` port before the database unique-key race is resolved. Candidate objects use unique keys and register transaction-rollback cleanup, so losing or rolled-back uploads cannot remove a committed object.
- Asset-to-file links are stored separately in `asset_file`; composite workspace foreign keys prevent cross-tenant relationships at the database boundary.
- File upload transactions append `outbox_event` rows instead of performing scans inline. A relay transaction claims events with `SKIP LOCKED` and idempotently creates `file_processing_task` rows keyed by workspace, file and task type.
- Task claim and result commit use separate short transactions; content scanning runs outside database transactions. Expired processing leases are reclaimable, failed tasks back off and stop after their configured attempt limit.
- Security transitions use optimistic locking on `file_object`; only `CLEAN` files may be downloaded. Pending scans return a state conflict, while `INFECTED` and terminal `SCAN_FAILED` files are rejected before storage content is opened.

## HTTP conventions

- Workspace-scoped resources live under `/api/v1/workspaces/{workspaceId}/...`.
- List endpoints use zero-based `page`, `size` between 1 and 100, and return `PageResponse`.
- Successful responses use the `{code,message,data,requestId}` envelope.
- Errors use RFC 9457 Problem Details with `application/problem+json`.
- API changes in code and `contracts/openapi.yaml` belong in the same pull request.

## Data and migrations

Flyway files under `server/src/main/resources/db/migration` are append-only. Add a new version for every schema or constraint change. Do not put speculative tables in the baseline without a use case and tests.

## File storage boundary

`application.port.out.file.FileStorage` isolates content storage from the application use cases. The default `LocalFileStorage` adapter writes under `content-ai-ops.storage.root` using temporary files and atomic moves. Internal object keys are never returned over HTTP; downloads always stream through a workspace-scoped use case that authorizes the caller and records audit.

## Adding a feature

1. Define or extend the domain behavior and invariants.
2. Add inbound/outbound ports only where an adapter boundary is needed.
3. Implement the use case in an application service with explicit metadata, workspace, and audit contexts.
4. Add the persistence adapter with workspace-scoped queries and optimistic locking where updates are possible.
5. Add REST DTOs/controller mapping and update `contracts/openapi.yaml`.
6. Add unit, architecture, and PostgreSQL integration tests, then update the web API client and view components.
