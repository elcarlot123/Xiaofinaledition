-- 肖 Api Pro Control Plane Schema (Cloudflare D1 SQLite)

CREATE TABLE IF NOT EXISTS vouchers (
    id TEXT PRIMARY KEY,
    username TEXT NOT NULL,
    voucher_hash TEXT NOT NULL UNIQUE,
    bound_device_hash TEXT,
    device_fingerprint_short TEXT,
    expires_at_utc_ms INTEGER NOT NULL,
    is_banned INTEGER NOT NULL DEFAULT 0,
    created_at_utc_ms INTEGER NOT NULL,
    activated_at_utc_ms INTEGER,
    package_id TEXT
);

CREATE TABLE IF NOT EXISTS sessions (
    session_hash TEXT PRIMARY KEY,
    voucher_id TEXT NOT NULL,
    device_hash TEXT NOT NULL,
    expires_at_utc_ms INTEGER NOT NULL,
    revoked INTEGER NOT NULL DEFAULT 0,
    created_at_utc_ms INTEGER NOT NULL,
    FOREIGN KEY (voucher_id) REFERENCES vouchers(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS admin_sessions (
    token_hash TEXT PRIMARY KEY,
    expires_at_utc_ms INTEGER NOT NULL,
    revoked INTEGER NOT NULL DEFAULT 0,
    created_at_utc_ms INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS voucher_packages (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    duration_days INTEGER NOT NULL,
    price_idr INTEGER NOT NULL,
    currency TEXT NOT NULL DEFAULT 'IDR',
    quota_note TEXT NOT NULL DEFAULT '',
    is_active INTEGER NOT NULL DEFAULT 1,
    sort_order INTEGER NOT NULL DEFAULT 0,
    updated_at_utc_ms INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS index_voucher_packages_is_active_sort_order
    ON voucher_packages (is_active, sort_order);

CREATE TABLE IF NOT EXISTS migration_codes (
    code_hash TEXT PRIMARY KEY,
    voucher_id TEXT NOT NULL,
    used INTEGER NOT NULL DEFAULT 0,
    expires_at_utc_ms INTEGER NOT NULL,
    created_at_utc_ms INTEGER NOT NULL,
    FOREIGN KEY (voucher_id) REFERENCES vouchers(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS used_nonces (
    nonce TEXT PRIMARY KEY,
    expires_at_utc_ms INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS admin_challenges (
    challenge_hex TEXT PRIMARY KEY,
    nonce TEXT NOT NULL,
    expires_at_utc_ms INTEGER NOT NULL,
    consumed INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS admin_quota (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    successful_logins_used INTEGER NOT NULL DEFAULT 0,
    max_logins INTEGER NOT NULL DEFAULT 50,
    updated_at_utc_ms INTEGER NOT NULL
);

INSERT OR IGNORE INTO admin_quota (id, successful_logins_used, max_logins, updated_at_utc_ms)
VALUES (1, 0, 50, 0);

CREATE TABLE IF NOT EXISTS audit_logs (
    id TEXT PRIMARY KEY,
    event_type TEXT NOT NULL,
    actor_fingerprint TEXT NOT NULL,
    detail TEXT NOT NULL,
    created_at_utc_ms INTEGER NOT NULL
);

-- Idempotency tombstones are retained indefinitely; only the encrypted response is purged.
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

-- Hashed keys only; counters are incremented with atomic UPSERT statements.
CREATE TABLE IF NOT EXISTS activation_rate_limits (
    key_hash TEXT PRIMARY KEY,
    window_started_at_utc_ms INTEGER NOT NULL,
    attempt_count INTEGER NOT NULL,
    updated_at_utc_ms INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS index_activation_rate_limits_updated
    ON activation_rate_limits (updated_at_utc_ms);
