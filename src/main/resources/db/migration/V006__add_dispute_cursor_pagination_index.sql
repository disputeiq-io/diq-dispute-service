CREATE INDEX IF NOT EXISTS idx_dispute_case_tenant_state_cursor
    ON dispute_case (tenant_id, state, created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_dispute_case_tenant_cursor
    ON dispute_case (tenant_id, created_at DESC, id DESC);
