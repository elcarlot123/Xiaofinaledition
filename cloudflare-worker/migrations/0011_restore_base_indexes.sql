-- Base schema indexes that are missing from the staging database.
CREATE INDEX IF NOT EXISTS index_sessions_voucher_revoked
  ON sessions (voucher_id, revoked);

CREATE INDEX IF NOT EXISTS index_admin_challenges_expires_at
  ON admin_challenges (expires_at_utc_ms);

CREATE INDEX IF NOT EXISTS index_audit_logs_created_at
  ON audit_logs (created_at_utc_ms DESC);
