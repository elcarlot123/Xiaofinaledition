-- JOB 2 hardening: tenant identity is immutable after initial backfill.
-- Preserve historical package rows referenced by vouchers or idempotency records.
CREATE TRIGGER IF NOT EXISTS trg_tenants_id_immutable
BEFORE UPDATE OF tenant_id ON tenants
WHEN NEW.tenant_id IS NOT OLD.tenant_id
BEGIN SELECT RAISE(ABORT,'tenant_id is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_vouchers_tenant_immutable
BEFORE UPDATE OF tenant_id ON vouchers
WHEN NEW.tenant_id IS NOT OLD.tenant_id
BEGIN SELECT RAISE(ABORT,'voucher tenant_id is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_sessions_tenant_immutable
BEFORE UPDATE OF tenant_id ON sessions
WHEN NEW.tenant_id IS NOT OLD.tenant_id
BEGIN SELECT RAISE(ABORT,'session tenant_id is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_packages_tenant_immutable
BEFORE UPDATE OF tenant_id ON voucher_packages
WHEN NEW.tenant_id IS NOT OLD.tenant_id
BEGIN SELECT RAISE(ABORT,'package tenant_id is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_packages_id_immutable_when_referenced
BEFORE UPDATE OF id ON voucher_packages
WHEN NEW.id IS NOT OLD.id AND (
  EXISTS(SELECT 1 FROM vouchers v WHERE v.tenant_id=OLD.tenant_id AND v.package_id=OLD.id) OR
  EXISTS(SELECT 1 FROM voucher_idempotency i WHERE i.tenant_id=OLD.tenant_id AND i.package_id=OLD.id)
)
BEGIN SELECT RAISE(ABORT,'referenced package id is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_packages_delete_when_referenced
BEFORE DELETE ON voucher_packages
WHEN EXISTS(SELECT 1 FROM vouchers v WHERE v.tenant_id=OLD.tenant_id AND v.package_id=OLD.id)
  OR EXISTS(SELECT 1 FROM voucher_idempotency i WHERE i.tenant_id=OLD.tenant_id AND i.package_id=OLD.id)
BEGIN SELECT RAISE(ABORT,'referenced package cannot be deleted; deactivate it instead'); END;

CREATE TRIGGER IF NOT EXISTS trg_migration_codes_tenant_immutable
BEFORE UPDATE OF tenant_id ON migration_codes
WHEN NEW.tenant_id IS NOT OLD.tenant_id
BEGIN SELECT RAISE(ABORT,'migration-code tenant_id is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_idempotency_tenant_immutable
BEFORE UPDATE OF tenant_id ON voucher_idempotency
WHEN NEW.tenant_id IS NOT OLD.tenant_id
BEGIN SELECT RAISE(ABORT,'idempotency tenant_id is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_audit_logs_tenant_immutable
BEFORE UPDATE OF tenant_id ON audit_logs
WHEN NEW.tenant_id IS NOT OLD.tenant_id
BEGIN SELECT RAISE(ABORT,'audit tenant_id is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_admin_sessions_tenant_immutable
BEFORE UPDATE OF tenant_id,admin_id ON admin_sessions
WHEN NEW.tenant_id IS NOT OLD.tenant_id OR NEW.admin_id IS NOT OLD.admin_id
BEGIN SELECT RAISE(ABORT,'admin session identity is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_tenant_admins_tenant_immutable
BEFORE UPDATE OF tenant_id,admin_id ON tenant_admins
WHEN NEW.tenant_id IS NOT OLD.tenant_id OR NEW.admin_id IS NOT OLD.admin_id
BEGIN SELECT RAISE(ABORT,'tenant admin identity is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_tenant_admin_credentials_identity_immutable
BEFORE UPDATE OF tenant_id,admin_id ON tenant_admin_credentials
WHEN NEW.tenant_id IS NOT OLD.tenant_id OR NEW.admin_id IS NOT OLD.admin_id
BEGIN SELECT RAISE(ABORT,'admin credential identity is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_tenant_admin_challenges_identity_immutable
BEFORE UPDATE OF tenant_id,admin_id ON tenant_admin_challenges
WHEN NEW.tenant_id IS NOT OLD.tenant_id OR NEW.admin_id IS NOT OLD.admin_id
BEGIN SELECT RAISE(ABORT,'admin challenge identity is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_tenant_providers_tenant_immutable
BEFORE UPDATE OF tenant_id ON tenant_providers
WHEN NEW.tenant_id IS NOT OLD.tenant_id
BEGIN SELECT RAISE(ABORT,'provider tenant_id is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_tenant_models_identity_immutable
BEFORE UPDATE OF tenant_id,public_model_id,provider_id ON tenant_models
WHEN NEW.tenant_id IS NOT OLD.tenant_id OR NEW.public_model_id IS NOT OLD.public_model_id OR NEW.provider_id IS NOT OLD.provider_id
BEGIN SELECT RAISE(ABORT,'model identity is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_buyer_accounts_identity_immutable
BEFORE UPDATE OF tenant_id,buyer_id ON buyer_accounts
WHEN NEW.tenant_id IS NOT OLD.tenant_id OR NEW.buyer_id IS NOT OLD.buyer_id
BEGIN SELECT RAISE(ABORT,'buyer identity is immutable'); END;

CREATE TRIGGER IF NOT EXISTS trg_idempotency_voucher_tenant_update
BEFORE UPDATE OF tenant_id,voucher_id ON voucher_idempotency
WHEN NOT EXISTS (SELECT 1 FROM vouchers v WHERE v.tenant_id=NEW.tenant_id AND v.id=NEW.voucher_id)
BEGIN SELECT RAISE(ABORT,'idempotency voucher tenant mismatch'); END;

CREATE TRIGGER IF NOT EXISTS trg_idempotency_package_tenant_update
BEFORE UPDATE OF tenant_id,package_id ON voucher_idempotency
WHEN NOT EXISTS (SELECT 1 FROM voucher_packages p WHERE p.tenant_id=NEW.tenant_id AND p.id=NEW.package_id)
BEGIN SELECT RAISE(ABORT,'idempotency package tenant mismatch'); END;

CREATE TRIGGER IF NOT EXISTS trg_migration_code_voucher_tenant_update
BEFORE UPDATE OF tenant_id,voucher_id ON migration_codes
WHEN NOT EXISTS (SELECT 1 FROM vouchers v WHERE v.tenant_id=NEW.tenant_id AND v.id=NEW.voucher_id)
BEGIN SELECT RAISE(ABORT,'migration voucher tenant mismatch'); END;
