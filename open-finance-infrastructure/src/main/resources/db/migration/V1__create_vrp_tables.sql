CREATE TABLE IF NOT EXISTS vrp_consents (
    consent_id VARCHAR(128) NOT NULL PRIMARY KEY,
    tpp_id VARCHAR(128) NOT NULL,
    psu_id VARCHAR(128) NOT NULL,
    max_amount NUMERIC(19, 4) NOT NULL,
    currency VARCHAR(8) NOT NULL,
    status VARCHAR(32) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked_at TIMESTAMP WITH TIME ZONE,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS vrp_payments (
    payment_id VARCHAR(128) NOT NULL PRIMARY KEY,
    consent_id VARCHAR(128) NOT NULL,
    tpp_id VARCHAR(128) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    amount NUMERIC(19, 4) NOT NULL,
    currency VARCHAR(8) NOT NULL,
    period_key VARCHAR(16) NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_vrp_payment_tpp_idem UNIQUE (tpp_id, idempotency_key),
    CONSTRAINT fk_vrp_payment_consent FOREIGN KEY (consent_id) REFERENCES vrp_consents(consent_id)
);

CREATE INDEX IF NOT EXISTS idx_vrp_payments_consent_period
    ON vrp_payments(consent_id, period_key, status);

CREATE TABLE IF NOT EXISTS vrp_idempotency (
    record_id VARCHAR(300) NOT NULL PRIMARY KEY,
    idempotency_key VARCHAR(128) NOT NULL,
    tpp_id VARCHAR(128) NOT NULL,
    request_hash VARCHAR(256) NOT NULL,
    payment_id VARCHAR(128) NOT NULL,
    status VARCHAR(32) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_vrp_idem_tpp_key UNIQUE (tpp_id, idempotency_key)
);

CREATE INDEX IF NOT EXISTS idx_vrp_idem_expires_at
    ON vrp_idempotency(expires_at);

CREATE TABLE IF NOT EXISTS vrp_outbox_events (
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

CREATE INDEX IF NOT EXISTS idx_vrp_outbox_status_occurred
    ON vrp_outbox_events(status, occurred_at);
