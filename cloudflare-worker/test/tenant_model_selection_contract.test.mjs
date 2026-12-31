import test from "node:test";
import assert from "node:assert/strict";
import { encryptTenantSecret } from "../src/crypto.ts";
import { handleTenantRoutes } from "../src/tenant.ts";

const tenantId = "seller_001";
const adminProof = "a".repeat(64);
const buyerToken = "buyer-session-token";
const deviceHash = "b".repeat(64);
const root = "c".repeat(64);
const signing = "d".repeat(64);
const cors = { "Access-Control-Allow-Origin": "https://app.example.net" };
const now = 1_800_000_000_000;

function request(path, { method = "GET", body, buyer = false } = {}) {
  return new Request("https://worker.example.net" + path, {
    method,
    headers: {
      ...(buyer
        ? { Authorization: "Bearer " + buyerToken, "X-Device-ID": deviceHash }
        : { "X-Admin-Proof": adminProof }),
      ...(body === undefined ? {} : { "Content-Type": "application/json" }),
    },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
}

function modelRow(publicModelId, upstreamModelId, providerId, envelope, {
  isDefault = 0,
  isFallback = 0,
  baseUrl = "https://provider.example.net/v1",
} = {}) {
  return {
    public_model_id: publicModelId,
    upstream_model_id: upstreamModelId,
    is_default: isDefault,
    is_fallback: isFallback,
    provider_id: providerId,
    base_url: baseUrl,
    token_ciphertext: envelope.ciphertext,
    token_nonce: envelope.nonce,
    token_tag: envelope.tag,
    key_version: 1,
  };
}

async function makeEnv({
  adminTenant = null,
  modelRows = [],
  fallbackRow = null,
  primaryStatus = 503,
  batchCalls = [],
  activeProviders = ["primary-provider", "fallback-provider"],
} = {}) {
  const envelopes = await Promise.all([
    encryptTenantSecret("primary-token", root, tenantId, "primary-provider", 1),
    encryptTenantSecret("fallback-token", root, tenantId, "fallback-provider", 1),
  ]);
  const [primaryEnvelope, fallbackEnvelope] = envelopes;
  const primary = modelRows.find(row => row.public_model_id === "primary-model")
    ?? modelRow("primary-model", "upstream-primary", "primary-provider", primaryEnvelope, { isDefault: 1 });
  const fallback = fallbackRow === null
    ? modelRows.find(row => row.public_model_id === "fallback-model")
      ?? modelRow("fallback-model", "upstream-fallback", "fallback-provider", fallbackEnvelope, { isFallback: 1, baseUrl: "https://fallback.example.net/v1" })
    : fallbackRow;

  const db = {
    prepare(sql) {
      return {
        sql,
        bind(...args) {
          return {
            sql,
            args,
            async first() {
              if (sql.includes("FROM admin_sessions s")) {
                return adminTenant && args[1] === adminTenant
                  ? { tenantId: adminTenant, adminId: "admin-1", role: "owner" }
                  : null;
              }
              if (sql.includes("FROM sessions s JOIN vouchers v")) {
                return { tenantId, voucherId: "voucher-1", deviceHash };
              }
              if (sql.includes("FROM tenants WHERE tenant_id=?1")) {
                return { slug: "seller-one", display_name: "Seller One" };
              }
              if (sql.includes("FROM tenant_models m JOIN tenant_providers p")) {
                if (sql.includes("m.is_fallback=1")) return fallback;
                if (sql.includes("m.is_default=1")) return primary;
                if (args[1] === "primary-model") return primary;
                return null;
              }
              return null;
            },
            async all() {
              if (sql.includes("FROM tenant_providers")) {
                return { results: activeProviders.map(provider_id => ({ provider_id })) };
              }
              if (sql.includes("FROM tenant_models")) {
                return { results: modelRows.length ? modelRows : [
                  { public_model_id: "primary-model", display_name: "Primary", is_default: 1, is_fallback: 0, sort_order: 0 },
                  { public_model_id: "fallback-model", display_name: "Fallback", is_default: 0, is_fallback: 1, sort_order: 1 },
                ] };
              }
              return { results: [] };
            },
            async run() {
              return { meta: { changes: 1 } };
            },
          };
        },
      };
    },
    async batch(statements) {
      batchCalls.push(statements);
      return statements.map(() => ({ meta: { changes: 1 } }));
    },
  };

  return {
    DB: db,
    ADMIN_HMAC_SECRET: "1".repeat(64),
    SESSION_SIGNING_SECRET: signing,
    VOUCHER_PEPPER: "2".repeat(64),
    PROVIDER_ENCRYPTION_ROOT: root,
    batchCalls,
    primary,
    fallback,
    primaryStatus,
  };
}

async function withFetch(mock, callback) {
  const original = globalThis.fetch;
  globalThis.fetch = mock;
  try {
    return await callback();
  } finally {
    globalThis.fetch = original;
  }
}

test("Admin model sync persists one default and one independent fallback in tenant scope", async () => {
  const batchCalls = [];
  const env = await makeEnv({ adminTenant: tenantId, batchCalls });
  const response = await handleTenantRoutes(
    request(`/v2/admin/tenants/${tenantId}/models`, {
      method: "PUT",
      body: {
        models: [
          { public_model_id: "primary-model", provider_id: "primary-provider", upstream_model_id: "upstream-primary", display_name: "Primary", is_default: true },
          { public_model_id: "fallback-model", provider_id: "fallback-provider", upstream_model_id: "upstream-fallback", display_name: "Fallback", is_fallback: true },
        ],
      },
    }),
    env,
    cors,
    now,
  );

  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), {
    saved: 2,
    default_model: "primary-model",
    fallback_model: "fallback-model",
  });
  assert.equal(batchCalls.length, 1);
  assert.match(batchCalls[0][1].sql, /is_default,is_fallback,is_active/);
  assert.equal(batchCalls[0][1].args[0], tenantId);
  assert.equal(batchCalls[0][1].args[5], 1);
  assert.equal(batchCalls[0][1].args[6], 0);
  assert.equal(batchCalls[0][2].args[5], 0);
  assert.equal(batchCalls[0][2].args[6], 1);
});

