-- JOB 4: single-use voucher renewal receipts.
-- A consumed voucher can extend only one active voucher in one tenant/device.
-- Receipts also let the same device safely retry after a lost HTTP response.
CREATE TABLE IF NOT EXISTS voucher_renewals (
  tenant_id TEXT NOT NULL,
  consumed_voucher_id TEXT NOT NULL,
  active_voucher_id TEXT NOT NULL,
  device_hash TEXT NOT NULL CHECK (length(device_hash)=64),
  extended_by_ms INTEGER NOT NULL CHECK (extended_by_ms > 0),
  expires_at_utc_ms INTEGER NOT NULL,
  created_at_utc_ms INTEGER NOT NULL,
  PRIMARY KEY (tenant_id, consumed_voucher_id),
  CHECK (consumed_voucher_id <> active_voucher_id),
  FOREIGN KEY (tenant_id) REFERENCES tenants(tenant_id) ON DELETE RESTRICT,
  FOREIGN KEY (tenant_id, consumed_voucher_id) REFERENCES vouchers(tenant_id,id) ON DELETE RESTRICT,
  FOREIGN KEY (tenant_id, active_voucher_id) REFERENCES vouchers(tenant_id,id) ON DELETE RESTRICT
);

CREATE INDEX IF NOT EXISTS idx_voucher_renewals_active_device
  ON voucher_renewals(tenant_id,active_voucher_id,device_hash);
