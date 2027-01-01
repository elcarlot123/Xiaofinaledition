/** Route-level tests against the real schema: fallback, tenant isolation, key handling, mappings. */
import test from "node:test";
import assert from "node:assert/strict";
import { createDatabase } from "./helpers/sqlite_d1.mjs";
import { encryptTenantSecret, pepperedHash } from "../src/crypto.ts";
import { handleTenantRoutes } from "../src/tenant.ts";

const signing = "d".repeat(64);
const root = "c".repeat(64);
const adminProof = "a".repeat(64);
const buyerToken = "b".repeat(64);
const device = "e".repeat(64);
const providerKeys = { openai: "openai-secret-key", gemini: "gemini-secret-key", claude: "claude-secret-key" };
const hosts = { openai: "https://openai.vendor.net/v1", gemini: "https://gemini.vendor.net/v1beta", claude: "https://claude.vendor.net/v1" };
const types = { openai: "openai_compatible", gemini: "gemini_native", claude: "claude_native" };

async function setup() {
  const { sqlite, DB } = createDatabase();
  const env = { DB, SESSION_SIGNING_SECRET: signing, VOUCHER_PEPPER: "2".repeat(64), PROVIDER_ENCRYPTION_ROOT: root };
  const later = Date.now() + 3_600_000;
  const run = (sql, ...args) => sqlite.prepare(sql).run(...args);

  run("INSERT INTO tenants (tenant_id,slug,display_name,status,created_at_utc_ms,updated_at_utc_ms) VALUES ('tenant_b','tenant-b','B','active',0,0)");
  run("INSERT INTO admin_identities (admin_id,username,status,created_at_utc_ms,updated_at_utc_ms) VALUES ('admin-1','owner-a','active',0,0)");
  run("INSERT INTO tenant_admins (tenant_id,admin_id,role,status,created_at_utc_ms) VALUES ('seller_001','admin-1','owner','active',0)");
  run("INSERT INTO admin_sessions (token_hash,tenant_id,admin_id,expires_at_utc_ms,revoked,created_at_utc_ms) VALUES (?,'seller_001','admin-1',?,0,0)",
    await pepperedHash(adminProof, signing), later);
  run("INSERT INTO buyer_accounts (tenant_id,buyer_id,username,created_at_utc_ms,updated_at_utc_ms) VALUES ('seller_001','buyer','buyer',0,0)");
  run("INSERT INTO vouchers (id,tenant_id,buyer_id,username,voucher_hash,bound_device_hash,expires_at_utc_ms,is_banned,created_at_utc_ms) VALUES ('v1','seller_001','buyer','buyer','hash-1',?,?,0,0)",
    device, later);
  run("INSERT INTO sessions (session_hash,tenant_id,voucher_id,device_hash,expires_at_utc_ms,revoked,created_at_utc_ms) VALUES (?,'seller_001','v1',?,?,0,0)",
    await pepperedHash(buyerToken, signing), device, later);

  for (const [tenant, name] of [["seller_001", "openai"], ["seller_001", "gemini"], ["seller_001", "claude"], ["tenant_b", "openai"]]) {
    const id = tenant === "tenant_b" ? "b-openai" : name;
    const sealed = await encryptTenantSecret(providerKeys[name], root, tenant, id, 1);
    run("INSERT INTO tenant_providers (provider_id,tenant_id,provider_name,base_url,token_ciphertext,token_nonce,token_tag,key_version,metadata_json,status,created_at_utc_ms,updated_at_utc_ms,adapter_type) VALUES (?,?,?,?,?,?,?,1,'{}','active',0,0,?)",
      id, tenant, name, hosts[name], sealed.ciphertext, sealed.nonce, sealed.tag, types[name]);
  }
  const model = (tenant, publicId, provider, isDefault, isFallback) =>
    run("INSERT INTO tenant_models (tenant_id,public_model_id,provider_id,upstream_model_id,display_name,is_default,is_fallback,is_active,sort_order,created_at_utc_ms,updated_at_utc_ms) VALUES (?,?,?,?,?,?,?,1,0,0,0)",
      tenant, publicId, provider, `up-${publicId}`, publicId, isDefault, isFallback);
  model("seller_001", "gem", "gemini", 1, 0);
  model("seller_001", "cla", "claude", 0, 1);
  model("seller_001", "oai", "openai", 0, 0);
  model("tenant_b", "b-only", "b-openai", 1, 0);

  const call = async (path, { method = "GET", body, buyer = false } = {}, upstream) => {
    const calls = [];
    const original = globalThis.fetch;
    globalThis.fetch = async (url, init) => {
      calls.push({ url: String(url), init });
      if (!upstream) throw new Error("unexpected upstream request");
      return upstream(String(url), init);
    };
    try {
      const response = await handleTenantRoutes(new Request("https://worker.vendor.net" + path, {
        method,
        headers: buyer ? { Authorization: `Bearer ${buyerToken}`, "X-Device-ID": device } : { "X-Admin-Proof": adminProof },
        ...(body ? { body: JSON.stringify(body) } : {}),
      }), env, {}, Date.now());
      const text = await response.text();
      return { status: response.status, headers: response.headers, text, calls };
    } finally {
      globalThis.fetch = original;
    }
  };
  const chat = (model, upstream) =>
    call("/v2/chat/completions", { method: "POST", buyer: true, body: { model, messages: [{ role: "user", content: "hi" }] } }, upstream);
  const rows = () => sqlite.prepare("SELECT public_model_id,is_default,is_fallback,is_active FROM tenant_models WHERE tenant_id='seller_001' ORDER BY public_model_id").all()
    .map((r) => `${r.public_model_id}:${r.is_default}${r.is_fallback}${r.is_active}`);
  return { sqlite, call, chat, rows };
}

