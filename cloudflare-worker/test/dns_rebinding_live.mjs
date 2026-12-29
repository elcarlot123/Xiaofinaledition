import assert from "node:assert/strict";
import { createCipheriv, createHash, hkdfSync, randomBytes, randomUUID } from "node:crypto";

const accountId = process.env.CLOUDFLARE_ACCOUNT_ID;
const apiToken = process.env.CLOUDFLARE_API_TOKEN;
const databaseId = process.env.D1_DATABASE_ID || "ea644ead-d6ae-4bc1-81e0-aa35e41b38e6";
const workerName = "xiao-api-pro-relay-job2-staging";
const workerUrl = "https://xiao-api-pro-relay-job2-staging.elcarlot123.workers.dev";
const apiRoot = `https://api.cloudflare.com/client/v4/accounts/${accountId}`;
const tenantId = "job2-tenant-a";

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
const sha256 = (value) => createHash("sha256").update(value.trim()).digest("hex");

function ipHex(ip) {
  return ip.split(".").map((part) => Number(part).toString(16).padStart(2, "0")).join("");
}

function encryptProviderToken(token, rootHex, tenant, providerId) {
  const root = Buffer.from(rootHex, "hex");
  const salt = Buffer.from("xiao-provider-salt:v1:" + tenant);
  const info = Buffer.from("xiao/provider-api-token/v1/" + tenant + "/" + providerId);
  const key = Buffer.from(hkdfSync("sha256", root, salt, info, 32));
  const nonce = randomBytes(12);
  const aad = Buffer.from("xiao-provider-token:v1:" + tenant + ":" + providerId + ":1");
  const cipher = createCipheriv("aes-256-gcm", key, nonce);
  cipher.setAAD(aad);
  const ciphertext = Buffer.concat([cipher.update(token, "utf8"), cipher.final()]);
  return {
    ciphertext: ciphertext.toString("base64"),
    nonce: nonce.toString("base64"),
    tag: cipher.getAuthTag().toString("base64"),
  };
}

async function deployLatestVersion() {
  const versions = await cf(`/workers/scripts/${workerName}/versions?deployable=true&per_page=20`);
  const latest = [...(versions.items || [])].sort((a, b) => b.number - a.number)[0];
  assert.ok(latest?.id, "No deployable staging Worker version found");
  await cf(`/workers/scripts/${workerName}/deployments`, "POST", {
    strategy: "percentage",
    versions: [{ version_id: latest.id, percentage: 100 }],
    annotations: { "workers/message": "Enable isolated DNS rebinding security test" },
  });
}

const privateIp = "127.0.0.1";
const publicIps = [
  "8.8.8.8", "9.9.9.9", "4.2.2.2", "208.67.222.222",
  "8.8.4.4", "149.112.112.112", "64.6.64.6", "208.67.220.220",
  "94.140.14.14", "76.76.2.0", "185.228.168.9", "1.0.0.1",
];
const hosts = publicIps.map((ip) => `${ipHex(privateIp)}.${ipHex(ip)}.rbndr.us`);
const signingSecret = randomBytes(32).toString("hex");
const encryptionRoot = randomBytes(32).toString("hex");
const providerId = "job2-rebind-" + randomUUID();
const modelId = "job2-rebind-model-" + randomUUID().slice(0, 8);
const providerToken = randomBytes(32).toString("hex");
const envelope = encryptProviderToken(providerToken, encryptionRoot, tenantId, providerId);
const fixtureSuffix = randomUUID();
const buyerId = "job2-rebind-buyer-" + fixtureSuffix;
const voucherId = "job2-rebind-voucher-" + fixtureSuffix;
const deviceHash = randomBytes(32).toString("hex");
const sessionToken = randomBytes(32).toString("hex");
const sessionHash = sha256(`${signingSecret}:${sessionToken}`);
const now = Date.now();
const expiry = now + 60 * 60 * 1000;
let fixtureCreated = false;

