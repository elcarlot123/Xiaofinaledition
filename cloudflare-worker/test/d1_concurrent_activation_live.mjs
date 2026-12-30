import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";

const accountId = process.env.CLOUDFLARE_ACCOUNT_ID;
const apiToken = process.env.CLOUDFLARE_API_TOKEN;
const databaseId = process.env.D1_DATABASE_ID || "ea644ead-d6ae-4bc1-81e0-aa35e41b38e6";
const tenantId = `job2-concurrent-${randomUUID()}`;

assert.ok(accountId, "CLOUDFLARE_ACCOUNT_ID is required");
assert.ok(apiToken, "CLOUDFLARE_API_TOKEN is required");

const endpoint = `https://api.cloudflare.com/client/v4/accounts/${accountId}/d1/database/${databaseId}/query`;
async function query(sql, params = []) {
  const response = await fetch(endpoint, {
    method: "POST",
    headers: {
      Authorization: `Bearer ${apiToken}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ sql, params: params.map(String) }),
  });
  const payload = await response.json();
  assert.equal(response.ok && payload.success, true, JSON.stringify(payload.errors || payload));
  return payload.result?.[0];
}

const fixtureId = `job2-concurrent-${randomUUID()}`;
const buyerId = `job2-buyer-${randomUUID()}`;
const now = Date.now();
const expiry = now + 24 * 60 * 60 * 1000;

try {
  await query(
    "INSERT INTO tenants (tenant_id,slug,display_name,status,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,?3,'active',?4,?4)",
    [tenantId, tenantId, "JOB2 concurrent activation test", now],
  );
  await query(
    "INSERT INTO buyer_accounts (tenant_id,buyer_id,username,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,?2,?3,?3)",
    [tenantId, buyerId, now],
  );
  await query(
    "INSERT INTO vouchers (id,tenant_id,username,buyer_id,voucher_hash,expires_at_utc_ms,is_banned,created_at_utc_ms,bound_device_hash,activated_at_utc_ms) VALUES (?1,?2,?3,?3,?4,?5,0,?6,NULL,NULL)",
    [fixtureId, tenantId, buyerId, `test-hash-${fixtureId}`, expiry, now],
  );

  const activate = (deviceHash) => query(
    "UPDATE vouchers SET bound_device_hash=?1,activated_at_utc_ms=?2 WHERE tenant_id=?3 AND id=?4 AND bound_device_hash IS NULL AND activated_at_utc_ms IS NULL AND is_banned=0 AND expires_at_utc_ms>?2",
    [deviceHash, Date.now(), tenantId, fixtureId],
  );
  const results = await Promise.all([
    activate("a".repeat(64)),
    activate("b".repeat(64)),
  ]);
  const changes = results.map((result) => result.meta?.changes ?? 0);
  assert.equal(changes.filter((count) => count === 1).length, 1, `Expected exactly one activation winner, got ${changes}`);
  assert.equal(changes.filter((count) => count === 0).length, 1, `Expected exactly one rejected concurrent activation, got ${changes}`);

  const final = await query(
    "SELECT bound_device_hash,activated_at_utc_ms FROM vouchers WHERE tenant_id=?1 AND id=?2",
    [tenantId, fixtureId],
  );
  assert.equal(final.results?.length, 1);
  assert.ok(final.results[0].bound_device_hash);
  assert.ok(final.results[0].activated_at_utc_ms);

  console.log(JSON.stringify({
    test: "concurrent-voucher-activation-real-d1",
    result: "PASS",
    update_changes: changes,
    exactly_one_winner: true,
    tenant_id: tenantId,
  }));
} finally {
  await query("DELETE FROM vouchers WHERE tenant_id=?1 AND id=?2", [tenantId, fixtureId]).catch(() => {});
  await query(
    "DELETE FROM buyer_accounts WHERE tenant_id=?1 AND buyer_id=?2 AND NOT EXISTS (SELECT 1 FROM vouchers WHERE tenant_id=?1 AND buyer_id=?2)",
    [tenantId, buyerId],
  ).catch(() => {});
  await query(
    "DELETE FROM tenants WHERE tenant_id=?1 AND NOT EXISTS (SELECT 1 FROM buyer_accounts WHERE tenant_id=?1) AND NOT EXISTS (SELECT 1 FROM vouchers WHERE tenant_id=?1)",
    [tenantId],
  ).catch(() => {});
}