const event = (value) => new Response(`data: ${JSON.stringify(value)}\n\n`, { status: 200 });
const claudeAnswer = () => new Response(
  `data: ${JSON.stringify({ type: "content_block_delta", delta: { type: "text_delta", text: "dari claude" } })}\n\ndata: {"type":"message_stop"}\n\n`,
);
const models = "/v2/admin/tenants/seller_001/models";

for (const [label, failure] of [
  ["HTTP 503", () => new Response("down", { status: 503 })],
  ["an expired key (401)", () => new Response("bad key", { status: 401 })],
  ["a network error", () => { throw new Error("offline"); }],
  ["an error inside a 200 stream", () => event({ error: { message: "quota" } })],
]) {
  test(`Gemini primary falls back to Claude on ${label}`, async () => {
    const { chat } = await setup();
    const res = await chat("gem", (url) => (url.includes("gemini") ? failure() : claudeAnswer()));
    assert.equal(res.status, 200);
    assert.equal(res.headers.get("X-Xiao-Active-Model"), "cla");
    assert.equal(res.headers.get("X-Xiao-Fallback-From"), "gem");
    assert.match(res.text, /dari claude/);
    assert.deepEqual(res.calls.map((c) => new URL(c.url).host), ["gemini.vendor.net", "claude.vendor.net"]);
    assert.equal(res.calls[1].init.headers["x-api-key"], providerKeys.claude);
    assert.equal(res.calls[1].init.headers["x-goog-api-key"], undefined);
  });
}

test("a bad request is not retried and upstream text is not forwarded", async () => {
  const { chat } = await setup();
  const res = await chat("gem", () => new Response(`bad ${providerKeys.gemini}`, { status: 400 }));
  assert.equal(res.status, 502);
  assert.equal(res.calls.length, 1);
  assert.equal(res.text.includes("secret-key"), false);
});

test("buyers cannot use inactive, unknown or other-tenant models", async () => {
  const { chat, sqlite } = await setup();
  sqlite.exec("UPDATE tenant_models SET is_active=0 WHERE public_model_id='oai'");
  for (const id of ["oai", "b-only", "nope"]) {
    const res = await chat(id);
    assert.equal(res.status, 403, id);
    assert.equal(res.calls.length, 0);
  }
});

