import test from "node:test";
import assert from "node:assert/strict";
import { encryptTenantSecret } from "../src/crypto.ts";
import { handleTenantRoutes } from "../src/tenant.ts";

const tenantId = "seller_001";
const providerId = "provider-test-1";
const adminProof = "a".repeat(64);
const sessionSigningSecret = "b".repeat(64);
const encryptionRoot = "c".repeat(64);
const providerToken = "unit-test-provider-token";
const cors = { "Access-Control-Allow-Origin": "https://admin.example.net" };
const now = 1_800_000_000_000;

async function makeHarness({ adminTenant = tenantId, providerBaseUrl = "https://gateway.vendor.net/v1" } = {}) {
  const envelope = await encryptTenantSecret(providerToken, encryptionRoot, tenantId, providerId, 1);
  const provider = {
    provider_id: providerId,
    tenant_id: tenantId,
    provider_name: "Custom Vendor",
    base_url: providerBaseUrl,
    token_ciphertext: envelope.ciphertext,
    token_nonce: envelope.nonce,
    token_tag: envelope.tag,
    key_version: 1,
    adapter_type: "openai_compatible",
    status: "active",
  };
  const statements = [];
  const db = {
    prepare(sql) {
      return {
        bind(...args) {
          return {
            sql,
            args,
            async first() {
              if (sql.includes("FROM admin_sessions s")) {
                return adminTenant === args[1]
                  ? { tenantId: adminTenant, adminId: "admin-1", role: "owner" }
                  : null;
              }
              if (sql.includes("FROM tenant_providers")) return provider;
              return null;
            },
            async run() {
              statements.push({ sql, args });
              return { meta: { changes: 1 } };
            },
            async all() { return { results: [] }; },
          };
        },
      };
    },
    async batch(items) {
      statements.push({ batch: items });
      return items.map(() => ({ meta: { changes: 1 } }));
    },
  };
  const env = {
    DB: db,
    SESSION_SIGNING_SECRET: sessionSigningSecret,
    ADMIN_HMAC_SECRET: "d".repeat(64),
    VOUCHER_PEPPER: "e".repeat(64),
    PROVIDER_ENCRYPTION_ROOT: encryptionRoot,
  };
  return { env, provider, statements };
}