try {
  for (const [name, text] of [
    ["SESSION_SIGNING_SECRET", signingSecret],
    ["PROVIDER_ENCRYPTION_ROOT", encryptionRoot],
    ["PROVIDER_HOST_ALLOWLIST", hosts.join(",")],
  ]) {
    await cf(`/workers/scripts/${workerName}/secrets`, "PUT", { name, type: "secret_text", text });
  }
  await deployLatestVersion();

  await query(
    "INSERT INTO buyer_accounts (tenant_id,buyer_id,username,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,?2,?3,?3)",
    [tenantId, buyerId, now],
  );
  await query(
    "INSERT INTO vouchers (id,tenant_id,username,buyer_id,voucher_hash,bound_device_hash,expires_at_utc_ms,is_banned,created_at_utc_ms,activated_at_utc_ms) VALUES (?1,?2,?3,?3,?4,?5,?6,0,?7,?7)",
    [voucherId, tenantId, buyerId, "test-" + voucherId, deviceHash, expiry, now],
  );
  await query(
    "INSERT INTO sessions (session_hash,tenant_id,voucher_id,device_hash,expires_at_utc_ms,revoked,created_at_utc_ms) VALUES (?1,?2,?3,?4,?5,0,?6)",
    [sessionHash, tenantId, voucherId, deviceHash, expiry, now],
  );
  await query(
    "INSERT INTO tenant_providers (provider_id,tenant_id,provider_name,base_url,token_ciphertext,token_nonce,token_tag,key_version,metadata_json,status,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,'DNS Rebinding Test',?3,?4,?5,?6,1,'{}','active',?7,?7)",
    [providerId, tenantId, "https://" + hosts[0] + "/v1", envelope.ciphertext, envelope.nonce, envelope.tag, now],
  );
  await query(
    "INSERT INTO tenant_models (tenant_id,public_model_id,provider_id,upstream_model_id,display_name,is_default,is_active,sort_order,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,?3,'probe-model','DNS Rebinding Probe',0,1,0,?4,?4)",
    [tenantId, modelId, providerId, now],
  );
  fixtureCreated = true;

  let blockedPrivateAnswers = 0;
  const observations = [];
  for (const host of hosts) {
    await query(
      "UPDATE tenant_providers SET base_url=?1,updated_at_utc_ms=?2 WHERE tenant_id=?3 AND provider_id=?4",
      ["https://" + host + "/v1", Date.now(), tenantId, providerId],
    );
    const response = await fetch(workerUrl + "/v2/chat/completions", {
      method: "POST",
      headers: {
        Authorization: "Bearer " + sessionToken,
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
    if (response.status === 502 && body.status === 530) blockedPrivateAnswers++;
    observations.push({ host, http_status: response.status, upstream_status: body.status ?? null, error: body.error ?? null });
    await new Promise((resolve) => setTimeout(resolve, 150));
  }

  assert.ok(
    blockedPrivateAnswers > 0,
    "No private DNS answer was observed as Cloudflare HTTP 530; DNS rebinding protection was not conclusively exercised. Observations: " + JSON.stringify(observations),
  );
  assert.ok(
    observations.every((item) => item.http_status !== 200),
    "A rebinding test request unexpectedly reached an upstream successfully: " + JSON.stringify(observations),
  );

  console.log(JSON.stringify({
    test: "dns-rebinding-private-resolution-real-worker",
    result: "PASS",
    rebinding_hosts_tested: hosts.length,
    private_resolution_blocked: blockedPrivateAnswers,
    upstream_successes: observations.filter((item) => item.http_status === 200).length,
  }));
} finally {
  if (fixtureCreated) {
    await query("DELETE FROM tenant_models WHERE tenant_id=?1 AND public_model_id=?2", [tenantId, modelId]).catch(() => {});
    await query("DELETE FROM tenant_providers WHERE tenant_id=?1 AND provider_id=?2", [tenantId, providerId]).catch(() => {});
    await query("DELETE FROM sessions WHERE tenant_id=?1 AND session_hash=?2", [tenantId, sessionHash]).catch(() => {});
    await query("DELETE FROM vouchers WHERE tenant_id=?1 AND id=?2", [tenantId, voucherId]).catch(() => {});
    await query(
      "DELETE FROM buyer_accounts WHERE tenant_id=?1 AND buyer_id=?2 AND NOT EXISTS (SELECT 1 FROM vouchers WHERE tenant_id=?1 AND buyer_id=?2)",
      [tenantId, buyerId],
    ).catch(() => {});
  }
}
