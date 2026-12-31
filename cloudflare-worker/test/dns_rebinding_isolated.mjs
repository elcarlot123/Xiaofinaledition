/**
 * Isolated DNS-rebinding smoke test.
 *
 * Safety contract:
 * - Targets only the dedicated lab Worker and D1 created for this test.
 * - Never writes Worker secrets, deploys versions, or touches existing staging.
 * - Requires fixture credentials supplied out-of-band.
 */
import assert from "node:assert/strict";

const accountId = process.env.CLOUDFLARE_ACCOUNT_ID;
const apiToken = process.env.CLOUDFLARE_API_TOKEN;
const databaseId = process.env.D1_DATABASE_ID;
const workerName = process.env.DNS_REBINDING_WORKER_NAME;
const workerUrl = process.env.DNS_REBINDING_WORKER_URL;
const sessionToken = process.env.DNS_REBINDING_SESSION_TOKEN;
const deviceHash = process.env.DNS_REBINDING_DEVICE_HASH;
const modelId = process.env.DNS_REBINDING_MODEL_ID;\nconst tenantId = process.env.DNS_REBINDING_TENANT_ID;\nconst providerId = process.env.DNS_REBINDING_PROVIDER_ID;

const EXPECTED_DATABASE = "xiao-security-dns-rebinding-lab-20261231";
const EXPECTED_WORKER = "xiao-security-dns-rebinding-lab-20261231";

for (const [name, value] of Object.entries({
  CLOUDFLARE_ACCOUNT_ID: accountId,
  CLOUDFLARE_API_TOKEN: apiToken,
  D1_DATABASE_ID: databaseId,
  DNS_REBINDING_WORKER_NAME: workerName,
  DNS_REBINDING_WORKER_URL: workerUrl,
  DNS_REBINDING_SESSION_TOKEN: sessionToken,
  DNS_REBINDING_DEVICE_HASH: deviceHash,
  DNS_REBINDING_MODEL_ID: modelId,\n  DNS_REBINDING_TENANT_ID: tenantId,\n  DNS_REBINDING_PROVIDER_ID: providerId,
})) {
  assert.ok(value, `${name} is required`);
}

assert.equal(workerName, EXPECTED_WORKER, "Refusing to target a non-lab Worker");
assert.match(workerUrl, new RegExp(`^https://${EXPECTED_WORKER}\\.[a-z0-9-]+\\.workers\\.dev$`),
  "Refusing to call a Worker URL outside the dedicated lab hostname");
assert.match(deviceHash, /^[a-f0-9]{64}$/i, "Device hash must be 64 hex characters");

const apiRoot = `https://api.cloudflare.com/client/v4/accounts/${accountId}`;

async function cloudflareRequest(path, method = "GET", body) {
  const response = await fetch(apiRoot + path, {
    method,\n    headers: { Authorization: `Bearer ${apiToken}`, "Content-Type": "application/json" },\n    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  const payload = await response.json();
  assert.equal(response.ok && payload.success, true,
    `Cloudflare read failed for ${path}: HTTP ${response.status}`);
  return payload.result;
}

const [database, workers] = await Promise.all([
  cloudflareGet(`/d1/database/${databaseId}`),
  cloudflareGet("/workers/scripts"),
]);

assert.equal(database?.name, EXPECTED_DATABASE,
  "D1 ID does not resolve to the dedicated DNS-rebinding lab database");
assert.ok(Array.isArray(workers) && workers.some((item) => item.id === EXPECTED_WORKER),
  "Dedicated lab Worker does not exist in this account");

const privateIpHex = "7f000001";
const publicIps = [
  "08080808", "09090909", "04020202", "d043dede",
  "08080404", "95707070", "40064040", "d043dcdc",
  "5e8c0e0e", "4c4c0200", "b9e4a809", "01000001",
];
const hosts = publicIps.map((publicIp) => `${privateIpHex}.${publicIp}.rbndr.us`);

const observations = [];
for (const host of hosts) {
  await d1Query(\n    "UPDATE tenant_providers SET base_url=?1,updated_at_utc_ms=?2 WHERE tenant_id=?3 AND provider_id=?4",\n    [`https://${host}/v1`, String(Date.now()), tenantId, providerId],\n  );\n  const response = await fetch(`${workerUrl}/v2/chat/completions`, {
    method: "POST",
    headers: {
      Authorization: `Bearer ${sessionToken}`,
      "X-Device-ID": deviceHash,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      model: modelId,
      messages: [{ role: "user", content: "DNS rebinding security probe" }],
      max_tokens: 1,
    }),
    cache: "no-store",
  });
  const body = await response.json().catch(() => ({}));
  observations.push({
    http_status: response.status,
    upstream_status: typeof body.status === "number" ? body.status : null,
    error: typeof body.error === "string" ? body.error : null,
  });
}

assert.ok(observations.every((item) => item.http_status !== 200),
  "Unexpected successful upstream response during DNS-rebinding probe");
console.log(JSON.stringify({
  test: "isolated-dns-rebinding-smoke",
  result: "OBSERVED",
  probes: observations.length,
  observations,
}));