test("buyer catalog lists only this tenant's usable models and no credentials", async () => {
  const { call, sqlite } = await setup();
  sqlite.exec("UPDATE tenant_providers SET status='disabled' WHERE provider_id='openai'");
  const res = await call("/v2/client/config", { buyer: true });
  assert.deepEqual(JSON.parse(res.text).models.map((m) => m.public_model_id).sort(), ["cla", "gem"]);
  assert.equal(/vendor\.net|token|secret|upstream|b-only/.test(res.text), false);
});

test("admin provider list never returns key material", async () => {
  const { call } = await setup();
  const res = await call("/v2/admin/tenants/seller_001/providers");
  assert.equal(res.status, 200);
  assert.equal(/secret-key|ciphertext|nonce|token_tag/.test(res.text), false);
});

test("an admin of one tenant cannot touch another tenant", async () => {
  const { call } = await setup();
  assert.equal((await call("/v2/admin/tenants/tenant_b/models")).status, 403);
  assert.equal((await call("/v2/admin/tenants/tenant_b/models/b-only", { method: "DELETE" })).status, 403);
  const stolen = await call(models, { method: "PUT", body: { models: [
    { public_model_id: "x", provider_id: "b-openai", upstream_model_id: "x", display_name: "X" },
  ] } });
  assert.equal(stolen.status, 409);
});

test("discovery uses the native endpoint and leaves mappings alone", async () => {
  const { call, rows } = await setup();
  const before = rows();
  const res = await call("/v2/admin/tenants/seller_001/providers/gemini/discover-models", { method: "POST" },
    () => Response.json({ models: [{ name: "models/new", displayName: "New", supportedGenerationMethods: ["generateContent"] }] }));
  assert.equal(res.status, 200);
  assert.equal(res.calls[0].url, "https://gemini.vendor.net/v1beta/models?pageSize=100");
  assert.equal(res.calls[0].init.headers["x-goog-api-key"], providerKeys.gemini);
  assert.deepEqual(rows(), before);
});

test("saving one mapping keeps the others and moves the default", async () => {
  const { call, rows } = await setup();
  const res = await call(models, { method: "PUT", body: { models: [
    { public_model_id: "oai", provider_id: "openai", upstream_model_id: "up-oai", display_name: "OAI", is_default: true },
  ] } });
  assert.equal(res.status, 200);
  assert.deepEqual(rows(), ["cla:011", "gem:001", "oai:101"]);
});

test("the fallback flag can move from one saved mapping to another", async () => {
  const { call, rows } = await setup();
  const res = await call(models, { method: "PUT", body: { models: [
    { public_model_id: "gem", provider_id: "gemini", upstream_model_id: "up-gem", display_name: "gem", is_fallback: true },
  ] } });
  assert.equal(res.status, 200);
  assert.deepEqual(rows(), ["cla:001", "gem:011", "oai:001"]);
});

test("a provider in use cannot be deleted; an explicit model delete is required", async () => {
  const { call, rows } = await setup();
  const blocked = await call("/v2/admin/tenants/seller_001/providers/openai", { method: "DELETE" });
  assert.equal(blocked.status, 409);
  assert.equal(rows().length, 3);
  assert.equal((await call(`${models}/oai`, { method: "DELETE" })).status, 200);
  assert.equal((await call("/v2/admin/tenants/seller_001/providers/openai", { method: "DELETE" })).status, 200);
  assert.deepEqual(rows(), ["cla:011", "gem:101"]);
});

test("editing a native provider without adapter_type keeps its adapter", async () => {
  const { call, sqlite } = await setup();
  const res = await call("/v2/admin/tenants/seller_001/providers/claude", {
    method: "PUT", body: { provider_name: "Claude", base_url: hosts.claude },
  });
  assert.equal(res.status, 200);
  assert.equal(sqlite.prepare("SELECT adapter_type FROM tenant_providers WHERE provider_id='claude'").get().adapter_type, "claude_native");
});
