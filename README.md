# diq-dispute-service

Core dispute aggregate microservice enforcing lifecycle state transitions, SLA deadlines, idempotent case creation, PostgreSQL Row-Level Security (`tenant_id`), and transactional outbox persistence for **DisputeIQ**.

- **Default Port**: `8082`
- **Endpoints**:
  - `POST /api/v1/disputes`: File a new dispute case (`Idempotency-Key` supported, returns `X-Idempotent-Replayed`).
  - `GET /api/v1/disputes`: List disputes scoped to the active tenant using keyset cursor pagination (`created_at DESC, id DESC`).
    - Query parameters: `cursor` (opaque Base64url cursor from `nextCursor`), `limit` (1–100, default `25`), `state` (lifecycle state or `ALL`), `q` (case-insensitive search across `externalReference`, `merchantName`, and `reasonCode`).
    - Response fields: `items`, `nextCursor`, `hasMore`, `totalCount`.
  - `GET /api/v1/disputes/{caseId}`: Get single dispute details.
  - `GET /api/v1/disputes/analytics`: Compute tenant-scoped portfolio KPIs (`totalCases`, `openCases`, `wonCases`, `lostCases`, `respondedCases`, `acceptedLiabilityCases`, `expiredCases`, `recoveryRate`, `recoveredAmountCents`, `openExposureAmountCents`, `totalAmountCents`, `overdueOpenCases`, `dueWithin24hCases`, `stateCounts`).
  - `PATCH /api/v1/disputes/{caseId}/state`: Transition lifecycle state (`FILED`, `EVIDENCE_COLLECTION`, `AI_TRIAGE`, `AWAITING_REVIEW`, `RESPONDED`, `ACCEPTED_LIABILITY`, `WON`, `LOST`, `EXPIRED`).
  - `POST /api/v1/disputes/bulk-transition`: Batch-transition up to 50 dispute cases (`caseIds`, `targetState`) within the active tenant, isolating per-case `DisputeNotFoundException` / `InvalidDisputeTransitionException` errors into `failed[{caseId, reason}]`.
  - `GET /api/v1/disputes/{caseId}/events`: List persisted transactional outbox events for a case.
  - `DELETE /api/v1/disputes/test-data`: Guarded QA E2E cleanup returning `{ deletedCases, deletedEvents }`. Allowed **only** when `diq.service.environment=local` and `X-Tenant-Id` equals `33333333-3333-3333-3333-333333333333`; otherwise fails closed with `403 ProblemDetail` (`https://disputeiq.io/errors/test-data-cleanup-forbidden`).
  - `GET /api/v1/system/info`: Service & Java 21 virtual-thread telemetry.

## Build & Verify

```powershell
Set-Location D:\Projects\disputeiq\diq-dispute-service
.\gradlew.bat check --no-daemon
```
