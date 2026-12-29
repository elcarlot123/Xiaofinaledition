-- JOB 2: additive multi-tenant foundation.
-- Apply only to a non-production D1 database after taking a backup and confirming the baseline.
CREATE TABLE IF NOT EXISTS tenants (
  tenant_id TEXT PRIMARY KEY,
  slug TEXT NOT NULL UNIQUE,
  display_name TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active','suspended','disabled')),
  created_at_utc_ms INTEGER NOT NULL,
  updated_at_utc_ms INTEGER NOT NULL
);

INSERT OR IGNORE INTO tenants (tenant_id, slug, display_name, status, created_at_utc_ms, updated_at_utc_ms)
VALUES ('seller_001', 'xiao-official', 'Xiao Official', 'active', 0, 0);

ALTER TABLE vouchers ADD COLUMN tenant_id TEXT;
ALTER TABLE sessions ADD COLUMN tenant_id TEXT;
ALTER TABLE voucher_packages ADD COLUMN tenant_id TEXT;
ALTER TABLE migration_codes ADD COLUMN tenant_id TEXT;
ALTER TABLE voucher_idempotency ADD COLUMN tenant_id TEXT;
ALTER TABLE audit_logs ADD COLUMN tenant_id TEXT;
ALTER TABLE admin_sessions ADD COLUMN admin_id TEXT;
ALTER TABLE admin_sessions ADD COLUMN tenant_id TEXT;

UPDATE vouchers SET tenant_id = 'seller_001' WHERE tenant_id IS NULL;
UPDATE sessions SET tenant_id = 'seller_001' WHERE tenant_id IS NULL;
UPDATE voucher_packages SET tenant_id = 'seller_001' WHERE tenant_id IS NULL;
UPDATE migration_codes SET tenant_id = 'seller_001' WHERE tenant_id IS NULL;
UPDATE voucher_idempotency SET tenant_id = 'seller_001' WHERE tenant_id IS NULL;
UPDATE audit_logs SET tenant_id = 'seller_001' WHERE tenant_id IS NULL;

