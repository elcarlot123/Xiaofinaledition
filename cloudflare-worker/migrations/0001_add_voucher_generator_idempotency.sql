
-- Apply to the existing xiaoapipro D1 database after confirming its current schema.
ALTER TABLE vouchers ADD COLUMN package_id TEXT;

CREATE TABLE IF NOT EXISTS voucher_idempotency (
    idempotency_key TEXT PRIMARY KEY,
    request_hash TEXT NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('completed', 'purged')),
    voucher_id TEXT NOT NULL,
    voucher_hint TEXT NOT NULL,
    package_id TEXT NOT NULL,
    response_status INTEGER NOT NULL,
    encrypted_response TEXT,
    created_at_utc_ms INTEGER NOT NULL,
    ciphertext_expires_at_utc_ms INTEGER NOT NULL,
    ciphertext_purged_at_utc_ms INTEGER
);

CREATE INDEX IF NOT EXISTS index_voucher_idempotency_expiry
    ON voucher_idempotency (ciphertext_expires_at_utc_ms);

-- Atomic activation attempt counters use irreversible hashed user/IP keys only.
CREATE TABLE IF NOT EXISTS activation_rate_limits (
    key_hash TEXT PRIMARY KEY,
    window_started_at_utc_ms INTEGER NOT NULL,
    attempt_count INTEGER NOT NULL,
    updated_at_utc_ms INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS index_activation_rate_limits_updated
    ON activation_rate_limits (updated_at_utc_ms);
