-- 肖 Api Pro Control Plane Base Schema (v1, Cloudflare D1 SQLite)
-- Catatan: Tabel dan kolom multi-tenant (v2) dikelola terpisah di cloudflare-worker/migrations/*.sql
-- agar tidak bentrok (duplicate column name) saat migrasi dijalankan di atas schema dasar ini.

CREATE TABLE IF NOT EXISTS vouchers (
    id TEXT PRIMARY KEY,
    username TEXT NOT NULL,
    voucher_hash TEXT NOT NULL UNIQUE,
    bound_device_hash TEXT,
    device_fingerprint_short TEXT,
    expires_at_utc_ms INTEGER NOT NULL,
    is_banned INTEGER NOT NULL DEFAULT 0 CHECK (is_banned IN (0, 1)),
    created_at_utc_ms INTEGER NOT NULL,
    activated_at_utc_ms INTEGER,
    package_id TEXT
);

CREATE INDEX IF NOT EXISTS index_vouchers_username_created
    ON vouchers (username, created_at_utc_ms DESC);

CREATE INDEX IF NOT EXISTS index_vouchers_expires_banned
    ON vouchers (is_banned, expires_at_utc_ms);

CREATE INDEX IF NOT EXISTS index_vouchers_package_id
    ON vouchers (package_id);

CREATE TABLE IF NOT EXISTS sessions (
    session_hash TEXT PRIMARY KEY,
    voucher_id TEXT NOT NULL,
    device_hash TEXT NOT NULL,
    expires_at_utc_ms INTEGER NOT NULL,
    revoked INTEGER NOT NULL DEFAULT 0 CHECK (revoked IN (0, 1)),
    created_at_utc_ms INTEGER NOT NULL,
    FOREIGN KEY (voucher_id) REFERENCES vouchers(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS index_sessions_voucher_revoked
    ON sessions (voucher_id, revoked);

CREATE INDEX IF NOT EXISTS index_sessions_expires_at
    ON sessions (expires_at_utc_ms);

CREATE TABLE IF NOT EXISTS admin_sessions (
    token_hash TEXT PRIMARY KEY,
    expires_at_utc_ms INTEGER NOT NULL,
    revoked INTEGER NOT NULL DEFAULT 0 CHECK (revoked IN (0, 1)),
    created_at_utc_ms INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS index_admin_sessions_expires_revoked
    ON admin_sessions (revoked, expires_at_utc_ms);

CREATE TABLE IF NOT EXISTS voucher_packages (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    duration_days INTEGER NOT NULL CHECK (duration_days BETWEEN 1 AND 3650),
    price_idr INTEGER NOT NULL CHECK (price_idr > 0),
    currency TEXT NOT NULL DEFAULT 'IDR' CHECK (currency IN ('IDR', 'USD')),
    quota_note TEXT NOT NULL DEFAULT '',
    is_active INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
    sort_order INTEGER NOT NULL DEFAULT 0,
    updated_at_utc_ms INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS index_voucher_packages_is_active_sort_order
    ON voucher_packages (is_active, sort_order);

CREATE TABLE IF NOT EXISTS migration_codes (
    code_hash TEXT PRIMARY KEY,
    voucher_id TEXT NOT NULL,
    used INTEGER NOT NULL DEFAULT 0 CHECK (used IN (0, 1)),
    expires_at_utc_ms INTEGER NOT NULL,
    created_at_utc_ms INTEGER NOT NULL,
    FOREIGN KEY (voucher_id) REFERENCES vouchers(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS index_migration_codes_voucher_used
    ON migration_codes (voucher_id, used);

CREATE INDEX IF NOT EXISTS index_migration_codes_expires_at
    ON migration_codes (expires_at_utc_ms);

CREATE TABLE IF NOT EXISTS used_nonces (
    nonce TEXT PRIMARY KEY,
    expires_at_utc_ms INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS index_used_nonces_expires_at
    ON used_nonces (expires_at_utc_ms);

CREATE TABLE IF NOT EXISTS admin_challenges (
    challenge_hex TEXT PRIMARY KEY,
    nonce TEXT NOT NULL,
    expires_at_utc_ms INTEGER NOT NULL,
    consumed INTEGER NOT NULL DEFAULT 0 CHECK (consumed IN (0, 1))
);

CREATE INDEX IF NOT EXISTS index_admin_challenges_expires_at
    ON admin_challenges (expires_at_utc_ms);

CREATE TABLE IF NOT EXISTS audit_logs (
    id TEXT PRIMARY KEY,
    event_type TEXT NOT NULL,
    actor_fingerprint TEXT NOT NULL,
    detail TEXT NOT NULL,
    created_at_utc_ms INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS index_audit_logs_created_at
    ON audit_logs (created_at_utc_ms DESC);

-- Idempotency tombstones are retained indefinitely; only the encrypted response is purged.
CREATE TABLE IF NOT EXISTS voucher_idempotency (
    idempotency_key TEXT PRIMARY KEY,
    request_hash TEXT NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('completed', 'purged')),
    voucher_id TEXT NOT NULL,
    voucher_hint TEXT NOT NULL,
    package_id TEXT NOT NULL,
    response_status INTEGER NOT NULL CHECK (response_status BETWEEN 100 AND 599),
    encrypted_response TEXT,
    created_at_utc_ms INTEGER NOT NULL,
    ciphertext_expires_at_utc_ms INTEGER NOT NULL,
    ciphertext_purged_at_utc_ms INTEGER,
    CHECK (status <> 'purged' OR encrypted_response IS NULL)
);

CREATE INDEX IF NOT EXISTS index_voucher_idempotency_expiry
    ON voucher_idempotency (ciphertext_expires_at_utc_ms);

CREATE INDEX IF NOT EXISTS index_voucher_idempotency_status_expiry
    ON voucher_idempotency (status, ciphertext_expires_at_utc_ms);

CREATE INDEX IF NOT EXISTS index_voucher_idempotency_voucher_id
    ON voucher_idempotency (voucher_id);

-- Hashed keys only; counters are incremented with atomic UPSERT statements.
CREATE TABLE IF NOT EXISTS activation_rate_limits (
    key_hash TEXT PRIMARY KEY,
    window_started_at_utc_ms INTEGER NOT NULL,
    attempt_count INTEGER NOT NULL CHECK (attempt_count >= 1),
    updated_at_utc_ms INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS index_activation_rate_limits_updated
    ON activation_rate_limits (updated_at_utc_ms);
