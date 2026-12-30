import assert from "node:assert/strict";
import { createHash, randomBytes, randomUUID } from "node:crypto";

const accountId = process.env.CLOUDFLARE_ACCOUNT_ID;
const apiToken = process.env.CLOUDFLARE_API_TOKEN;
const databaseId = process.env.D1_DATABASE_ID || "ea644ead-d6ae-4bc1-81e0-aa35e41b38e6";
const workerName = "xiao-api-pro-relay-job2-staging";
const workerUrl = "https://xiao-api-pro-relay-job2-staging.elcarlot123.workers.dev";
const apiRoot = `https://api.cloudflare.com/client/v4/accounts/${accountId}`;

assert.ok(accountId, "CLOUDFLARE_ACCOUNT_ID is required");
assert.ok(apiToken, "CLOUDFLARE_API_TOKEN is required");

async function cf(path, method = "GET", body) {
  const response = await fetch(apiRoot + path, {
    method,
    headers: {
      Authorization: `Bearer ${apiToken}`,
      "Content-Type": "application/json",
    },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  const payload = await response.json();
  assert.equal(response.ok && payload.success, true, `Cloudflare API ${method} ${path}: ${JSON.stringify(payload.errors || payload)}`);
  return payload.result;
}

const d1Path = `/d1/database/${databaseId}/query`;
async function query(sql, params = []) {
  const result = await cf(d1Path, "POST", { sql, params: params.map(String) });
  return result?.[0];
}
const hash = (value) => createHash("sha256").update(value.trim()).digest("hex");

const signingSecret = randomBytes(32).toString("hex");
const secretResult = await cf(`/workers/scripts/${workerName}/secrets`, "PUT", {
  name: "SESSION_SIGNING_SECRET",
  type: "secret_text",
  text: signingSecret,
});

let targetVersionId = secretResult?.version_id || secretResult?.id;
  if (!targetVersionId) {
    const versions = await cf(`/workers/scripts/${workerName}/versions?deployable=true&per_page=20`);
    const latestVersion = [...(versions.items || [])].sort((a, b) => b.number - a.number)[0];
    targetVersionId = latestVersion?.id;
  }
  assert.ok(targetVersionId, "No deployable staging Worker version found");

  await cf(`/workers/scripts/${workerName}/deployments`, "POST", {
    strategy: "percentage",
    versions: [{ version_id: targetVersionId, percentage: 100 }],
    annotations: { "workers/message": "Activate isolated staging auth test secret" },
  });
  await new Promise((resolve) => setTimeout(resolve, 2000));

for (let attempt = 0; attempt < 12; attempt++) {
  const health = await fetch(workerUrl + "/healthz", { cache: "no-store" });
  if (health.ok) break;
  if (attempt === 11) assert.fail(`Staging Worker health check failed: HTTP ${health.status}`);
  await new Promise((resolve) => setTimeout(resolve, 2500));
}

const fixtures = [];
async function seedTenant() {
  const suffix = randomUUID();
  const tenantId = `job2-http-tenant-${suffix}`;
  const slug = tenantId;
  const buyerId = `job2-http-${suffix}`;
  const voucherId = `job2-http-voucher-${suffix}`;
  const deviceHash = randomBytes(32).toString("hex");
  const token = randomBytes(32).toString("hex");
  const sessionHash = hash(`${signingSecret}:${token}`);
  const now = Date.now();
  const expiry = now + 60 * 60 * 1000;
  const fixture = { tenantId, slug, buyerId, voucherId, deviceHash, token };
  fixtures.push(fixture);

  await query(
    "INSERT INTO tenants (tenant_id,slug,display_name,status,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,?3,'active',?4,?4)",
    [tenantId, slug, "JOB2 HTTP authorization test", now],
  );
  await query(
    "INSERT INTO buyer_accounts (tenant_id,buyer_id,username,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,?2,?3,?3)",
    [tenantId, buyerId, now],
  );
  await query(
    "INSERT INTO vouchers (id,tenant_id,username,buyer_id,voucher_hash,bound_device_hash,expires_at_utc_ms,is_banned,created_at_utc_ms,activated_at_utc_ms) VALUES (?1,?2,?3,?3,?4,?5,?6,0,?7,?7)",
    [voucherId, tenantId, buyerId, `test-${voucherId}`, deviceHash, expiry, now],
  );
  await query(
    "INSERT INTO sessions (session_hash,tenant_id,voucher_id,device_hash,expires_at_utc_ms,revoked,created_at_utc_ms) VALUES (?1,?2,?3,?4,?5,0,?6)",
    [sessionHash, tenantId, voucherId, deviceHash, expiry, now],
  );
  return fixture;
}

async function clientConfig(fixture, requestedTenant) {
  return fetch(`${workerUrl}/v2/client/config?tenant_id=${encodeURIComponent(requestedTenant)}`, {
    headers: {
      Authorization: `Bearer ${fixture.token}`,
      "X-Device-ID": fixture.deviceHash,
    },
    cache: "no-store",
  });
}

try {
  const tenantA = await seedTenant();
  const tenantB = await seedTenant();

  let responseA = await clientConfig(tenantA, tenantA.tenantId);
    for (let i = 0; i < 5 && responseA.status === 401; i++) {
      await new Promise((resolve) => setTimeout(resolve, 1500));
      responseA = await clientConfig(tenantA, tenantA.tenantId);
    }
    const rawA = await responseA.text();
    assert.equal(responseA.status, 200, `Tenant A should access its own client config: ${rawA}`);
    const bodyA = JSON.parse(rawA);
  assert.equal(bodyA.tenant?.slug, tenantA.slug);

  let responseB = await clientConfig(tenantB, tenantB.tenantId);
    for (let i = 0; i < 5 && responseB.status === 401; i++) {
      await new Promise((resolve) => setTimeout(resolve, 1500));
      responseB = await clientConfig(tenantB, tenantB.tenantId);
    }
    const rawB = await responseB.text();
    assert.equal(responseB.status, 200, `Tenant B should access its own client config: ${rawB}`);
    const bodyB = JSON.parse(rawB);
  assert.equal(bodyB.tenant?.slug, tenantB.slug);

  let crossTenant = await clientConfig(tenantA, tenantB.tenantId);
    for (let i = 0; i < 5 && crossTenant.status === 401; i++) {
      await new Promise((resolve) => setTimeout(resolve, 1500));
      crossTenant = await clientConfig(tenantA, tenantB.tenantId);
    }
    const rawX = await crossTenant.text();
    assert.equal(crossTenant.status, 200, `Tenant A's authenticated request remains scoped to Tenant A: ${rawX}`);
    const crossBody = JSON.parse(rawX);
  assert.equal(crossBody.tenant?.slug, tenantA.slug, "Tenant A token must not switch context to Tenant B");

  const wrongDevice = await fetch(`${workerUrl}/v2/client/config?tenant_id=${encodeURIComponent(tenantA.tenantId)}`, {
    headers: {
      Authorization: `Bearer ${tenantA.token}`,
      "X-Device-ID": tenantB.deviceHash,
    },
    cache: "no-store",
  });
  assert.equal(wrongDevice.status, 401, "A session must not be usable with another device");

  const unauthenticated = await fetch(`${workerUrl}/v2/client/config?tenant_id=${encodeURIComponent(tenantA.tenantId)}`, { cache: "no-store" });
  assert.equal(unauthenticated.status, 401, "Unauthenticated requests must be rejected");

  console.log(JSON.stringify({
    test: "two-tenant-http-authorization-real-staging",
    result: "PASS",
    tenant_a_own_access: responseA.status,
    tenant_b_own_access: responseB.status,
    tenant_a_cannot_switch_to_b: crossBody.tenant?.slug === tenantA.slug,
    wrong_device_rejected: wrongDevice.status === 401,
    unauthenticated_rejected: unauthenticated.status === 401,
  }));
} finally {
  for (const fixture of fixtures) {
    await query("DELETE FROM sessions WHERE tenant_id=?1 AND session_hash=?2", [fixture.tenantId, hash(`${signingSecret}:${fixture.token}`)]).catch(() => {});
    await query("DELETE FROM vouchers WHERE tenant_id=?1 AND id=?2", [fixture.tenantId, fixture.voucherId]).catch(() => {});
    await query(
      "DELETE FROM buyer_accounts WHERE tenant_id=?1 AND buyer_id=?2 AND NOT EXISTS (SELECT 1 FROM vouchers WHERE tenant_id=?1 AND buyer_id=?2)",
      [fixture.tenantId, fixture.buyerId],
    ).catch(() => {});
    await query(
      "DELETE FROM tenants WHERE tenant_id=?1 AND NOT EXISTS (SELECT 1 FROM buyer_accounts WHERE tenant_id=?1) AND NOT EXISTS (SELECT 1 FROM vouchers WHERE tenant_id=?1)",
      [fixture.tenantId],
    ).catch(() => {});
  }
}