CREATE INDEX IF NOT EXISTS idx_vouchers_tenant_expiry ON vouchers(tenant_id, expires_at_utc_ms);
CREATE UNIQUE INDEX IF NOT EXISTS uq_vouchers_tenant_hash ON vouchers(tenant_id, voucher_hash);
CREATE UNIQUE INDEX IF NOT EXISTS uq_vouchers_tenant_id ON vouchers(tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_sessions_tenant_voucher ON sessions(tenant_id, voucher_id);
CREATE UNIQUE INDEX IF NOT EXISTS uq_sessions_tenant_hash ON sessions(tenant_id, session_hash);
CREATE INDEX IF NOT EXISTS idx_packages_tenant_active_sort ON voucher_packages(tenant_id, is_active, sort_order);
CREATE UNIQUE INDEX IF NOT EXISTS uq_packages_tenant_id ON voucher_packages(tenant_id, id);
CREATE UNIQUE INDEX IF NOT EXISTS uq_voucher_idempotency_tenant_key ON voucher_idempotency(tenant_id, idempotency_key);
CREATE INDEX IF NOT EXISTS idx_audit_logs_tenant_created ON audit_logs(tenant_id, created_at_utc_ms);

CREATE TABLE IF NOT EXISTS admin_identities (
  admin_id TEXT PRIMARY KEY,
  username TEXT NOT NULL UNIQUE,
  status TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled')),
  created_at_utc_ms INTEGER NOT NULL,
  updated_at_utc_ms INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS tenant_admins (
  tenant_id TEXT NOT NULL,
  admin_id TEXT NOT NULL,
  role TEXT NOT NULL CHECK (role IN ('owner','admin','operator','viewer')),
  status TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active','revoked')),
  created_at_utc_ms INTEGER NOT NULL,
  PRIMARY KEY (tenant_id, admin_id),
  FOREIGN KEY (tenant_id) REFERENCES tenants(tenant_id) ON DELETE CASCADE,
  FOREIGN KEY (admin_id) REFERENCES admin_identities(admin_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS tenant_admin_credentials (
  tenant_id TEXT NOT NULL,
  admin_id TEXT NOT NULL,
  credential_ciphertext TEXT NOT NULL,
  credential_nonce TEXT NOT NULL,
  credential_tag TEXT NOT NULL,
  key_version INTEGER NOT NULL DEFAULT 1,
  updated_at_utc_ms INTEGER NOT NULL,
  PRIMARY KEY (tenant_id, admin_id),
  FOREIGN KEY (tenant_id, admin_id) REFERENCES tenant_admins(tenant_id, admin_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS tenant_admin_challenges (
  challenge_id TEXT PRIMARY KEY,
  challenge_hex TEXT NOT NULL UNIQUE,
  nonce TEXT NOT NULL,
  tenant_id TEXT NOT NULL,
  admin_id TEXT NOT NULL,
  expires_at_utc_ms INTEGER NOT NULL,
  consumed INTEGER NOT NULL DEFAULT 0 CHECK (consumed IN (0,1)),
  created_at_utc_ms INTEGER NOT NULL,
  FOREIGN KEY (tenant_id, admin_id) REFERENCES tenant_admins(tenant_id, admin_id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_tenant_admin_challenges_expiry ON tenant_admin_challenges(expires_at_utc_ms);

CREATE TABLE IF NOT EXISTS tenant_providers (
  provider_id TEXT NOT NULL,
  tenant_id TEXT NOT NULL,
  provider_name TEXT NOT NULL,
  base_url TEXT NOT NULL,
  token_ciphertext TEXT NOT NULL,
  token_nonce TEXT NOT NULL,
  token_tag TEXT NOT NULL,
  key_version INTEGER NOT NULL DEFAULT 1,
  metadata_json TEXT NOT NULL DEFAULT '{}',
  status TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled')),
  created_at_utc_ms INTEGER NOT NULL,
  updated_at_utc_ms INTEGER NOT NULL,
  PRIMARY KEY (tenant_id, provider_id),
  FOREIGN KEY (tenant_id) REFERENCES tenants(tenant_id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_tenant_providers_status ON tenant_providers(tenant_id, status);

CREATE TABLE IF NOT EXISTS tenant_models (
  tenant_id TEXT NOT NULL,
  public_model_id TEXT NOT NULL,
  provider_id TEXT NOT NULL,
  upstream_model_id TEXT NOT NULL,
  display_name TEXT NOT NULL,
  is_default INTEGER NOT NULL DEFAULT 0 CHECK (is_default IN (0,1)),
  is_active INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0,1)),
  sort_order INTEGER NOT NULL DEFAULT 0,
  created_at_utc_ms INTEGER NOT NULL,
  updated_at_utc_ms INTEGER NOT NULL,
  PRIMARY KEY (tenant_id, public_model_id),
  FOREIGN KEY (tenant_id, provider_id) REFERENCES tenant_providers(tenant_id, provider_id) ON DELETE RESTRICT
);
CREATE INDEX IF NOT EXISTS idx_tenant_models_active ON tenant_models(tenant_id, is_active, sort_order);

CREATE INDEX IF NOT EXISTS idx_admin_sessions_tenant_admin ON admin_sessions(tenant_id, admin_id, revoked, expires_at_utc_ms);

-- SQLite cannot add composite foreign keys to existing tables. These triggers enforce tenant ownership
-- for legacy tables while preserving their original primary keys and data.
CREATE TRIGGER IF NOT EXISTS trg_vouchers_package_tenant_insert
BEFORE INSERT ON vouchers
WHEN NEW.package_id IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM voucher_packages p WHERE p.tenant_id = NEW.tenant_id AND p.id = NEW.package_id
)
BEGIN SELECT RAISE(ABORT, 'voucher package tenant mismatch'); END;

CREATE TRIGGER IF NOT EXISTS trg_vouchers_package_tenant_update
BEFORE UPDATE OF tenant_id, package_id ON vouchers
WHEN NEW.package_id IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM voucher_packages p WHERE p.tenant_id = NEW.tenant_id AND p.id = NEW.package_id
)
BEGIN SELECT RAISE(ABORT, 'voucher package tenant mismatch'); END;

CREATE TRIGGER IF NOT EXISTS trg_sessions_voucher_tenant_insert
BEFORE INSERT ON sessions
WHEN NOT EXISTS (SELECT 1 FROM vouchers v WHERE v.tenant_id = NEW.tenant_id AND v.id = NEW.voucher_id)
BEGIN SELECT RAISE(ABORT, 'session voucher tenant mismatch'); END;

CREATE TRIGGER IF NOT EXISTS trg_sessions_voucher_tenant_update
BEFORE UPDATE OF tenant_id, voucher_id ON sessions
WHEN NOT EXISTS (SELECT 1 FROM vouchers v WHERE v.tenant_id = NEW.tenant_id AND v.id = NEW.voucher_id)
BEGIN SELECT RAISE(ABORT, 'session voucher tenant mismatch'); END;

CREATE TRIGGER IF NOT EXISTS trg_idempotency_package_tenant_insert
BEFORE INSERT ON voucher_idempotency
WHEN NOT EXISTS (SELECT 1 FROM voucher_packages p WHERE p.tenant_id = NEW.tenant_id AND p.id = NEW.package_id)
BEGIN SELECT RAISE(ABORT, 'idempotency package tenant mismatch'); END;

CREATE TRIGGER IF NOT EXISTS trg_migration_code_voucher_tenant_insert
BEFORE INSERT ON migration_codes
WHEN NOT EXISTS (SELECT 1 FROM vouchers v WHERE v.tenant_id = NEW.tenant_id AND v.id = NEW.voucher_id)
BEGIN SELECT RAISE(ABORT, 'migration voucher tenant mismatch'); END;

CREATE TRIGGER IF NOT EXISTS trg_voucher_tenant_required
BEFORE INSERT ON vouchers WHEN NEW.tenant_id IS NULL
BEGIN SELECT RAISE(ABORT, 'voucher tenant_id required'); END;
CREATE TRIGGER IF NOT EXISTS trg_session_tenant_required
BEFORE INSERT ON sessions WHEN NEW.tenant_id IS NULL
BEGIN SELECT RAISE(ABORT, 'session tenant_id required'); END;
CREATE TRIGGER IF NOT EXISTS trg_package_tenant_required
BEFORE INSERT ON voucher_packages WHEN NEW.tenant_id IS NULL
BEGIN SELECT RAISE(ABORT, 'package tenant_id required'); END;

CREATE TRIGGER IF NOT EXISTS trg_vouchers_tenant_exists
BEFORE INSERT ON vouchers
WHEN NOT EXISTS (SELECT 1 FROM tenants t WHERE t.tenant_id = NEW.tenant_id)
BEGIN SELECT RAISE(ABORT, 'unknown voucher tenant'); END;
CREATE TRIGGER IF NOT EXISTS trg_sessions_tenant_exists
BEFORE INSERT ON sessions
WHEN NOT EXISTS (SELECT 1 FROM tenants t WHERE t.tenant_id = NEW.tenant_id)
BEGIN SELECT RAISE(ABORT, 'unknown session tenant'); END;
CREATE TRIGGER IF NOT EXISTS trg_packages_tenant_exists
BEFORE INSERT ON voucher_packages
WHEN NOT EXISTS (SELECT 1 FROM tenants t WHERE t.tenant_id = NEW.tenant_id)
BEGIN SELECT RAISE(ABORT, 'unknown package tenant'); END;
CREATE TRIGGER IF NOT EXISTS trg_migration_codes_tenant_exists
BEFORE INSERT ON migration_codes
WHEN NOT EXISTS (SELECT 1 FROM tenants t WHERE t.tenant_id = NEW.tenant_id)
BEGIN SELECT RAISE(ABORT, 'unknown migration-code tenant'); END;
CREATE TRIGGER IF NOT EXISTS trg_idempotency_tenant_exists
BEFORE INSERT ON voucher_idempotency
WHEN NOT EXISTS (SELECT 1 FROM tenants t WHERE t.tenant_id = NEW.tenant_id)
BEGIN SELECT RAISE(ABORT, 'unknown idempotency tenant'); END;
