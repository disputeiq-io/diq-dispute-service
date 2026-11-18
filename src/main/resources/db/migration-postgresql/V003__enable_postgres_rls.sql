ALTER TABLE dispute_case ENABLE ROW LEVEL SECURITY;
ALTER TABLE dispute_case FORCE ROW LEVEL SECURITY;

CREATE POLICY dispute_case_tenant_isolation ON dispute_case
    USING (tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (tenant_id = current_setting('app.tenant_id', true)::uuid);
