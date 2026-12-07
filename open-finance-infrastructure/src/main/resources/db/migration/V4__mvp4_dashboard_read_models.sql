ALTER TABLE vrp_consents ADD COLUMN IF NOT EXISTS per_payment_cap_amount NUMERIC(19, 4);
ALTER TABLE vrp_consents ADD COLUMN IF NOT EXISTS monthly_cap_amount NUMERIC(19, 4);

ALTER TABLE vrp_payments ADD COLUMN IF NOT EXISTS latency_ms BIGINT;

CREATE INDEX IF NOT EXISTS idx_vrp_consents_psu_status ON vrp_consents(psu_id, status);
CREATE INDEX IF NOT EXISTS idx_ais_consents_psu_status ON ais_consents(psu_id, status);
CREATE INDEX IF NOT EXISTS idx_ds_consents_psu_status ON ds_consents(psu_id, status);
