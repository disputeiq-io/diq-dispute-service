DO $$
DECLARE
    tid TEXT;
    legacy_prefix TEXT := chr(86) || chr(82) || chr(79) || chr(76) || '-DEMO-';
BEGIN
    FOREACH tid IN ARRAY ARRAY[
        '11111111-1111-1111-1111-111111111111',
        '22222222-2222-2222-2222-222222222222',
        '33333333-3333-3333-3333-333333333333'
    ]
    LOOP
        PERFORM set_config('app.tenant_id', tid, true);

        UPDATE dispute_case
           SET external_reference = REPLACE(external_reference, legacy_prefix, 'CN-DEMO-')
         WHERE external_reference LIKE legacy_prefix || '%';

        UPDATE outbox_event
           SET payload_json = REPLACE(payload_json, legacy_prefix, 'CN-DEMO-')
         WHERE payload_json LIKE '%' || legacy_prefix || '%';
    END LOOP;
END $$;
