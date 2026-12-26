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

Memberships have explicit role sets. OWNER/ADMIN grant member administration and audit metadata access only. Content roles must be explicitly assigned; editing is separate from publication and withdrawal. The legacy `roleCode` is a display compatibility field, never an authorization source. Producer and reviewer access follows ownership and assignment; explicit OPERATOR, PUBLISHER and VIEWER roles grant broader reads. Broader reads never imply broader writes. Configurable audience groups and explicit deny policies remain open.

Member configuration changes lock the workspace row with `FOR NO KEY UPDATE`, recheck the actor after acquiring the lock, compare the membership revision, and preserve at least one active administrator. This serializes concurrent removals while allowing separate audit transactions to acquire foreign-key key-share locks. Role replacement and member status update commit together.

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
- Version creation locks the parent asset with `FOR NO KEY UPDATE`, rechecks authorization, allocates a version number and freezes content, file references, source declarations and acceptance items. An actor-scoped idempotency key returns the same snapshot on a matching retry and rejects different content.
- Version state transitions use optimistic locking. Only the assigned non-author reviewer can decide; approval requires every frozen acceptance item. Manual license verification is separate from review and records its evidence and decision.
- Catalog publication requires an approved version, verified license coverage for every requested dimension and the full time interval, and imported, clean files. Only successful publication changes `current_version_id`; withdrawal or license revocation clears it only when it points at that version and never falls back to older content.
- Internal file downloads require an authorized, active association in the same workspace. Version withdrawal, license denial/revocation and expired published licenses block new downloads through both exact-version and legacy file routes. Authorization and validity must come from the same association; independent valid reuse does not mutate the shared file.
- The legacy asset publication use case remains disabled. New publication uses the version workflow; it is catalog admission and does not implement Release, external distribution or Claim.
- Plan configuration and requirement revisions are append-only history. A coverage run locks a workspace qualification guard before the plan, freezes its revision, rule version and input watermark, and writes the run, result lines and persistent gap updates in one transaction; qualification-changing version, asset and work-order publication actions acquire the same guard. Later calculations never overwrite old batches.
- Work-order creation locks the plan before the gap, validates the current required revision, remaining allocatable quantity and frozen requirement deadline, reserves the gap, creates the staging asset and records the order in one transaction. The first phase enforces one deliverable unit per order; multi-unit demand is split into separate orders. An actor-scoped idempotency key returns the existing order without a second reservation.
- Deliverables freeze files, SHA-256 digests, evidence, source declaration and submitter. Review only changes the deliverable outcome and work-order status with optimistic locking; publishing rechecks license coverage, file safety and digests, creates exactly one formal asset version and converts the reservation into fulfilled quantity.

Source licenses are currently immutable declarations within version snapshots, with separate verification decisions. They are not shared license identities with cross-version revocation propagation. License and publication timestamps are normalized to UTC and stored as ISO strings in JSON snapshots; the web client interprets local input in the workspace's IANA timezone.

Planning access is separate from asset access. OPERATOR manages plans, coverage runs, gaps and work orders; PRODUCER and REVIEWER read and act only on assigned work orders; PUBLISHER reads approved orders and publishes the approved current deliverable; VIEWER receives broader read access. Assignment checks are repeated in the use case rather than inferred from list filtering alone.

## HTTP conventions

- Workspace-scoped resources live under `/api/v1/workspaces/{workspaceId}/...`.
- List endpoints use zero-based `page`, `size` between 1 and 100, and return `PageResponse`.
- Successful responses use the `{code,message,data,requestId}` envelope.
- Errors use RFC 9457 Problem Details with `application/problem+json`.
- API changes in code and `contracts/openapi.yaml` belong in the same pull request.
- All human-readable API documentation must be in Chinese, including titles, tags, summaries, operation rules, parameter and response descriptions, and model fields. Preserve protocol identifiers and actual example values. `npm run lint:openapi` checks Chinese coverage before validating the OpenAPI contract.

## Data and migrations

Flyway files under `server/src/main/resources/db/migration` are append-only. Add a new version for every schema or constraint change. Do not put speculative tables in the baseline without a use case and tests.

Every new table and column, including columns introduced by `ALTER TABLE`, must have meaningful Chinese `COMMENT ON TABLE` / `COMMENT ON COLUMN` statements in the same migration. Explain status values, units, timezone semantics and JSON contents. Fill omissions in published migrations with a new migration rather than changing their checksums. YAML configuration must have Chinese comments describing purpose, defaults, units, supported values and environment overrides; document configuration as it is added.

## File storage boundary

`application.port.out.file.FileStorage` isolates content storage from the application use cases. The default `LocalFileStorage` adapter writes under `content-ai-ops.storage.root` using temporary files and atomic moves. Internal object keys are never returned over HTTP; downloads always stream through a workspace-scoped use case that authorizes the caller and records audit.

## Adding a feature

1. Define or extend the domain behavior and invariants.
2. Add inbound/outbound ports only where an adapter boundary is needed.
3. Implement the use case in an application service with explicit metadata, workspace, and audit contexts.
4. Add the persistence adapter with workspace-scoped queries and optimistic locking where updates are possible.
5. Add REST DTOs/controller mapping and update `contracts/openapi.yaml`.
6. Add unit, architecture, and PostgreSQL integration tests, then update the web API client and view components.
