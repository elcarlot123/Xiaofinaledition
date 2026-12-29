-- JOB 2: tenant-scoped buyer accounts and voucher ownership.
-- Run after 0003_multi_tenant.sql in a staging database first.
CREATE TABLE IF NOT EXISTS buyer_accounts (
  tenant_id TEXT NOT NULL,
  buyer_id TEXT NOT NULL,
  username TEXT NOT NULL,
  created_at_utc_ms INTEGER NOT NULL,
  updated_at_utc_ms INTEGER NOT NULL,
  PRIMARY KEY (tenant_id, buyer_id),
  UNIQUE (tenant_id, username),
  FOREIGN KEY (tenant_id) REFERENCES tenants(tenant_id) ON DELETE CASCADE
);

ALTER TABLE vouchers ADD COLUMN buyer_id TEXT;

INSERT OR IGNORE INTO buyer_accounts (tenant_id,buyer_id,username,created_at_utc_ms,updated_at_utc_ms)
SELECT tenant_id,username,username,MIN(created_at_utc_ms),MAX(created_at_utc_ms)
FROM vouchers
GROUP BY tenant_id,username;

UPDATE vouchers SET buyer_id=username WHERE buyer_id IS NULL;

CREATE INDEX IF NOT EXISTS idx_vouchers_tenant_buyer_created
ON vouchers(tenant_id,buyer_id,created_at_utc_ms);

CREATE TRIGGER IF NOT EXISTS trg_vouchers_buyer_tenant_insert
BEFORE INSERT ON vouchers
WHEN NEW.buyer_id IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM buyer_accounts b
  WHERE b.tenant_id=NEW.tenant_id AND b.buyer_id=NEW.buyer_id
)
BEGIN SELECT RAISE(ABORT,'voucher buyer tenant mismatch'); END;

CREATE TRIGGER IF NOT EXISTS trg_vouchers_buyer_tenant_update
BEFORE UPDATE OF tenant_id,buyer_id ON vouchers
WHEN NEW.buyer_id IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM buyer_accounts b
  WHERE b.tenant_id=NEW.tenant_id AND b.buyer_id=NEW.buyer_id
)
BEGIN SELECT RAISE(ABORT,'voucher buyer tenant mismatch'); END;

-- Existing and future voucher rows are associated with a tenant-local buyer record.
CREATE TRIGGER IF NOT EXISTS trg_vouchers_create_buyer
AFTER INSERT ON vouchers
WHEN NEW.buyer_id IS NULL
BEGIN
  INSERT OR IGNORE INTO buyer_accounts (tenant_id,buyer_id,username,created_at_utc_ms,updated_at_utc_ms)
  VALUES (NEW.tenant_id,NEW.username,NEW.username,NEW.created_at_utc_ms,NEW.created_at_utc_ms);
  UPDATE vouchers SET buyer_id=NEW.username WHERE tenant_id=NEW.tenant_id AND id=NEW.id;
END;
