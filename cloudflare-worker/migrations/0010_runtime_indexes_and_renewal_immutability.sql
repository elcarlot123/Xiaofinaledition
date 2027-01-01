-- Additive hardening after 0009_voucher_renewal_receipts.sql.
-- Adds runtime lookup/cleanup indexes used by tenant.ts and enforces write-once
-- immutability on voucher renewal receipts. Safe for existing D1 databases.
-- Apply to a staging/non-production D1 database first after backup.

CREATE INDEX IF NOT EXISTS index_used_nonces_expires_at
  ON used_nonces (expires_at_utc_ms);

CREATE INDEX IF NOT EXISTS idx_migration_codes_tenant_voucher_used
  ON migration_codes (tenant_id, voucher_id, used);

CREATE INDEX IF NOT EXISTS index_migration_codes_expires_at
  ON migration_codes (expires_at_utc_ms);

CREATE INDEX IF NOT EXISTS idx_vouchers_tenant_created
  ON vouchers (tenant_id, created_at_utc_ms DESC);

CREATE INDEX IF NOT EXISTS idx_buyer_accounts_tenant_created
  ON buyer_accounts (tenant_id, created_at_utc_ms DESC);

CREATE INDEX IF NOT EXISTS idx_tenant_admin_challenges_tenant_admin
  ON tenant_admin_challenges (tenant_id, admin_id);

CREATE INDEX IF NOT EXISTS index_sessions_expires_at
  ON sessions (expires_at_utc_ms);

CREATE INDEX IF NOT EXISTS index_admin_sessions_expires_revoked
  ON admin_sessions (revoked, expires_at_utc_ms);

CREATE INDEX IF NOT EXISTS index_voucher_idempotency_status_expiry
  ON voucher_idempotency (status, ciphertext_expires_at_utc_ms);

CREATE INDEX IF NOT EXISTS index_voucher_idempotency_voucher_id
  ON voucher_idempotency (voucher_id);

CREATE TRIGGER IF NOT EXISTS trg_voucher_renewals_immutable
BEFORE UPDATE ON voucher_renewals
BEGIN
  SELECT RAISE(ABORT, 'voucher renewal receipt is immutable');
END;

CREATE TRIGGER IF NOT EXISTS trg_voucher_renewals_no_delete
BEFORE DELETE ON voucher_renewals
BEGIN
  SELECT RAISE(ABORT, 'voucher renewal receipt is immutable');
END;
