-- V2__create_ais_consent_tables.sql
-- AIS Consent lifecycle, tenant-scoped account read model, idempotency, and transactional outbox.

CREATE TABLE IF NOT EXISTS ais_consents (
    consent_id VARCHAR(128) NOT NULL PRIMARY KEY,
    tpp_id VARCHAR(128) NOT NULL,
    psu_id VARCHAR(128) NOT NULL,
    permissions TEXT NOT NULL,
    account_scope VARCHAR(32) NOT NULL DEFAULT 'ALL',
    status VARCHAR(32) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    authorised_at TIMESTAMP WITH TIME ZONE,
    rejected_at TIMESTAMP WITH TIME ZONE,
    rejection_reason VARCHAR(512),
    revoked_at TIMESTAMP WITH TIME ZONE,
    revocation_reason VARCHAR(512),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_ais_consents_status CHECK (
        status IN ('AWAITING_AUTHORISATION', 'AUTHORISED', 'REJECTED', 'REVOKED', 'EXPIRED')
    ),
    CONSTRAINT chk_ais_consents_account_scope CHECK (
        account_scope IN ('ALL', 'SELECTED')
    )
);

CREATE INDEX IF NOT EXISTS idx_ais_consents_tpp_psu_status
    ON ais_consents(tpp_id, psu_id, status);

CREATE INDEX IF NOT EXISTS idx_ais_consents_status_expires
    ON ais_consents(status, expires_at);

CREATE TABLE IF NOT EXISTS ais_accounts (
    account_id VARCHAR(128) NOT NULL PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    psu_id VARCHAR(128) NOT NULL,
    scheme_name VARCHAR(64) NOT NULL,
    identification VARCHAR(128) NOT NULL,
    account_name VARCHAR(140) NOT NULL,
    account_type VARCHAR(32) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_ais_accounts_status CHECK (status IN ('ACTIVE', 'SUSPENDED', 'CLOSED'))
);

CREATE INDEX IF NOT EXISTS idx_ais_accounts_tenant_psu
    ON ais_accounts(tenant_id, psu_id, status);

CREATE TABLE IF NOT EXISTS ais_consent_accounts (
    consent_id VARCHAR(128) NOT NULL,
    account_id VARCHAR(128) NOT NULL,
    PRIMARY KEY (consent_id, account_id),
    CONSTRAINT fk_ais_ca_consent FOREIGN KEY (consent_id) REFERENCES ais_consents(consent_id) ON DELETE CASCADE,
    CONSTRAINT fk_ais_ca_account FOREIGN KEY (account_id) REFERENCES ais_accounts(account_id) ON DELETE RESTRICT
);

CREATE TABLE IF NOT EXISTS ais_balances (
    balance_id VARCHAR(128) NOT NULL PRIMARY KEY,
    account_id VARCHAR(128) NOT NULL,
    tenant_id VARCHAR(128) NOT NULL,
    balance_type VARCHAR(32) NOT NULL,
    amount NUMERIC(19, 4) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    credit_debit_indicator VARCHAR(16) NOT NULL,
    reported_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_ais_balance_account_type UNIQUE (account_id, balance_type),
    CONSTRAINT fk_ais_balances_account FOREIGN KEY (account_id) REFERENCES ais_accounts(account_id) ON DELETE RESTRICT,
    CONSTRAINT chk_ais_balances_cdi CHECK (credit_debit_indicator IN ('Credit', 'Debit'))
);

CREATE INDEX IF NOT EXISTS idx_ais_balances_tenant_account
    ON ais_balances(tenant_id, account_id);

CREATE TABLE IF NOT EXISTS ais_transactions (
    transaction_id VARCHAR(128) NOT NULL PRIMARY KEY,
    account_id VARCHAR(128) NOT NULL,
    tenant_id VARCHAR(128) NOT NULL,
    amount NUMERIC(19, 4) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    credit_debit_indicator VARCHAR(16) NOT NULL,
    status VARCHAR(32) NOT NULL,
    booking_date_time TIMESTAMP WITH TIME ZONE NOT NULL,
    value_date_time TIMESTAMP WITH TIME ZONE,
    merchant_name VARCHAR(140),
    merchant_category_code VARCHAR(16),
    remittance_unstructured VARCHAR(512),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_ais_tx_account FOREIGN KEY (account_id) REFERENCES ais_accounts(account_id) ON DELETE RESTRICT,
    CONSTRAINT chk_ais_tx_cdi CHECK (credit_debit_indicator IN ('Credit', 'Debit'))
);

CREATE INDEX IF NOT EXISTS idx_ais_tx_account_booking
    ON ais_transactions(account_id, booking_date_time DESC);

CREATE INDEX IF NOT EXISTS idx_ais_tx_tenant_account
    ON ais_transactions(tenant_id, account_id);

CREATE TABLE IF NOT EXISTS ais_idempotency (
    record_id VARCHAR(360) NOT NULL PRIMARY KEY,
    idempotency_key VARCHAR(128) NOT NULL,
    tpp_id VARCHAR(128) NOT NULL,
    operation VARCHAR(64) NOT NULL,
    request_hash VARCHAR(256) NOT NULL,
    resource_id VARCHAR(128) NOT NULL,
    status VARCHAR(32) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_ais_idem_tpp_op_key UNIQUE (tpp_id, operation, idempotency_key)
);

