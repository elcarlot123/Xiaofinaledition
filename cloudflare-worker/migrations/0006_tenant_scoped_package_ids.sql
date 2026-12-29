-- JOB 2 hardening: package identifiers are tenant-local, not globally unique.
-- The original baseline schema used id as a global primary key. Rebuild the table
-- so two sellers can independently use common IDs such as "basic" or "premium".
DROP TABLE IF EXISTS voucher_packages_rebuilt;

-- D1 reparses dependent triggers when a referenced table is dropped. Temporarily
-- remove the package-reference triggers, then recreate them against the new table.
DROP TRIGGER IF EXISTS trg_vouchers_package_tenant_insert;
DROP TRIGGER IF EXISTS trg_vouchers_package_tenant_update;
DROP TRIGGER IF EXISTS trg_idempotency_package_tenant_insert;
DROP TRIGGER IF EXISTS trg_idempotency_package_tenant_update;

CREATE TABLE voucher_packages_rebuilt (
  id TEXT NOT NULL,
  tenant_id TEXT NOT NULL,
  name TEXT NOT NULL,
  duration_days INTEGER NOT NULL,
  price_idr INTEGER NOT NULL,
  currency TEXT NOT NULL DEFAULT 'IDR',
  quota_note TEXT NOT NULL DEFAULT '',
  is_active INTEGER NOT NULL DEFAULT 1,
  sort_order INTEGER NOT NULL DEFAULT 0,
  updated_at_utc_ms INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (tenant_id, id),
  FOREIGN KEY (tenant_id) REFERENCES tenants(tenant_id) ON DELETE CASCADE
);

INSERT INTO voucher_packages_rebuilt
  (id,tenant_id,name,duration_days,price_idr,currency,quota_note,is_active,sort_order,updated_at_utc_ms)
SELECT
  id,tenant_id,name,duration_days,price_idr,currency,quota_note,is_active,sort_order,updated_at_utc_ms
FROM voucher_packages;

DROP TABLE voucher_packages;
ALTER TABLE voucher_packages_rebuilt RENAME TO voucher_packages;

CREATE INDEX IF NOT EXISTS idx_packages_tenant_active_sort
ON voucher_packages(tenant_id,is_active,sort_order);

-- Recreate package-table triggers removed when the legacy table was dropped.
CREATE TRIGGER IF NOT EXISTS trg_package_tenant_required
BEFORE INSERT ON voucher_packages
WHEN NEW.tenant_id IS NULL
BEGIN SELECT RAISE(ABORT,'package tenant_id required'); END;

CREATE TRIGGER IF NOT EXISTS trg_packages_tenant_exists
BEFORE INSERT ON voucher_packages
WHEN NOT EXISTS (SELECT 1 FROM tenants t WHERE t.tenant_id=NEW.tenant_id)
BEGIN SELECT RAISE(ABORT,'unknown package tenant'); END;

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

CREATE TRIGGER IF NOT EXISTS trg_vouchers_package_tenant_insert
BEFORE INSERT ON vouchers
WHEN NEW.package_id IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM voucher_packages p WHERE p.tenant_id=NEW.tenant_id AND p.id=NEW.package_id
)
BEGIN SELECT RAISE(ABORT, 'voucher package tenant mismatch'); END;

CREATE TRIGGER IF NOT EXISTS trg_vouchers_package_tenant_update
BEFORE UPDATE OF tenant_id, package_id ON vouchers
WHEN NEW.package_id IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM voucher_packages p WHERE p.tenant_id=NEW.tenant_id AND p.id=NEW.package_id
)
BEGIN SELECT RAISE(ABORT, 'voucher package tenant mismatch'); END;

CREATE TRIGGER IF NOT EXISTS trg_idempotency_package_tenant_insert
BEFORE INSERT ON voucher_idempotency
WHEN NOT EXISTS (SELECT 1 FROM voucher_packages p WHERE p.tenant_id=NEW.tenant_id AND p.id=NEW.package_id)
BEGIN SELECT RAISE(ABORT, 'idempotency package tenant mismatch'); END;

CREATE TRIGGER IF NOT EXISTS trg_idempotency_package_tenant_update
BEFORE UPDATE OF tenant_id,package_id ON voucher_idempotency
WHEN NOT EXISTS (SELECT 1 FROM voucher_packages p WHERE p.tenant_id=NEW.tenant_id AND p.id=NEW.package_id)
BEGIN SELECT RAISE(ABORT,'idempotency package tenant mismatch'); END;