test("Admin cannot map a model to a disabled or foreign provider", async () => {
  const batchCalls = [];
  const env = await makeEnv({ adminTenant: tenantId, batchCalls, activeProviders: ["primary-provider"] });
  const response = await handleTenantRoutes(
    request(`/v2/admin/tenants/${tenantId}/models`, {
      method: "PUT",
      body: {
        models: [
          { public_model_id: "foreign-model", provider_id: "foreign-provider", upstream_model_id: "model-x", display_name: "Model X" },
        ],
      },
    }),
    env,
    cors,
    now,
  );
  assert.equal(response.status, 409);
  assert.deepEqual(await response.json(), { error: "model_provider_unavailable" });
  assert.equal(batchCalls.length, 0);
});

test("Admin cannot configure more than one fallback model", async () => {
  const batchCalls = [];
  const env = await makeEnv({ adminTenant: tenantId, batchCalls });
  const response = await handleTenantRoutes(
    request(`/v2/admin/tenants/${tenantId}/models`, {
      method: "PUT",
      body: {
        models: [
          { public_model_id: "one", provider_id: "p", upstream_model_id: "one", display_name: "One", is_fallback: true },
          { public_model_id: "two", provider_id: "p", upstream_model_id: "two", display_name: "Two", is_fallback: true },
        ],
      },
    }),
    env,
    cors,
    now,
  );
  assert.equal(response.status, 400);
  assert.deepEqual(await response.json(), { error: "only_one_fallback_model_allowed" });
  assert.equal(batchCalls.length, 0);
});

test("Admin cannot select the same model as both default and fallback", async () => {
  const env = await makeEnv({ adminTenant: tenantId });
  const response = await handleTenantRoutes(
    request(`/v2/admin/tenants/${tenantId}/models`, {
      method: "PUT",
      body: {
        models: [
          { public_model_id: "one", provider_id: "p", upstream_model_id: "one", display_name: "One", is_default: true, is_fallback: true },
        ],
      },
    }),
    env,
    cors,
    now,
  );
  assert.equal(response.status, 400);
  assert.deepEqual(await response.json(), { error: "default_and_fallback_must_be_different" });
});

