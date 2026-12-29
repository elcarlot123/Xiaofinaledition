-- JOB 2 hardening: make idempotency keys tenant-local and enforce missing legacy-table relationships.
-- Existing records are copied without changing encrypted response or expiry metadata.
-- These package triggers reference voucher_idempotency and must be detached during the table rebuild.
DROP TRIGGER IF EXISTS trg_packages_id_immutable_when_referenced;
DROP TRIGGER IF EXISTS trg_packages_delete_when_referenced;
DROP INDEX IF EXISTS uq_voucher_idempotency_tenant_key;
DROP INDEX IF EXISTS index_voucher_idempotency_expiry;
DROP TABLE IF EXISTS voucher_idempotency_rebuilt;

CREATE TABLE voucher_idempotency_rebuilt (
  idempotency_key TEXT NOT NULL,
  tenant_id TEXT NOT NULL,
  request_hash TEXT NOT NULL,
  status TEXT NOT NULL CHECK (status IN ('completed','purged')),
  voucher_id TEXT NOT NULL,
  voucher_hint TEXT NOT NULL,
  package_id TEXT NOT NULL,
  response_status INTEGER NOT NULL,
  encrypted_response TEXT,
  created_at_utc_ms INTEGER NOT NULL,
  ciphertext_expires_at_utc_ms INTEGER NOT NULL,
  ciphertext_purged_at_utc_ms INTEGER,
  PRIMARY KEY (tenant_id,idempotency_key),
  FOREIGN KEY (tenant_id) REFERENCES tenants(tenant_id) ON DELETE RESTRICT,
  FOREIGN KEY (tenant_id,voucher_id) REFERENCES vouchers(tenant_id,id) ON DELETE RESTRICT,
  FOREIGN KEY (tenant_id,package_id) REFERENCES voucher_packages(tenant_id,id) ON DELETE RESTRICT
);
INSERT INTO voucher_idempotency_rebuilt
  (idempotency_key,tenant_id,request_hash,status,voucher_id,voucher_hint,package_id,response_status,encrypted_response,created_at_utc_ms,ciphertext_expires_at_utc_ms,ciphertext_purged_at_utc_ms)
SELECT idempotency_key,tenant_id,request_hash,status,voucher_id,voucher_hint,package_id,response_status,encrypted_response,created_at_utc_ms,ciphertext_expires_at_utc_ms,ciphertext_purged_at_utc_ms
FROM voucher_idempotency;
DROP TABLE voucher_idempotency;
ALTER TABLE voucher_idempotency_rebuilt RENAME TO voucher_idempotency;
CREATE INDEX idx_voucher_idempotency_expiry ON voucher_idempotency(ciphertext_expires_at_utc_ms);

CREATE TRIGGER trg_packages_id_immutable_when_referenced
BEFORE UPDATE OF id ON voucher_packages
WHEN NEW.id IS NOT OLD.id AND (
  EXISTS(SELECT 1 FROM vouchers v WHERE v.tenant_id=OLD.tenant_id AND v.package_id=OLD.id) OR
  EXISTS(SELECT 1 FROM voucher_idempotency i WHERE i.tenant_id=OLD.tenant_id AND i.package_id=OLD.id)
)
BEGIN SELECT RAISE(ABORT,'referenced package id is immutable'); END;

CREATE TRIGGER trg_packages_delete_when_referenced
BEFORE DELETE ON voucher_packages
WHEN EXISTS(SELECT 1 FROM vouchers v WHERE v.tenant_id=OLD.tenant_id AND v.package_id=OLD.id)
  OR EXISTS(SELECT 1 FROM voucher_idempotency i WHERE i.tenant_id=OLD.tenant_id AND i.package_id=OLD.id)
BEGIN SELECT RAISE(ABORT,'referenced package cannot be deleted; deactivate it instead'); END;

CREATE TRIGGER trg_idempotency_tenant_immutable
BEFORE UPDATE OF tenant_id ON voucher_idempotency
WHEN NEW.tenant_id IS NOT OLD.tenant_id
BEGIN SELECT RAISE(ABORT,'idempotency tenant_id is immutable'); END;