CREATE INDEX IF NOT EXISTS idx_ais_idem_expires_at
    ON ais_idempotency(expires_at);

CREATE TABLE IF NOT EXISTS ais_outbox_events (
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
    retry_count INTEGER NOT NULL DEFAULT 0,
    last_error VARCHAR(512)
);

CREATE INDEX IF NOT EXISTS idx_ais_outbox_status_occurred
    ON ais_outbox_events(status, occurred_at);

INSERT INTO ais_accounts (account_id, tenant_id, psu_id, scheme_name, identification, account_name, account_type, currency, status)
SELECT 'ACC-1', 'lfi-demo', 'cust-001', 'IBAN', 'AE070331234567890123456', 'Primary Current Account', 'CURRENT', 'AED', 'ACTIVE'
WHERE NOT EXISTS (SELECT 1 FROM ais_accounts WHERE account_id = 'ACC-1');

INSERT INTO ais_accounts (account_id, tenant_id, psu_id, scheme_name, identification, account_name, account_type, currency, status)
SELECT 'ACC-2', 'lfi-demo', 'cust-001', 'IBAN', 'AE210331234567890654321', 'Savings Reserve Account', 'SAVINGS', 'AED', 'ACTIVE'
WHERE NOT EXISTS (SELECT 1 FROM ais_accounts WHERE account_id = 'ACC-2');

INSERT INTO ais_balances (balance_id, account_id, tenant_id, balance_type, amount, currency, credit_debit_indicator, reported_at)
SELECT 'BAL-ACC-1-AVAIL', 'ACC-1', 'lfi-demo', 'InterimAvailable', 12500.0000, 'AED', 'Credit', TIMESTAMP WITH TIME ZONE '2026-12-01T00:00:00Z'
WHERE NOT EXISTS (SELECT 1 FROM ais_balances WHERE balance_id = 'BAL-ACC-1-AVAIL');

INSERT INTO ais_balances (balance_id, account_id, tenant_id, balance_type, amount, currency, credit_debit_indicator, reported_at)
SELECT 'BAL-ACC-1-BOOK', 'ACC-1', 'lfi-demo', 'InterimBooked', 12750.0000, 'AED', 'Credit', TIMESTAMP WITH TIME ZONE '2026-12-01T00:00:00Z'
WHERE NOT EXISTS (SELECT 1 FROM ais_balances WHERE balance_id = 'BAL-ACC-1-BOOK');

INSERT INTO ais_balances (balance_id, account_id, tenant_id, balance_type, amount, currency, credit_debit_indicator, reported_at)
SELECT 'BAL-ACC-2-AVAIL', 'ACC-2', 'lfi-demo', 'InterimAvailable', 45000.0000, 'AED', 'Credit', TIMESTAMP WITH TIME ZONE '2026-12-01T00:00:00Z'
WHERE NOT EXISTS (SELECT 1 FROM ais_balances WHERE balance_id = 'BAL-ACC-2-AVAIL');

INSERT INTO ais_transactions (transaction_id, account_id, tenant_id, amount, currency, credit_debit_indicator, status, booking_date_time, value_date_time, merchant_name, merchant_category_code, remittance_unstructured)
SELECT 'TX-ACC-1-001', 'ACC-1', 'lfi-demo', 250.0000, 'AED', 'Debit', 'Booked', TIMESTAMP WITH TIME ZONE '2026-12-01T09:15:00Z', TIMESTAMP WITH TIME ZONE '2026-12-01T09:15:00Z', 'DEWA Utility', '4900', 'Electricity bill'
WHERE NOT EXISTS (SELECT 1 FROM ais_transactions WHERE transaction_id = 'TX-ACC-1-001');

INSERT INTO ais_transactions (transaction_id, account_id, tenant_id, amount, currency, credit_debit_indicator, status, booking_date_time, value_date_time, merchant_name, merchant_category_code, remittance_unstructured)
SELECT 'TX-ACC-1-002', 'ACC-1', 'lfi-demo', 5000.0000, 'AED', 'Credit', 'Booked', TIMESTAMP WITH TIME ZONE '2026-11-30T12:00:00Z', TIMESTAMP WITH TIME ZONE '2026-11-30T12:00:00Z', 'Employer Payroll', '8999', 'Monthly salary'
WHERE NOT EXISTS (SELECT 1 FROM ais_transactions WHERE transaction_id = 'TX-ACC-1-002');

INSERT INTO ais_transactions (transaction_id, account_id, tenant_id, amount, currency, credit_debit_indicator, status, booking_date_time, value_date_time, merchant_name, merchant_category_code, remittance_unstructured)
SELECT 'TX-ACC-2-001', 'ACC-2', 'lfi-demo', 1000.0000, 'AED', 'Credit', 'Booked', TIMESTAMP WITH TIME ZONE '2026-11-29T10:30:00Z', TIMESTAMP WITH TIME ZONE '2026-11-29T10:30:00Z', 'Internal Sweep', '6012', 'Monthly savings'
WHERE NOT EXISTS (SELECT 1 FROM ais_transactions WHERE transaction_id = 'TX-ACC-2-001');