test("Admin cannot deactivate the configured default model", async () => {
  const env = await makeEnv({ adminTenant: tenantId });
  const response = await handleTenantRoutes(
    request(`/v2/admin/tenants/${tenantId}/models`, {
      method: "PUT",
      body: {
        models: [
          { public_model_id: "one", provider_id: "p", upstream_model_id: "one", display_name: "One", is_default: true, is_active: false },
        ],
      },
    }),
    env,
    cors,
    now,
  );
  assert.equal(response.status, 400);
  assert.deepEqual(await response.json(), { error: "default_model_must_be_active" });
});

test("Buyer model catalog reports tenant default and fallback selections", async () => {
  const env = await makeEnv();
  const response = await handleTenantRoutes(
    request("/v2/client/config", { buyer: true }),
    env,
    cors,
    now,
  );
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.default_model, "primary-model");
  assert.equal(body.fallback_model, "fallback-model");
  assert.equal(body.models.find(item => item.public_model_id === "fallback-model").is_fallback, 1);
});

test("Chat falls back only to the explicitly configured fallback model for the same tenant", async () => {
  const env = await makeEnv();
  const calls = [];
  const response = await withFetch(async (input, init) => {
    calls.push({ url: String(input), init });
    if (String(input).startsWith("https://provider.example.net/")) {
      return new Response(JSON.stringify({ error: "temporary upstream failure" }), { status: 503 });
    }
    return new Response("data: [DONE]\n\n", {
      status: 200,
      headers: { "Content-Type": "text/event-stream" },
    });
  }, () => handleTenantRoutes(
    request("/v2/chat/completions", {
      method: "POST",
      buyer: true,
      body: {
        model: "primary-model",
        messages: [{ role: "user", content: "hello" }],
      },
    }),
    env,
    cors,
    now,
  ));

  assert.equal(response.status, 200);
  assert.equal(response.headers.get("X-Xiao-Active-Model"), "fallback-model");
  assert.equal(response.headers.get("X-Xiao-Fallback-From"), "primary-model");
  assert.equal(calls.length, 2);
  assert.equal(calls[0].url, "https://provider.example.net/v1/chat/completions");
  assert.equal(calls[1].url, "https://fallback.example.net/v1/chat/completions");
  assert.equal(calls[1].init.headers.Authorization, "Bearer fallback-token");
});

test("Chat selects the tenant's configured default when no model ID is supplied", async () => {
  const env = await makeEnv();
  const calls = [];
  const response = await withFetch(async input => {
    calls.push(String(input));
    return new Response("data: [DONE]\\n\\n", { status: 200 });
  }, () => handleTenantRoutes(
    request("/v2/chat/completions", {
      method: "POST",
      buyer: true,
      body: { messages: [{ role: "user", content: "hello" }] },
    }),
    env,
    cors,
    now,
  ));

  assert.equal(response.status, 200);
  assert.equal(response.headers.get("X-Xiao-Active-Model"), "primary-model");
  assert.equal(calls.length, 1);
  assert.equal(calls[0], "https://provider.example.net/v1/chat/completions");
});

test("Chat does not invent a fallback when the tenant has not configured one", async () => {
  const noFallback = await makeEnv({ fallbackRow: null });
  const originalPrepare = noFallback.DB.prepare.bind(noFallback.DB);
  noFallback.DB.prepare = sql => {
    const statement = originalPrepare(sql);
    if (sql.includes("m.is_fallback=1")) {
      return {
        ...statement,
        bind: (...args) => ({
          ...statement.bind(...args),
          async first() { return null; },
        }),
      };
    }
    return statement;
  };

  const calls = [];
  const response = await withFetch(async input => {
    calls.push(String(input));
    return new Response("upstream unavailable", { status: 503 });
  }, () => handleTenantRoutes(
    request("/v2/chat/completions", {
      method: "POST",
      buyer: true,
      body: { model: "primary-model", messages: [{ role: "user", content: "hello" }] },
    }),
    noFallback,
    cors,
    now,
  ));

  assert.equal(response.status, 502);
  assert.equal(calls.length, 1);
});