CREATE TRIGGER trg_idempotency_voucher_tenant_insert
BEFORE INSERT ON voucher_idempotency
WHEN NOT EXISTS (SELECT 1 FROM vouchers v WHERE v.tenant_id=NEW.tenant_id AND v.id=NEW.voucher_id)
BEGIN SELECT RAISE(ABORT,'idempotency voucher tenant mismatch'); END;
CREATE TRIGGER trg_idempotency_voucher_tenant_update
BEFORE UPDATE OF tenant_id,voucher_id ON voucher_idempotency
WHEN NOT EXISTS (SELECT 1 FROM vouchers v WHERE v.tenant_id=NEW.tenant_id AND v.id=NEW.voucher_id)
BEGIN SELECT RAISE(ABORT,'idempotency voucher tenant mismatch'); END;
CREATE TRIGGER trg_idempotency_package_tenant_insert
BEFORE INSERT ON voucher_idempotency
WHEN NOT EXISTS (SELECT 1 FROM voucher_packages p WHERE p.tenant_id=NEW.tenant_id AND p.id=NEW.package_id)
BEGIN SELECT RAISE(ABORT,'idempotency package tenant mismatch'); END;
CREATE TRIGGER trg_idempotency_package_tenant_update
BEFORE UPDATE OF tenant_id,package_id ON voucher_idempotency
WHEN NOT EXISTS (SELECT 1 FROM voucher_packages p WHERE p.tenant_id=NEW.tenant_id AND p.id=NEW.package_id)
BEGIN SELECT RAISE(ABORT,'idempotency package tenant mismatch'); END;

CREATE TRIGGER trg_migration_code_voucher_tenant_update
BEFORE UPDATE OF tenant_id,voucher_id ON migration_codes
WHEN NOT EXISTS (SELECT 1 FROM vouchers v WHERE v.tenant_id=NEW.tenant_id AND v.id=NEW.voucher_id)
BEGIN SELECT RAISE(ABORT,'migration voucher tenant mismatch'); END;

CREATE TRIGGER trg_audit_log_tenant_insert
BEFORE INSERT ON audit_logs
WHEN NEW.tenant_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM tenants t WHERE t.tenant_id=NEW.tenant_id)
BEGIN SELECT RAISE(ABORT,'unknown audit tenant'); END;
CREATE TRIGGER trg_audit_log_tenant_update
BEFORE UPDATE OF tenant_id ON audit_logs
WHEN NEW.tenant_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM tenants t WHERE t.tenant_id=NEW.tenant_id)
BEGIN SELECT RAISE(ABORT,'unknown audit tenant'); END;

CREATE TRIGGER trg_admin_session_membership_insert
BEFORE INSERT ON admin_sessions
WHEN (NEW.tenant_id IS NULL AND NEW.admin_id IS NOT NULL)
  OR (NEW.tenant_id IS NOT NULL AND NEW.admin_id IS NULL)
  OR (NEW.tenant_id IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM tenant_admins m WHERE m.tenant_id=NEW.tenant_id AND m.admin_id=NEW.admin_id
  ))
BEGIN SELECT RAISE(ABORT,'admin session membership mismatch'); END;
CREATE TRIGGER trg_admin_session_membership_update
BEFORE UPDATE OF tenant_id,admin_id ON admin_sessions
WHEN (NEW.tenant_id IS NULL AND NEW.admin_id IS NOT NULL)
  OR (NEW.tenant_id IS NOT NULL AND NEW.admin_id IS NULL)
  OR (NEW.tenant_id IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM tenant_admins m WHERE m.tenant_id=NEW.tenant_id AND m.admin_id=NEW.admin_id
  ))
BEGIN SELECT RAISE(ABORT,'admin session membership mismatch'); END;

CREATE TRIGGER trg_tenant_delete_requires_empty
BEFORE DELETE ON tenants
WHEN EXISTS(SELECT 1 FROM vouchers WHERE tenant_id=OLD.tenant_id)
  OR EXISTS(SELECT 1 FROM sessions WHERE tenant_id=OLD.tenant_id)
  OR EXISTS(SELECT 1 FROM voucher_packages WHERE tenant_id=OLD.tenant_id)
  OR EXISTS(SELECT 1 FROM migration_codes WHERE tenant_id=OLD.tenant_id)
  OR EXISTS(SELECT 1 FROM voucher_idempotency WHERE tenant_id=OLD.tenant_id)
  OR EXISTS(SELECT 1 FROM admin_sessions WHERE tenant_id=OLD.tenant_id)
  OR EXISTS(SELECT 1 FROM audit_logs WHERE tenant_id=OLD.tenant_id)
  OR EXISTS(SELECT 1 FROM tenant_admins WHERE tenant_id=OLD.tenant_id)
  OR EXISTS(SELECT 1 FROM tenant_admin_credentials WHERE tenant_id=OLD.tenant_id)
  OR EXISTS(SELECT 1 FROM tenant_admin_challenges WHERE tenant_id=OLD.tenant_id)
  OR EXISTS(SELECT 1 FROM tenant_providers WHERE tenant_id=OLD.tenant_id)
  OR EXISTS(SELECT 1 FROM tenant_models WHERE tenant_id=OLD.tenant_id)
  OR EXISTS(SELECT 1 FROM buyer_accounts WHERE tenant_id=OLD.tenant_id)
BEGIN SELECT RAISE(ABORT,'tenant with retained data cannot be deleted; suspend it instead'); END;
