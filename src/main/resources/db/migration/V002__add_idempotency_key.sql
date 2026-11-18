ALTER TABLE dispute_case ADD COLUMN idempotency_key VARCHAR(64);
UPDATE dispute_case SET idempotency_key = external_reference WHERE idempotency_key IS NULL;
ALTER TABLE dispute_case ALTER COLUMN idempotency_key SET NOT NULL;
ALTER TABLE dispute_case ADD CONSTRAINT uq_dispute_case_tenant_idem UNIQUE (tenant_id, idempotency_key);
