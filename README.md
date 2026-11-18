# diq-dispute-service

Case aggregate, lifecycle state machine, SLA deadlines, and outbox

- **Port**: 8082
- **Backing Store**: PostgreSQL (dispute_db, RLS)

## Verify

```powershell
.\gradlew.bat check
```