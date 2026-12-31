import test from "node:test";
import assert from "node:assert/strict";
import * as workerModule from "../src/index.ts";

const worker = workerModule.default?.default ?? workerModule.default ?? workerModule;

const deviceHash = "a".repeat(64);
const now = Date.now();

function makeEnv(batchChanges = [1, 1, 1, 1]) {
  const batches = [];
  const standaloneRuns = [];
  const preparedReads = [];
  const db = {
    prepare(sql) {
      return {
        bind(...args) {
          return {
            sql,
            args,
            async first() {
              preparedReads.push(sql);
              if (sql.includes("SELECT nonce FROM used_nonces")) return null;
              if (sql.includes("FROM migration_codes WHERE tenant_id = 'seller_001'")) {
                return { voucher_id: "voucher-legacy", expires_at_utc_ms: now + 600000 };
              }
              if (sql.includes("FROM vouchers WHERE tenant_id = 'seller_001' AND id = ?1")) {
                return {
                  id: "voucher-legacy",
                  username: "buyer",
                  expires_at_utc_ms: now + 86400000,
                  is_banned: 0,
                  bound_device_hash: "b".repeat(64),
                };
              }
              return null;
            },
            async run() {
              standaloneRuns.push(sql);
              return { meta: { changes: 1 } };
            },
            async all() { return { results: [] }; },
          };
        },
      };
    },
    async batch(statements) {
      batches.push(statements);
      return statements.map((_, index) => ({ meta: { changes: batchChanges[index] ?? 0 } }));
    },
  };
  return {
    DB: db,
    batches,
    standaloneRuns,
    preparedReads,
    env: {
      DB: db,
      ADMIN_HMAC_SECRET: "c".repeat(64),
      VOUCHER_PEPPER: "d".repeat(64),
      SESSION_SIGNING_SECRET: "e".repeat(64),
      DEFAULT_MODEL: "zr/qwen3-coder-30b",
      FALLBACK_MODEL: "zr/deepseek-v4.1-flash",
      PROVIDER_HOST_ALLOWLIST: "api.zephrouter.com",
    },
  };
}

function migrationRequest() {
  return new Request("https://worker.test/v1/voucher/migrate", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-Device-ID": deviceHash,
    },
    body: JSON.stringify({
      username: "buyer",
      migration_code: "XIAO-MIG-ONE-TIME",
      nonce: "unique-migration-nonce-123",
    }),
  });
}

test("legacy migration consumes its code atomically with voucher rebind and session issuance", async () => {
  const state = makeEnv();
  const response = await worker.fetch(migrationRequest(), state.env);
  assert.equal(response.status, 200);
  assert.equal(state.batches.length, 1);
  const statements = state.batches[0];
  assert.match(statements[0].sql, /UPDATE vouchers SET bound_device_hash/);
  assert.match(statements[1].sql, /UPDATE migration_codes SET used=1/);
  assert.match(statements[1].sql, /changes\(\)=1/);
  assert.match(statements[2].sql, /INSERT INTO sessions/);
  assert.match(statements[2].sql, /WHERE changes\(\)=1/);
  assert.match(statements[3].sql, /UPDATE sessions SET revoked=1/);
  assert.equal(state.standaloneRuns.some(sql => /UPDATE migration_codes SET used=1/.test(sql)), false);
});

test("legacy migration reports conflict when voucher rebind did not win the conditional update", async () => {
  const state = makeEnv([0, 0, 0, 0]);
  const response = await worker.fetch(migrationRequest(), state.env);
  assert.equal(response.status, 409);
  assert.equal(state.batches.length, 1);
  assert.equal(state.standaloneRuns.some(sql => /UPDATE migration_codes SET used=1/.test(sql)), false);
});


test("legacy migration rejects non-string fields with 400 instead of throwing", async () => {
  const state = makeEnv();
  const response = await worker.fetch(new Request("https://worker.test/v1/voucher/migrate", {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-Device-ID": deviceHash },
    body: JSON.stringify({
      username: 42,
      migration_code: "XIAO-MIG-ONE-TIME",
      nonce: "unique-migration-nonce-456",
    }),
  }), state.env);
  assert.equal(response.status, 400);
  assert.equal(state.batches.length, 0);
});

test("legacy admin verify rejects malformed HMAC field types with 400", async () => {
  const state = makeEnv();
  const response = await worker.fetch(new Request("https://worker.test/v1/admin/verify", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      challenge_hex: 123,
      hmac_tag_hex: "a".repeat(64),
      nonce: "b".repeat(32),
    }),
  }), state.env);
  assert.equal(response.status, 400);
  assert.equal(state.batches.length, 0);
});

test("legacy admin session endpoint only accepts platform sessions without tenant or admin membership", async () => {
  const state = makeEnv();
  const response = await worker.fetch(new Request("https://worker.test/v1/admin/session", {
    method: "GET",
    headers: { "X-Admin-Proof": "a".repeat(64) },
  }), state.env);
  assert.equal(response.status, 401);
  assert.match(state.preparedReads.join("\n"), /tenant_id IS NULL AND admin_id IS NULL/);
});

test("legacy admin logout revokes only platform sessions", async () => {
  const state = makeEnv();
  const response = await worker.fetch(new Request("https://worker.test/v1/admin/logout", {
    method: "POST",
    headers: { "X-Admin-Proof": "a".repeat(64) },
  }), state.env);
  assert.equal(response.status, 200);
  const update = state.standaloneRuns.find(sql => sql.startsWith("UPDATE admin_sessions"));
  assert.match(update, /tenant_id IS NULL AND admin_id IS NULL/);
});
