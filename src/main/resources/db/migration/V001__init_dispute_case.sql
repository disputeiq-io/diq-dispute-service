CREATE TABLE IF NOT EXISTS dispute_case (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    external_reference VARCHAR(64) NOT NULL,
    card_network VARCHAR(32) NOT NULL,
    reason_code VARCHAR(32) NOT NULL,
    amount_cents BIGINT NOT NULL,
    currency VARCHAR(3) NOT NULL,
    merchant_name VARCHAR(128) NOT NULL,
    cardholder_claim TEXT NOT NULL,
    state VARCHAR(32) NOT NULL,
    response_deadline TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_dispute_case_tenant_ext_ref UNIQUE (tenant_id, external_reference)
);

CREATE INDEX IF NOT EXISTS idx_dispute_case_tenant_created
    ON dispute_case (tenant_id, created_at DESC);
