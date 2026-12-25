# ADR 0001: Modular Monolith with Explicit Contexts

## Status

Accepted.

## Context

The platform will add file processing, AI parsing, vector indexing, and channel connectors. Those capabilities need fast independent contribution without introducing distributed transactions or premature microservice operations.

## Decision

- Keep one deployable backend and PostgreSQL database.
- Preserve hexagonal boundaries inside each application feature slice.
- Pass request metadata to use cases as a value object instead of reading HTTP `ThreadLocal` state from application code.
- Return a validated `WorkspaceContext` from authorization and derive repository/audit scope from it.
- Represent audit subjects with `AuditContext` and write read audit in an isolated transaction.
- Enforce layer and module-cycle rules with ArchUnit.
- Use explicit version predicates for mutable aggregates.

## Consequences

- Contributors touch domain, application, adapter, contract, and tests for each new use case.
- API and application use cases cannot silently depend on HTTP request state.
- Background workers must construct explicit workspace and request metadata instead of relying on an HTTP filter.
- Future asynchronous work should introduce an outbox/domain-event boundary rather than adding hidden writes to existing transactions.
