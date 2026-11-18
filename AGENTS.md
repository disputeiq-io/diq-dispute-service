# diq-dispute-service

- **Role**: Case aggregate, lifecycle state machine, SLA deadlines, and outbox
- **Port**: 8082
- **Backing Store**: PostgreSQL (dispute_db, RLS)
- **Publishes**: dispute.case.filed.v1, dispute.case.state-changed.v1, dispute.case.decided.v1, dispute.sla.breach-warning.v1
- **Consumes**: ai.recommendation.generated.v1, document.evidence.extracted.v1
- **Verification**: `.\gradlew.bat check`

Follow `.agents/skills/disputeiq-engineering/SKILL.md`.