function request(path, method = "POST", body = undefined, proof = adminProof) {
  return new Request("https://worker.example.net" + path, {
    method,
    headers: {
      ...(proof ? { "X-Admin-Proof": proof } : {}),
      ...(body === undefined ? {} : { "Content-Type": "application/json" }),
    },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
}

async function withMockFetch(mock, action) {
  const original = globalThis.fetch;
  globalThis.fetch = mock;
  try {
    return await action();
  } finally {
    globalThis.fetch = original;
  }
}

test("tenant Admin dynamically discovers models from an arbitrary configured public HTTPS provider", async () => {
  const { env } = await makeHarness();
  const calls = [];
  const response = await withMockFetch(async (input, init) => {
    calls.push({ url: String(input), init });
    return new Response(JSON.stringify({
      object: "list",
      data: [
        { id: "vendor/model-a", name: "Vendor Model A" },
        { id: "vendor/model-b" },
        { id: "vendor/model-a", name: "Duplicate ignored" },
      ],
    }), { status: 200, headers: { "Content-Type": "application/json" } });
  }, () => handleTenantRoutes(
    request(`/v2/admin/tenants/${tenantId}/providers/${providerId}/discover-models`),
    env,
    cors,
    now,
  ));

  assert.equal(response.status, 200);
  const body = await response.json();
  assert.deepEqual(body.models, [
    { upstream_model_id: "vendor/model-a", display_name: "Vendor Model A" },
    { upstream_model_id: "vendor/model-b", display_name: "vendor/model-b" },
  ]);
  assert.equal(body.total_available, 3);
  assert.equal(body.truncated, false);
  assert.equal(calls.length, 1);
  assert.equal(calls[0].url, "https://gateway.vendor.net/v1/models");
  assert.equal(calls[0].init.method, "GET");
  assert.equal(calls[0].init.redirect, "manual");
  assert.equal(calls[0].init.headers.Authorization, "Bearer " + providerToken);
  assert.equal(JSON.stringify(body).includes(providerToken), false);
});

test("provider model discovery blocks redirects without following their Location", async () => {
  const { env } = await makeHarness();
  let calls = 0;
  const response = await withMockFetch(async () => {
    calls += 1;
    return new Response(null, {
      status: 302,
      headers: { Location: "http://169.254.169.254/latest/meta-data" },
    });
  }, () => handleTenantRoutes(
    request(`/v2/admin/tenants/${tenantId}/providers/${providerId}/discover-models`),
    env,
    cors,
    now,
  ));

  assert.equal(response.status, 502);
  assert.deepEqual(await response.json(), { error: "provider_redirect_blocked" });
  assert.equal(calls, 1);
});

test("provider model discovery rejects a different tenant before any upstream request", async () => {
  const { env } = await makeHarness({ adminTenant: "seller_001" });
  let calls = 0;
  const response = await withMockFetch(async () => {
    calls += 1;
    return new Response(JSON.stringify({ data: [{ id: "should-not-run" }] }), { status: 200 });
  }, () => handleTenantRoutes(
    request("/v2/admin/tenants/seller_002/providers/provider-test-1/discover-models"),
    env,
    cors,
    now,
  ));

  assert.equal(response.status, 403);
  assert.deepEqual(await response.json(), { error: "tenant_admin_required" });
  assert.equal(calls, 0);
});

test("provider model discovery rejects oversized catalogs without parsing or returning data", async () => {
  const { env } = await makeHarness();
  const oversized = JSON.stringify({ data: [{ id: "x" }], padding: "x".repeat(1_100_000) });
  const response = await withMockFetch(async () => new Response(oversized, { status: 200 }), () =>
    handleTenantRoutes(
      request(`/v2/admin/tenants/${tenantId}/providers/${providerId}/discover-models`),
      env,
      cors,
      now,
    ),
  );

  assert.equal(response.status, 502);
  assert.deepEqual(await response.json(), { error: "provider_model_catalog_invalid" });
});

test("provider edit can update metadata and Base URL without resending the existing API token", async () => {
  const { env, statements } = await makeHarness();
  const response = await handleTenantRoutes(
    request(`/v2/admin/tenants/${tenantId}/providers/${providerId}`, "PUT", {
      provider_name: "Renamed Vendor",
      base_url: "https://gateway.vendor.net/v1/renamed",
      metadata: { region: "global" },
    }),
    env,
    cors,
    now,
  );

  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), {
    provider: {
      provider_id: providerId,
      provider_name: "Renamed Vendor",
      base_url: "https://gateway.vendor.net/v1/renamed",
      adapter_type: "openai_compatible",
      status: "active",
    },
    token_stored: true,
  });
  const update = statements.find((entry) => entry.sql?.startsWith("UPDATE tenant_providers"));
  assert.ok(update);
  assert.match(update.sql, /metadata_json=\?3/);
  assert.equal(update.sql.includes("token_ciphertext"), false);
});

test("provider edit cannot move the stored token to another host", async () => {
  const { env, statements } = await makeHarness();
  const response = await handleTenantRoutes(
    request(`/v2/admin/tenants/${tenantId}/providers/${providerId}`, "PUT", {
      provider_name: "Renamed Vendor",
      base_url: "https://api.renamed-vendor.io/v1",
    }),
    env,
    cors,
    now,
  );

  assert.equal(response.status, 400);
  assert.deepEqual(await response.json(), { error: "api_token_required_for_new_base_url" });
  assert.equal(statements.some((entry) => entry.sql?.startsWith("UPDATE tenant_providers")), false);
});
