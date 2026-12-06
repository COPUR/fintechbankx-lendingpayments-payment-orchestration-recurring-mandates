-- V3__mvp3_cop_and_defined_schedule.sql
-- OPF MVP-3: Confirmation of Payee columns + HITL audit table + Defined-Schedule tables.

ALTER TABLE vrp_payments ADD COLUMN IF NOT EXISTS payee_name VARCHAR(140);
ALTER TABLE vrp_payments ADD COLUMN IF NOT EXISTS payee_iban VARCHAR(64);
ALTER TABLE vrp_payments ADD COLUMN IF NOT EXISTS cop_result VARCHAR(16);
ALTER TABLE vrp_payments ADD COLUMN IF NOT EXISTS cop_check_id VARCHAR(128);
ALTER TABLE vrp_payments ADD COLUMN IF NOT EXISTS hitl_action VARCHAR(32);

CREATE TABLE IF NOT EXISTS vrp_cop_audit (
    audit_id VARCHAR(128) NOT NULL PRIMARY KEY,
    consent_id VARCHAR(128) NOT NULL,
    tpp_id VARCHAR(128) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    payee_name VARCHAR(140) NOT NULL,
    payee_iban VARCHAR(64) NOT NULL,
    cop_result VARCHAR(16) NOT NULL,
    cop_check_id VARCHAR(128) NOT NULL,
    hitl_action VARCHAR(32) NOT NULL,
    http_status INTEGER NOT NULL,
    outcome VARCHAR(64) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_vrp_cop_audit_tpp_idem UNIQUE (tpp_id, idempotency_key),
    CONSTRAINT fk_vrp_cop_audit_consent FOREIGN KEY (consent_id) REFERENCES vrp_consents(consent_id)
);

CREATE INDEX IF NOT EXISTS idx_vrp_cop_audit_consent_created
    ON vrp_cop_audit(consent_id, created_at DESC);

CREATE TABLE IF NOT EXISTS ds_consents (
    consent_id VARCHAR(128) NOT NULL PRIMARY KEY,
    tpp_id VARCHAR(128) NOT NULL,
    psu_id VARCHAR(128) NOT NULL,
    mandate_id VARCHAR(128),
    status VARCHAR(40) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    max_payment_amount_minor_units BIGINT NOT NULL,
    max_total_amount_minor_units BIGINT NOT NULL,
    max_payment_count INTEGER NOT NULL,
    execution_window_days_before INTEGER NOT NULL,
    execution_window_days_after INTEGER NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    authorised_at TIMESTAMP WITH TIME ZONE,
    revoked_at TIMESTAMP WITH TIME ZONE,
    revocation_reason VARCHAR(256),
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS ds_consent_creditors (
    id VARCHAR(192) NOT NULL PRIMARY KEY,
    consent_id VARCHAR(128) NOT NULL,
    creditor_id VARCHAR(64) NOT NULL,
    scheme_name VARCHAR(64) NOT NULL,
    identification VARCHAR(128) NOT NULL,
    name VARCHAR(140) NOT NULL,
    CONSTRAINT fk_ds_creditors_consent FOREIGN KEY (consent_id) REFERENCES ds_consents(consent_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS ds_locked_instalments (
    instalment_id VARCHAR(128) NOT NULL PRIMARY KEY,
    consent_id VARCHAR(128) NOT NULL,
    sequence_number INTEGER NOT NULL,
    due_date DATE NOT NULL,
    amount_minor_units BIGINT NOT NULL,
    currency VARCHAR(3) NOT NULL,
    creditor_id VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    payment_id VARCHAR(128),
    executed_at TIMESTAMP WITH TIME ZONE,
    failure_reason VARCHAR(512),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_ds_instalment_seq UNIQUE (consent_id, sequence_number),
    CONSTRAINT uk_ds_instalment_due UNIQUE (consent_id, due_date),
    CONSTRAINT fk_ds_instalments_consent FOREIGN KEY (consent_id) REFERENCES ds_consents(consent_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS ds_payments (
    payment_id VARCHAR(128) NOT NULL PRIMARY KEY,
    consent_id VARCHAR(128) NOT NULL,
    sequence_number INTEGER NOT NULL,
    tpp_id VARCHAR(128) NOT NULL,
    psu_id VARCHAR(128) NOT NULL,
    creditor_id VARCHAR(64) NOT NULL,
    amount_minor_units BIGINT NOT NULL,
    currency VARCHAR(3) NOT NULL,
    due_date DATE NOT NULL,
    status VARCHAR(32) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    interaction_id VARCHAR(128) NOT NULL,
    mandate_id VARCHAR(128),
    failure_code VARCHAR(64),
    failure_reason VARCHAR(512),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_ds_payments_consent_seq_status
    ON ds_payments(consent_id, sequence_number, status);

CREATE INDEX IF NOT EXISTS idx_ds_payments_consent_created
    ON ds_payments(consent_id, created_at ASC);

CREATE TABLE IF NOT EXISTS ds_idempotency (
    record_id VARCHAR(320) NOT NULL PRIMARY KEY,
    idempotency_key VARCHAR(128) NOT NULL,
    tpp_id VARCHAR(128) NOT NULL,
    operation VARCHAR(64) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    response_status_code INTEGER NOT NULL,
    resource_id VARCHAR(128) NOT NULL,
    response_payload_json TEXT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_ds_idem_scope UNIQUE (idempotency_key, tpp_id, operation)
);

CREATE TABLE IF NOT EXISTS ds_outbox_events (
    event_id VARCHAR(128) NOT NULL PRIMARY KEY,
    event_type VARCHAR(128) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    partition_key VARCHAR(128) NOT NULL,
    aggregate_id VARCHAR(128) NOT NULL,
    payload_json TEXT NOT NULL,
    ce_source VARCHAR(128) NOT NULL,
    traceparent VARCHAR(128) NOT NULL,
    mandate_id VARCHAR(128),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    status VARCHAR(32) NOT NULL,
    retry_count INTEGER NOT NULL,
    last_error VARCHAR(512)
);

CREATE INDEX IF NOT EXISTS idx_ds_outbox_status_occurred
    ON ds_outbox_events(status, occurred_at ASC);
