# diq-dispute-service

Core dispute aggregate microservice enforcing lifecycle state transitions, SLA deadlines, idempotent case creation, PostgreSQL Row-Level Security (`tenant_id`), and transactional outbox persistence for **DisputeIQ**.

- **Default Port**: `8082`
- **Endpoints**:
  - `POST /api/v1/disputes`: File a new dispute case (`Idempotency-Key` supported, returns `X-Idempotent-Replayed`).
  - `GET /api/v1/disputes`: List disputes scoped to the active tenant.
  - `GET /api/v1/disputes/{caseId}`: Get single dispute details.
  - `PATCH /api/v1/disputes/{caseId}/state`: Transition lifecycle state (`FILED`, `EVIDENCE_COLLECTION`, `AI_TRIAGE`, `AWAITING_REVIEW`, `RESPONDED`, `ACCEPTED_LIABILITY`, `WON`, `LOST`, `EXPIRED`).
  - `GET /api/v1/disputes/{caseId}/events`: List persisted transactional outbox events for a case.
  - `GET /api/v1/system/info`: Service & Java 21 virtual-thread telemetry.

## Build & Verify

```powershell
Set-Location D:\Projects\disputeiq\diq-dispute-service
.\gradlew.bat check --no-daemon
```
