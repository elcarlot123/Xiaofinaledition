import {
  decryptRecoveryPayload,
  decryptTenantSecret,
  encryptRecoveryPayload,
  hmacSha256Hex,
  pepperedHash,
  randomHex,
  shortFingerprint,
  timingSafeEqualHex,
} from "./crypto";
import { handleTenantRoutes, validateProviderBaseUrl } from "./tenant";

export interface Env {
  DB: D1Database;
  ZEPHROUTER_API_KEY?: string;
  ZEPHROUTER_BASE_URL?: string;
  ADMIN_HMAC_SECRET: string;
  VOUCHER_PEPPER: string;
  SESSION_SIGNING_SECRET: string;
  VOUCHER_RECOVERY_KEY?: string;
  PROVIDER_ENCRYPTION_ROOT?: string;
  ADMIN_CREDENTIAL_ENCRYPTION_KEY?: string;
  ALLOWED_ORIGIN?: string;
}

const NONCE_TTL_MS = 5 * 60 * 1000;
const CHALLENGE_TTL_MS = 5 * 60 * 1000;
const ADMIN_SESSION_TTL_MS = 30 * 24 * 60 * 60 * 1000;
const ALLOWED_CURRENCIES = new Set(["IDR", "USD"]);
const FORBIDDEN_SECRET_PATTERN = /(AIza[0-9A-Za-z\-_]{20,}|sk-[A-Za-z0-9\-_]{16,}|ghp_[A-Za-z0-9]{20,}|XIAO-[A-Z0-9]{4}-[A-Z0-9]{4}(?:-[A-Z0-9]{4})?)/i;

function corsHeaders(req: Request, env: Env): Record<string, string> {
  const origin = req.headers.get("Origin") ?? "";
  const allowed = env.ALLOWED_ORIGIN?.trim() ?? "";
  const allowOrigin = allowed === "*" ? "*" : (allowed && origin === allowed ? allowed : "");
  if (allowOrigin) {
    return {
      "Access-Control-Allow-Origin": allowOrigin,
      "Access-Control-Allow-Methods": "GET, POST, PUT, DELETE, OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type, Authorization, X-Admin-Proof, X-Device-ID, X-Request-Nonce, X-Request-Timestamp, X-Requested-Model, X-Client-App, Idempotency-Key",
      Vary: "Origin",
    };
  }
  return {};
}

function json(body: unknown, status = 200, extraHeaders: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store", ...extraHeaders },
  });
}

async function parseJsonSafe<T>(req: Request, maxBytes = 1024 * 1024): Promise<T | null> {
  const declaredLength = Number(req.headers.get("Content-Length") ?? "0");
  if (Number.isFinite(declaredLength) && declaredLength > maxBytes) return null;
  const reader = req.body?.getReader();
  if (!reader) return null;
  const chunks: Uint8Array[] = [];
  let total = 0;
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      total += value.byteLength;
      if (total > maxBytes) {
        await reader.cancel();
        return null;
      }
      chunks.push(value);
    }
  } catch {
    return null;
  } finally {
    try { reader.releaseLock(); } catch { /* cancelled or already released */ }
  }
  const bytes = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.byteLength;
  }
  try {
    return JSON.parse(new TextDecoder().decode(bytes)) as T;
  } catch {
    return null;
  }
}

async function consumeNonce(db: D1Database, nonce: string, nowMs: number): Promise<boolean> {
  if (!/^[A-Za-z0-9_-]{12,128}$/.test(nonce)) return false;
  await db.prepare("DELETE FROM used_nonces WHERE expires_at_utc_ms <= ?1").bind(nowMs).run();
  // INSERT OR IGNORE makes replay consumption atomic under concurrent requests.
  const inserted = await db.prepare(
    "INSERT OR IGNORE INTO used_nonces (nonce, expires_at_utc_ms) VALUES (?1, ?2)",
  ).bind(nonce, nowMs + NONCE_TTL_MS).run();
  return (inserted.meta.changes ?? 0) === 1;
}

async function audit(
  db: D1Database,
  eventType: string,
  deviceHash: string,
  detail: string,
  nowMs: number,
): Promise<void> {
  await db
    .prepare(
      "INSERT INTO audit_logs (id, tenant_id, event_type, actor_fingerprint, detail, created_at_utc_ms) VALUES (?1, 'seller_001', ?2, ?3, ?4, ?5)",
    )
    .bind(crypto.randomUUID(), eventType, shortFingerprint(deviceHash), detail, nowMs)
    .run();
}

const ACTIVATION_RATE_WINDOW_MS = 15 * 60 * 1000;

interface ActivationRateLimitRow {
  key_hash: string;
  window_started_at_utc_ms: number;
  attempt_count: number;
}

async function reserveActivationAttempt(db: D1Database, username: string, ip: string, now: number, keySecret: string): Promise<{ limited: boolean; retryAfterSeconds: number; keys: string[] }> {
  const keys = await Promise.all([hmacSha256Hex(keySecret, "activation:user:" + username.toLowerCase()), hmacSha256Hex(keySecret, "activation:ip:" + ip)]);
  await db.batch(keys.map((key) => db.prepare(
    "INSERT INTO activation_rate_limits (key_hash, window_started_at_utc_ms, attempt_count, updated_at_utc_ms) VALUES (?1, ?2, 1, ?2) ON CONFLICT(key_hash) DO UPDATE SET attempt_count = CASE WHEN activation_rate_limits.window_started_at_utc_ms <= ?2 - ?3 THEN 1 ELSE activation_rate_limits.attempt_count + 1 END, window_started_at_utc_ms = CASE WHEN activation_rate_limits.window_started_at_utc_ms <= ?2 - ?3 THEN ?2 ELSE activation_rate_limits.window_started_at_utc_ms END, updated_at_utc_ms = ?2"
  ).bind(key, now, ACTIVATION_RATE_WINDOW_MS)));
  const rows = await db.prepare("SELECT key_hash, window_started_at_utc_ms, attempt_count FROM activation_rate_limits WHERE key_hash IN (?1, ?2)")
    .bind(keys[0], keys[1]).all<ActivationRateLimitRow>();
  const byKey = new Map<string, ActivationRateLimitRow>();
  for (const row of rows.results ?? []) byKey.set(row.key_hash, row);
  const userRow = byKey.get(keys[0]);
  const ipRow = byKey.get(keys[1]);
  const limited = (userRow?.attempt_count ?? 0) > 5 || (ipRow?.attempt_count ?? 0) > 10;
  const retryAt = Math.max(
    (userRow?.attempt_count ?? 0) > 5 ? (userRow?.window_started_at_utc_ms ?? now) + ACTIVATION_RATE_WINDOW_MS : now,
    (ipRow?.attempt_count ?? 0) > 10 ? (ipRow?.window_started_at_utc_ms ?? now) + ACTIVATION_RATE_WINDOW_MS : now,
  );
  return { limited, retryAfterSeconds: Math.max(1, Math.ceil((retryAt - now) / 1000)), keys };
}

async function clearActivationRateLimit(db: D1Database, keys: string[]): Promise<void> {
  await db.prepare("DELETE FROM activation_rate_limits WHERE key_hash IN (?1, ?2)").bind(keys[0], keys[1]).run();
}
async function verifyVoucherSession(req: Request, env: Env): Promise<{ voucherId: string; deviceHash: string; expiresAtUtcMs: number } | null> {
  const auth = req.headers.get("Authorization") ?? "";
  const deviceHash = req.headers.get("X-Device-ID") ?? "";
  if (!auth.startsWith("Bearer ") || deviceHash.length !== 64) return null;
  const token = auth.slice(7).trim();
  const tokenHash = await pepperedHash(token, env.SESSION_SIGNING_SECRET);
  const now = Date.now();

  const row = await env.DB
    .prepare(
      `SELECT s.voucher_id, s.device_hash, s.expires_at_utc_ms, s.revoked, v.is_banned, v.expires_at_utc_ms AS v_exp
       FROM sessions s
       JOIN vouchers v ON v.id = s.voucher_id AND v.tenant_id = s.tenant_id
       JOIN tenants t ON t.tenant_id = v.tenant_id
       WHERE s.session_hash = ?1 AND s.tenant_id = 'seller_001' AND t.status = 'active' AND v.bound_device_hash = s.device_hash`,
    )
    .bind(tokenHash)
    .first<{
      voucher_id: string;
      device_hash: string;
      expires_at_utc_ms: number;
      revoked: number;
      is_banned: number;
      v_exp: number;
    }>();

  if (!row) return null;
  if (row.revoked !== 0 || row.is_banned !== 0) return null;
  if (row.device_hash !== deviceHash) return null;
  if (now >= row.expires_at_utc_ms || now >= row.v_exp) return null;

  return { voucherId: row.voucher_id, deviceHash, expiresAtUtcMs: row.v_exp };
}

async function verifyAdminProof(req: Request, env: Env): Promise<boolean> {
  const rawProof = req.headers.get("X-Admin-Proof")?.trim() ?? "";
  if (rawProof.length < 32) return false;
  const tokenHash = await pepperedHash(rawProof, env.SESSION_SIGNING_SECRET);
  const now = Date.now();
  const row = await env.DB
    .prepare("SELECT expires_at_utc_ms, revoked FROM admin_sessions WHERE token_hash = ?1 AND tenant_id IS NULL AND admin_id IS NULL")
    .bind(tokenHash)
    .first<{ expires_at_utc_ms: number; revoked: number }>();
  if (!row) return false;
  return row.revoked === 0 && now < row.expires_at_utc_ms;
}

const VOUCHER_RECOVERY_TTL_MS = 15 * 60 * 1000;
const VOUCHER_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

interface VoucherIdempotencyRow {
  idempotency_key: string;
  request_hash: string;
  status: string;
  voucher_id: string;
  voucher_hint: string;
  package_id: string;
  response_status: number;
  encrypted_response: string | null;
  created_at_utc_ms: number;
  ciphertext_expires_at_utc_ms: number;
}

function generateVoucherCode(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(8));
  const chars = Array.from(bytes, (value) => VOUCHER_ALPHABET[value % VOUCHER_ALPHABET.length]);
  return "XIAO-" + chars.slice(0, 4).join("") + "-" + chars.slice(4, 8).join("");
}

async function findVoucherIdempotency(env: Env, key: string): Promise<VoucherIdempotencyRow | null> {
  return env.DB.prepare("SELECT idempotency_key, request_hash, status, voucher_id, voucher_hint, package_id, response_status, encrypted_response, created_at_utc_ms, ciphertext_expires_at_utc_ms FROM voucher_idempotency WHERE tenant_id = 'seller_001' AND idempotency_key = ?1").bind(key).first<VoucherIdempotencyRow>();
}

async function replayVoucherCreation(row: VoucherIdempotencyRow, requestHash: string, env: Env, cors: Record<string, string>): Promise<Response> {
  if (row.request_hash !== requestHash) return json({ error: "idempotency_key_conflict" }, 409, cors);
  if (Date.now() >= row.ciphertext_expires_at_utc_ms) {
    return json({ voucher_id: row.voucher_id, voucher_hint: row.voucher_hint, package_id: row.package_id, voucher_code: null, idempotent_replay: true, recovery_expired: true }, 200, cors);
  }
  if (!row.encrypted_response || !env.VOUCHER_RECOVERY_KEY) {
    return json({ error: "recovery_unavailable", voucher_id: row.voucher_id, voucher_hint: row.voucher_hint, package_id: row.package_id, voucher_code: null, idempotent_replay: true, recovery_expired: false }, 500, cors);
  }
  try {
    const aad = row.idempotency_key + ":" + row.request_hash;
    const plaintext = await decryptRecoveryPayload(row.encrypted_response, env.VOUCHER_RECOVERY_KEY, aad);
    if (Date.now() >= row.ciphertext_expires_at_utc_ms) {
      return json({ voucher_id: row.voucher_id, voucher_hint: row.voucher_hint, package_id: row.package_id, voucher_code: null, idempotent_replay: true, recovery_expired: true }, 200, cors);
    }
    const payload = JSON.parse(plaintext) as Record<string, unknown>;
    return json({ ...payload, idempotent_replay: true, recovery_expired: false }, 200, cors);
  } catch {
    return json({ error: "recovery_unavailable", voucher_id: row.voucher_id, voucher_hint: row.voucher_hint, package_id: row.package_id, voucher_code: null, idempotent_replay: true, recovery_expired: false }, 500, cors);
  }
}
async function callUpstreamStream(
  model: string,
  messages: Array<{ role: string; content: string | Array<Record<string, unknown>> }>,
  maxTokens: number,
  env: Env,
): Promise<{ ok: boolean; status: number; body: ReadableStream | null; provider: "openai" }> {
  const baseUrl = validateProviderBaseUrl(env.ZEPHROUTER_BASE_URL);
  const apiKey = (env.ZEPHROUTER_API_KEY ?? "").trim();
  const targetModel = model.trim();
  if (!baseUrl || !apiKey || !targetModel) {
    return { ok: false, status: 503, body: null, provider: "openai" };
  }

  const res = await fetch(`${baseUrl}/chat/completions`, {
    method: "POST",
    redirect: "manual",
    headers: {
      "Content-Type": "application/json",
      Authorization: `Bearer ${apiKey}`,
    },
    body: JSON.stringify({
      model: targetModel,
      stream: true,
      max_tokens: maxTokens,
      messages: messages.map((m) => ({
        role: m.role === "assistant" ? "assistant" : m.role === "system" ? "system" : "user",
        // Preserve OpenAI-compatible multimodal content parts (text/image_url) verbatim.
        content: m.content,
      })),
    }),
  });

  return { ok: res.ok, status: res.status, body: res.body, provider: "openai" };
}

export default {
  async fetch(req: Request, env: Env): Promise<Response> {
    const cors = corsHeaders(req, env);
    if (req.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: cors });
    }

    const url = new URL(req.url);
    const now = Date.now();
    const deviceHash = req.headers.get("X-Device-ID") ?? "";

    if (req.method === "GET" && url.pathname === "/healthz") {
      try {
        await env.DB.prepare("SELECT 1 AS ok").first<{ ok: number }>();
        return json({ ok: true, d1: "ok" }, 200, { ...cors, "Cache-Control": "no-store" });
      } catch {
        return json({ ok: false, d1: "unavailable" }, 503, { ...cors, "Cache-Control": "no-store" });
      }
    }

    const tenantResponse = await handleTenantRoutes(req, env, cors, now);
    if (tenantResponse) return tenantResponse;

    if (req.method === "POST" && url.pathname === "/v1/voucher/activate") {
      if (deviceHash.length !== 64) return json({ error: "Invalid X-Device-ID" }, 400, cors);
      const body = await parseJsonSafe<{ username?: string; voucher_code?: string; nonce?: string }>(req);
      if (typeof body?.username !== "string" || typeof body.voucher_code !== "string" ||
          typeof body.nonce !== "string" || !body.username.trim() ||
          !body.voucher_code.trim() || body.nonce.length < 12 || body.nonce.length > 128) {
        return json({ error: "Malformed request payload" }, 400, cors);
      }
      if (!(await consumeNonce(env.DB, body.nonce, now))) {
        return json({ error: "Replay detected or invalid nonce" }, 409, cors);
      }
      const activationLimit = await reserveActivationAttempt(
        env.DB,
        body.username.trim(),
        req.headers.get("CF-Connecting-IP") ?? "unknown",
        now,
        env.SESSION_SIGNING_SECRET,
      );
      if (activationLimit.limited) {
        return json({ error: "rate_limited" }, 429, {
          ...cors,
          "Retry-After": String(activationLimit.retryAfterSeconds),
        });
      }

      const vHash = await pepperedHash(body.voucher_code, env.VOUCHER_PEPPER);
      const voucher = await env.DB
        .prepare("SELECT * FROM vouchers WHERE tenant_id = 'seller_001' AND voucher_hash = ?1 AND username = ?2 AND EXISTS (SELECT 1 FROM tenants WHERE tenant_id = 'seller_001' AND status = 'active')")
        .bind(vHash, body.username.trim())
        .first<{
          id: string;
          username: string;
          bound_device_hash: string | null;
          expires_at_utc_ms: number;
          is_banned: number;
        }>();

      if (
        !voucher ||
        voucher.is_banned !== 0 ||
        now >= voucher.expires_at_utc_ms ||
        voucher.bound_device_hash !== null
      ) {
        // Keep credential-state details indistinguishable to reduce username/code enumeration.
        return json({ error: "Invalid voucher credentials" }, 401, cors);
      }

      const shortFp = shortFingerprint(deviceHash);
      const rawSession = randomHex(32);
      const sessionHash = await pepperedHash(rawSession, env.SESSION_SIGNING_SECRET);
      let activationBatch: D1Result[];
      try {
        activationBatch = await env.DB.batch([
          env.DB.prepare(
            "UPDATE vouchers SET bound_device_hash = ?1, device_fingerprint_short = ?2, activated_at_utc_ms = ?3 WHERE tenant_id = 'seller_001' AND id = ?4 AND bound_device_hash IS NULL AND activated_at_utc_ms IS NULL AND is_banned=0 AND expires_at_utc_ms>?3 AND EXISTS (SELECT 1 FROM tenants WHERE tenant_id = 'seller_001' AND status = 'active')",
          ).bind(deviceHash, shortFp, now, voucher.id),
          env.DB.prepare(
            "INSERT INTO sessions (session_hash, tenant_id, voucher_id, device_hash, expires_at_utc_ms, revoked, created_at_utc_ms) SELECT ?1, 'seller_001', ?2, ?3, ?4, 0, ?5 WHERE changes()=1",
          ).bind(sessionHash, voucher.id, deviceHash, voucher.expires_at_utc_ms, now),
        ]);
      } catch {
        return json({ error: "Voucher activation failed" }, 503, cors);
      }
      if ((activationBatch[0]?.meta?.changes ?? 0) !== 1 || (activationBatch[1]?.meta?.changes ?? 0) !== 1) {
        return json({ error: "Voucher already activated" }, 409, cors);
      }

      await clearActivationRateLimit(env.DB, activationLimit.keys);
      await audit(env.DB, "VOUCHER_ACTIVATE", deviceHash, `Activated for ${voucher.username}`, now);
      return json({
        session_token: rawSession,
        username: voucher.username,
        voucher_hint: `••••-${body.voucher_code.trim().slice(-4)}`,
        expires_at_utc_ms: voucher.expires_at_utc_ms,
        server_utc_ms: now,
        device_fingerprint_short: shortFp,
      }, 200, cors);
    }

    if (req.method === "POST" && url.pathname === "/v1/voucher/refresh") {
      const session = await verifyVoucherSession(req, env);
      if (!session) return json({ error: "Unauthorized" }, 401, cors);
      // verifyVoucherSession already joined the voucher row and checked its expiry.
      // Reuse that result instead of issuing a second D1 read on every refresh.
      return json({
        server_utc_ms: now,
        expires_at_utc_ms: session.expiresAtUtcMs,
        is_banned: false,
      }, 200, cors);
    }

    if (req.method === "POST" && url.pathname === "/v1/voucher/migrate") {
      if (deviceHash.length !== 64) return json({ error: "Invalid X-Device-ID" }, 400, cors);
      const body = await parseJsonSafe<{ username?: string; migration_code?: string; nonce?: string }>(req);
      if (typeof body?.username !== "string" || typeof body.migration_code !== "string" ||
          typeof body.nonce !== "string" || !body.username.trim() ||
          !body.migration_code.trim() || body.nonce.length < 12 || body.nonce.length > 128) {
        return json({ error: "Malformed request payload" }, 400, cors);
      }
      if (!(await consumeNonce(env.DB, body.nonce, now))) {
        return json({ error: "Replay detected" }, 409, cors);
      }
      const codeHash = await pepperedHash(body.migration_code, env.VOUCHER_PEPPER);
      const mig = await env.DB
        .prepare("SELECT * FROM migration_codes WHERE tenant_id = 'seller_001' AND code_hash = ?1 AND used = 0")
        .bind(codeHash)
        .first<{ voucher_id: string; expires_at_utc_ms: number }>();
      if (!mig || now >= mig.expires_at_utc_ms) return json({ error: "Invalid or expired migration code" }, 403, cors);

      const voucher = await env.DB
        .prepare("SELECT * FROM vouchers WHERE tenant_id = 'seller_001' AND id = ?1 AND username = ?2")
        .bind(mig.voucher_id, body.username.trim())
        .first<{ id: string; username: string; expires_at_utc_ms: number; is_banned: number; bound_device_hash: string | null }>();
      if (!voucher || voucher.is_banned !== 0 || now >= voucher.expires_at_utc_ms || !voucher.bound_device_hash) {
        return json({ error: "Voucher ineligible for migration" }, 403, cors);
      }

      const shortFp = shortFingerprint(deviceHash);
      const rawSession = randomHex(32);
      const sessionHash = await pepperedHash(rawSession, env.SESSION_SIGNING_SECRET);
      let migrationBatch: D1Result[];
      try {
        migrationBatch = await env.DB.batch([
          env.DB.prepare("UPDATE vouchers SET bound_device_hash = ?1, device_fingerprint_short = ?2 WHERE tenant_id = 'seller_001' AND id = ?3 AND bound_device_hash IS NOT NULL AND bound_device_hash <> ?1 AND is_banned=0 AND expires_at_utc_ms>?4 AND EXISTS (SELECT 1 FROM tenants WHERE tenant_id = 'seller_001' AND status = 'active')")
            .bind(deviceHash, shortFp, voucher.id, now),
          env.DB.prepare("UPDATE migration_codes SET used=1 WHERE tenant_id='seller_001' AND code_hash=?1 AND voucher_id=?2 AND used=0 AND expires_at_utc_ms>?3 AND changes()=1")
            .bind(codeHash, voucher.id, now),
          env.DB.prepare("INSERT INTO sessions (session_hash, tenant_id, voucher_id, device_hash, expires_at_utc_ms, revoked, created_at_utc_ms) SELECT ?1, 'seller_001', ?2, ?3, ?4, 0, ?5 WHERE changes()=1")
            .bind(sessionHash, voucher.id, deviceHash, voucher.expires_at_utc_ms, now),
          env.DB.prepare("UPDATE sessions SET revoked=1 WHERE tenant_id='seller_001' AND voucher_id=?1 AND session_hash<>?2 AND EXISTS (SELECT 1 FROM sessions WHERE session_hash=?2 AND revoked=0)")
            .bind(voucher.id, sessionHash),
        ]);
      } catch {
        return json({ error: "Device migration failed" }, 503, cors);
      }
      if (
        (migrationBatch[0]?.meta?.changes ?? 0) !== 1 ||
        (migrationBatch[1]?.meta?.changes ?? 0) !== 1 ||
        (migrationBatch[2]?.meta?.changes ?? 0) !== 1
      ) {
        return json({ error: "Invalid, expired, already-used, or ineligible migration code" }, 409, cors);
      }

      await audit(env.DB, "DEVICE_MIGRATE", deviceHash, `Migrated ${voucher.username}`, now);
      return json({
        session_token: rawSession,
        username: voucher.username,
        voucher_hint: "MIGRATED",
        expires_at_utc_ms: voucher.expires_at_utc_ms,
        server_utc_ms: now,
        device_fingerprint_short: shortFp,
      }, 200, cors);
    }

    if (req.method === "POST" && url.pathname === "/v1/admin/challenge") {
      await env.DB.prepare("DELETE FROM admin_challenges WHERE expires_at_utc_ms <= ?1").bind(now).run();

      const challengeHex = randomHex(64);
      const nonce = randomHex(12);
      const expiresAt = now + CHALLENGE_TTL_MS;
      await env.DB
        .prepare(
          "INSERT INTO admin_challenges (challenge_hex, nonce, expires_at_utc_ms, consumed) VALUES (?1, ?2, ?3, 0)",
        )
        .bind(challengeHex, nonce, expiresAt)
        .run();
      return json({ challenge_hex: challengeHex, nonce, expires_at_utc_ms: expiresAt, server_utc_ms: now }, 200, cors);
    }

    if (req.method === "POST" && url.pathname === "/v1/admin/verify") {
      const body = await parseJsonSafe<{ challenge_hex?: string; hmac_tag_hex?: string; nonce?: string }>(req);
      if (typeof body?.challenge_hex !== "string" || !/^[0-9a-f]{64}$/i.test(body.challenge_hex) ||
          typeof body.hmac_tag_hex !== "string" || !/^[0-9a-f]{64}$/i.test(body.hmac_tag_hex) ||
          typeof body.nonce !== "string" || !/^[0-9a-f]{32}$/i.test(body.nonce)) {
        return json({ error: "Malformed request payload" }, 400, cors);
      }
      const ch = await env.DB
        .prepare("SELECT * FROM admin_challenges WHERE challenge_hex = ?1 AND consumed = 0")
        .bind(body.challenge_hex.trim())
        .first<{ challenge_hex: string; nonce: string; expires_at_utc_ms: number }>();
      if (!ch || ch.nonce !== body.nonce || now >= ch.expires_at_utc_ms) {
        return json({ error: "Invalid or expired challenge" }, 403, cors);
      }

      const expectedTag = await hmacSha256Hex(env.ADMIN_HMAC_SECRET, `${ch.challenge_hex}:${ch.nonce}`);
      if (!timingSafeEqualHex(expectedTag, body.hmac_tag_hex)) {
        await audit(env.DB, "ADMIN_VERIFY_FAIL", deviceHash || "unknown", "HMAC mismatch", now);
        return json({ error: "Invalid HMAC signature" }, 403, cors);
      }

      // Atomically consume the one-time challenge. This conditional UPDATE prevents
      // concurrent requests from reusing the same challenge or nonce.
      const consumed = await env.DB
        .prepare(
          `UPDATE admin_challenges
           SET consumed = 1
           WHERE challenge_hex = ?1
             AND nonce = ?2
             AND consumed = 0
             AND expires_at_utc_ms > ?3`,
        )
        .bind(ch.challenge_hex, ch.nonce, now)
        .run();

      if ((consumed.meta.changes ?? 0) !== 1) {
        return json({ error: "Invalid, expired, or already-used challenge" }, 403, cors);
      }

      const proofToken = randomHex(32);
      const proofTokenHash = await pepperedHash(proofToken, env.SESSION_SIGNING_SECRET);
      const proofExpiresAt = now + ADMIN_SESSION_TTL_MS;
      await env.DB
        .prepare(
          "INSERT INTO admin_sessions (token_hash, expires_at_utc_ms, revoked, created_at_utc_ms) VALUES (?1, ?2, 0, ?3)",
        )
        .bind(proofTokenHash, proofExpiresAt, now)
        .run();

      await audit(env.DB, "ADMIN_LOGIN_OK", deviceHash || "unknown", "Server proof session issued", now);
      return json({
        verified: true,
        admin_proof_token: proofToken,
        expires_at_utc_ms: proofExpiresAt,
        server_utc_ms: now,
      }, 200, cors);
    }

    if (req.method === "GET" && url.pathname === "/v1/admin/session") {
      const rawProof = req.headers.get("X-Admin-Proof")?.trim() ?? "";
      if (rawProof.length < 32) return json({ valid: false }, 401, cors);
      const tokenHash = await pepperedHash(rawProof, env.SESSION_SIGNING_SECRET);
      const session = await env.DB
        .prepare("SELECT expires_at_utc_ms, revoked FROM admin_sessions WHERE token_hash = ?1 AND tenant_id IS NULL AND admin_id IS NULL")
        .bind(tokenHash)
        .first<{ expires_at_utc_ms: number; revoked: number }>();
      if (!session || session.revoked !== 0 || now >= session.expires_at_utc_ms) {
        return json({ valid: false, server_utc_ms: now }, 401, cors);
      }
      return json({
        valid: true,
        expires_at_utc_ms: session.expires_at_utc_ms,
        server_utc_ms: now,
      }, 200, cors);
    }

    if (req.method === "POST" && url.pathname === "/v1/admin/logout") {
      const rawProof = req.headers.get("X-Admin-Proof")?.trim() ?? "";
      if (rawProof.length < 32) return json({ error: "Admin proof required" }, 400, cors);
      const tokenHash = await pepperedHash(rawProof, env.SESSION_SIGNING_SECRET);
      const revoked = await env.DB
        .prepare("UPDATE admin_sessions SET revoked = 1 WHERE token_hash = ?1 AND tenant_id IS NULL AND admin_id IS NULL AND revoked = 0")
        .bind(tokenHash)
        .run();
      await audit(env.DB, "ADMIN_LOGOUT", deviceHash || "unknown", "Admin proof session revoked", now);
      return json({ revoked: (revoked.meta.changes ?? 0) === 1, server_utc_ms: now }, 200, cors);
    }

    if (req.method === "GET" && url.pathname === "/v1/voucher/packages") {
      const rows = await env.DB
        .prepare(
          `SELECT id, name, duration_days, price_idr, currency, quota_note, is_active, sort_order, updated_at_utc_ms
           FROM voucher_packages
           WHERE tenant_id = 'seller_001' AND is_active = 1 AND EXISTS (SELECT 1 FROM tenants WHERE tenant_id = 'seller_001' AND status = 'active')
           ORDER BY sort_order ASC, price_idr ASC`,
        )
        .all<{
          id: string;
          name: string;
          duration_days: number;
          price_idr: number;
          currency: string;
          quota_note: string;
          is_active: number;
          sort_order: number;
          updated_at_utc_ms: number;
        }>();
      const packages = (rows.results ?? []).map((r) => ({
        id: r.id,
        name: r.name,
        duration_days: r.duration_days,
        price_idr: r.price_idr,
        currency: r.currency,
        quota_note: r.quota_note,
        is_active: r.is_active !== 0,
        sort_order: r.sort_order,
        updated_at_utc_ms: r.updated_at_utc_ms,
      }));
      return json({ packages, server_utc_ms: now }, 200, cors);
    }

    if (req.method === "PUT" && url.pathname === "/v1/admin/voucher-packages") {
      if (!(await verifyAdminProof(req, env))) {
        return json({ error: "Admin proof required or expired" }, 401, cors);
      }
      const body = await parseJsonSafe<{
        packages?: Array<{
          id?: string;
          name?: string;
          duration_days?: number;
          price_idr?: number;
          currency?: string;
          quota_note?: string;
          is_active?: boolean;
          sort_order?: number;
        }>;
      }>(req);
      if (!Array.isArray(body?.packages) || body.packages.length > 50 ||
          body.packages.some(item => !item || typeof item !== "object" || Array.isArray(item))) {
        return json({ error: "Invalid packages array (max 50)" }, 400, cors);
      }

      const normalized: Array<{
        id: string;
        name: string;
        duration_days: number;
        price_idr: number;
        currency: string;
        quota_note: string;
        is_active: boolean;
        sort_order: number;
        updated_at_utc_ms: number;
      }> = [];

      for (const item of body.packages) {
        if (typeof item.id !== "string" || typeof item.name !== "string" ||
            (item.currency !== undefined && typeof item.currency !== "string") ||
            (item.quota_note !== undefined && typeof item.quota_note !== "string") ||
            typeof item.duration_days !== "number" || typeof item.price_idr !== "number" ||
            (item.is_active !== undefined && typeof item.is_active !== "boolean") ||
            (item.sort_order !== undefined && (typeof item.sort_order !== "number" || !Number.isInteger(item.sort_order) || item.sort_order < 0))) {
          return json({ error: "Invalid package fields" }, 400, cors);
        }
        const id = item.id.trim().slice(0, 64);
        const name = item.name.trim();
        const duration = item.duration_days;
        const price = item.price_idr;
        const currency = (item.currency ?? "IDR").toUpperCase();
        const note = (item.quota_note ?? "").trim();
        const sortOrder = item.sort_order ?? 0;

        if (!id || !name || name.length > 80) {
          return json({ error: "Package id and name (1..80 chars) required" }, 400, cors);
        }
        if (!Number.isInteger(duration) || duration < 1 || duration > 3650) {
          return json({ error: "duration_days must be integer 1..3650" }, 400, cors);
        }
        if (!Number.isFinite(price) || price <= 0 || price > 1_000_000_000) {
          return json({ error: "price_idr must be > 0" }, 400, cors);
        }
        if (!ALLOWED_CURRENCIES.has(currency)) {
          return json({ error: "Unsupported currency (IDR/USD only)" }, 400, cors);
        }
        if (note.length > 240 || FORBIDDEN_SECRET_PATTERN.test(name) || FORBIDDEN_SECRET_PATTERN.test(note)) {
          return json({ error: "Package metadata must not contain voucher codes or API keys" }, 400, cors);
        }

        normalized.push({
          id,
          name,
          duration_days: duration,
          price_idr: Math.round(price),
          currency,
          quota_note: note,
          is_active: item.is_active !== false,
          sort_order: sortOrder,
          updated_at_utc_ms: now,
        });
      }

      const statements: D1PreparedStatement[] = [
        env.DB.prepare("UPDATE voucher_packages SET is_active=0 WHERE tenant_id = 'seller_001'"),
      ];
      for (const p of normalized) {
        statements.push(
          env.DB
            .prepare(
              `INSERT INTO voucher_packages
               (id, tenant_id, name, duration_days, price_idr, currency, quota_note, is_active, sort_order, updated_at_utc_ms)
               VALUES (?1, 'seller_001', ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)
               ON CONFLICT(tenant_id,id) DO UPDATE SET name=excluded.name,duration_days=excluded.duration_days,price_idr=excluded.price_idr,currency=excluded.currency,quota_note=excluded.quota_note,is_active=excluded.is_active,sort_order=excluded.sort_order,updated_at_utc_ms=excluded.updated_at_utc_ms
               WHERE voucher_packages.tenant_id='seller_001'`,
            )
            .bind(
              p.id,
              p.name,
              p.duration_days,
              p.price_idr,
              p.currency,
              p.quota_note,
              p.is_active ? 1 : 0,
              p.sort_order,
              p.updated_at_utc_ms,
            ),
        );
      }
      await env.DB.batch(statements);
      await audit(env.DB, "ADMIN_PACKAGES_SYNC", deviceHash || "admin", `Saved ${normalized.length} packages`, now);
      return json({ saved: normalized.length, server_utc_ms: now, packages: normalized }, 200, cors);
    }

    if (req.method === "POST" && url.pathname === "/v1/admin/vouchers") {
      if (!(await verifyAdminProof(req, env))) return json({ error: "admin_proof_required" }, 401, cors);

      const idempotencyKey = req.headers.get("Idempotency-Key")?.trim() ?? "";
      if (!/^[A-Za-z0-9._-]{16,64}$/.test(idempotencyKey)) return json({ error: "invalid_idempotency_key" }, 400, cors);
      const body = await parseJsonSafe<Record<string, unknown>>(req);
      if (!body || Object.keys(body).some((key) => key !== "username" && key !== "package_id")) {
        return json({ error: "invalid_payload" }, 400, cors);
      }
      const username = typeof body.username === "string" ? body.username.trim() : "";
      const packageId = typeof body.package_id === "string" ? body.package_id.trim() : "";
      if (!/^[A-Za-z0-9._-]{3,40}$/.test(username) || !/^[A-Za-z0-9._-]{1,64}$/.test(packageId)) {
        return json({ error: "invalid_payload" }, 400, cors);
      }

      const requestHash = await hmacSha256Hex(env.SESSION_SIGNING_SECRET, username + ":" + packageId);
      const existing = await findVoucherIdempotency(env, idempotencyKey);
      if (existing) return replayVoucherCreation(existing, requestHash, env, cors);

      const recoveryKey = env.VOUCHER_RECOVERY_KEY;
      if (!recoveryKey || !/^[0-9a-fA-F]{64}$/.test(recoveryKey)) {
        return json({ error: "recovery_key_misconfigured" }, 500, cors);
      }

      const pkg = await env.DB.prepare("SELECT id, name, duration_days, is_active FROM voucher_packages WHERE tenant_id = 'seller_001' AND id = ?1")
        .bind(packageId).first<{ id: string; name: string; duration_days: number; is_active: number }>();
      if (!pkg) return json({ error: "package_not_found" }, 404, cors);
      if (pkg.is_active !== 1) return json({ error: "package_inactive" }, 409, cors);
      if (!Number.isInteger(pkg.duration_days) || pkg.duration_days < 1 || pkg.duration_days > 3650) {
        return json({ error: "package_changed" }, 409, cors);
      }
      const durationDays = pkg.duration_days;
      const expiresAt = now + durationDays * 86_400_000;
      if (!Number.isSafeInteger(expiresAt)) return json({ error: "voucher_generation_failed" }, 500, cors);

      for (let attempt = 0; attempt < 3; attempt++) {
        const voucherCode = generateVoucherCode();
        const voucherHash = await pepperedHash(voucherCode, env.VOUCHER_PEPPER);
        const voucherId = crypto.randomUUID();
        const voucherHint = voucherCode.slice(-4);
        const ciphertextExpiresAt = now + VOUCHER_RECOVERY_TTL_MS;
        const payload = {
          voucher_id: voucherId, voucher_code: voucherCode, voucher_hint: voucherHint,
          username, package_id: packageId, package_name: pkg.name, duration_days: durationDays,
          created_at_utc_ms: now, expires_at_utc_ms: expiresAt, idempotent_replay: false,
          recovery_expires_at_utc_ms: ciphertextExpiresAt, recovery_expired: false,
        };
        const aad = idempotencyKey + ":" + requestHash;
        const encryptedResponse = await encryptRecoveryPayload(JSON.stringify(payload), recoveryKey, aad);
        try {
          await env.DB.batch([
            env.DB.prepare("INSERT INTO vouchers (id, tenant_id, username, voucher_hash, bound_device_hash, device_fingerprint_short, expires_at_utc_ms, is_banned, created_at_utc_ms, activated_at_utc_ms, package_id) VALUES (?1, 'seller_001', ?2, ?3, NULL, NULL, ?4 + (SELECT duration_days * 86400000 FROM voucher_packages WHERE tenant_id = 'seller_001' AND id = ?5 AND is_active = 1 AND duration_days = ?6), 0, ?4, NULL, ?5)")
              .bind(voucherId, username, voucherHash, now, packageId, durationDays),
            env.DB.prepare("INSERT INTO voucher_idempotency (idempotency_key, tenant_id, request_hash, status, voucher_id, voucher_hint, package_id, response_status, encrypted_response, created_at_utc_ms, ciphertext_expires_at_utc_ms, ciphertext_purged_at_utc_ms) VALUES (?1, 'seller_001', ?2, 'completed', ?3, ?4, ?5, 201, ?6, ?7, ?8, NULL)")
              .bind(idempotencyKey, requestHash, voucherId, voucherHint, packageId, encryptedResponse, now, ciphertextExpiresAt),
            env.DB.prepare("INSERT INTO audit_logs (id, tenant_id, event_type, actor_fingerprint, detail, created_at_utc_ms) VALUES (?1, 'seller_001', 'ADMIN_VOUCHER_CREATE', ?2, ?3, ?4)")
              .bind(crypto.randomUUID(), shortFingerprint(deviceHash || "admin"), "Created voucher for package " + packageId, now),
          ]);
          if (Date.now() >= ciphertextExpiresAt) {
            return json({ voucher_id: voucherId, voucher_hint: voucherHint, package_id: packageId, voucher_code: null, idempotent_replay: false, recovery_expired: true }, 200, cors);
          }
          return json(payload, 201, cors);
        } catch {
          const winner = await findVoucherIdempotency(env, idempotencyKey);
          if (winner) return replayVoucherCreation(winner, requestHash, env, cors);
          const latestPackage = await env.DB.prepare("SELECT id, is_active, duration_days FROM voucher_packages WHERE tenant_id = 'seller_001' AND id = ?1")
            .bind(packageId).first<{ id: string; is_active: number; duration_days: number }>();
          if (!latestPackage) return json({ error: "package_not_found" }, 404, cors);
          if (latestPackage.is_active !== 1) return json({ error: "package_inactive" }, 409, cors);
          if (latestPackage.duration_days !== durationDays) return json({ error: "package_changed" }, 409, cors);
          // Otherwise retry a fresh CSPRNG voucher code after a unique-hash collision.
        }
      }
      return json({ error: "voucher_generation_failed" }, 500, cors);
    }
    if (req.method === "POST" && url.pathname === "/v1/chat/stream") {
      const session = await verifyVoucherSession(req, env);
      if (!session) return json({ error: "Unauthorized or device mismatch" }, 401, cors);
      const contentLength = Number(req.headers.get("Content-Length") || "0");
      if (contentLength > 9 * 1024 * 1024) return json({ error: "Request payload too large (9 MB limit)" }, 413, cors);

      const body = await parseJsonSafe<{
        model?: string;
        messages?: Array<{ role: string; content: string | Array<Record<string, unknown>> }>;
        max_tokens?: number;
        compact_mode?: boolean;
      }>(req, 9 * 1024 * 1024);
      if (!body || !Array.isArray(body.messages) || body.messages.length === 0 || body.messages.length > 100) {
        return json({ error: "Messages array required" }, 400, cors);
      }
      if (body.model !== undefined && (typeof body.model !== "string" || !body.model.trim() || body.model.length > 160)) {
        return json({ error: "Invalid model" }, 400, cors);
      }
      if (body.max_tokens !== undefined && (!Number.isInteger(body.max_tokens) || body.max_tokens < 1)) {
        return json({ error: "Invalid max_tokens" }, 400, cors);
      }
      if (new TextEncoder().encode(JSON.stringify(body)).length > 9 * 1024 * 1024) {
        return json({ error: "Request payload too large (9 MB limit)" }, 413, cors);
      }

      // Bound multimodal payloads before forwarding; attachment bytes are never logged or stored.
      let imageCount = 0;
      let textBytes = 0;
      for (const message of body.messages) {
        if (!message || typeof message !== "object" || Array.isArray(message) ||
            typeof message.role !== "string" || !["system", "user", "assistant"].includes(message.role)) {
          return json({ error: "Invalid message role" }, 400, cors);
        }
        if (typeof message.content === "string") {
          textBytes += new TextEncoder().encode(message.content).length;
          continue;
        }
        if (!Array.isArray(message.content)) return json({ error: "Invalid message content" }, 400, cors);
        for (const part of message.content) {
          if (!part || typeof part !== "object") return json({ error: "Invalid content part" }, 400, cors);
          const item = part as Record<string, unknown>;
          if (item.type === "text" && typeof item.text === "string") {
            textBytes += new TextEncoder().encode(item.text).length;
          } else if (item.type === "image_url" && item.image_url && typeof item.image_url === "object") {
            imageCount++;
            const imageUrl = (item.image_url as Record<string, unknown>).url;
            if (typeof imageUrl !== "string" || !/^data:image\/(jpeg|png|webp);base64,[A-Za-z0-9+/=]+$/.test(imageUrl) || imageUrl.length > 7 * 1024 * 1024) {
              return json({ error: "Invalid or oversized image attachment" }, 413, cors);
            }
          } else {
            return json({ error: "Unsupported content part" }, 400, cors);
          }
        }
      }
      if (imageCount > 4 || textBytes > 1024 * 1024) {
        return json({ error: "Attachment limits exceeded" }, 413, cors);
      }

      let relayEnv: Env = env;
      const legacyProvider = await env.DB.prepare(
        "SELECT provider_id,base_url,token_ciphertext,token_nonce,token_tag,key_version FROM tenant_providers WHERE tenant_id = 'seller_001' AND provider_id = 'provider_legacy_zephrouter' AND status = 'active'",
      ).first<{provider_id:string;base_url:string;token_ciphertext:string;token_nonce:string;token_tag:string;key_version:number}>();
      if (legacyProvider) {
        if (!env.PROVIDER_ENCRYPTION_ROOT) return json({ error: "provider_encryption_key_missing" }, 503, cors);
        try {
          const token = await decryptTenantSecret(
            {ciphertext:legacyProvider.token_ciphertext,nonce:legacyProvider.token_nonce,tag:legacyProvider.token_tag},
            env.PROVIDER_ENCRYPTION_ROOT,"seller_001",legacyProvider.provider_id,legacyProvider.key_version,
          );
          relayEnv = {...env,ZEPHROUTER_API_KEY:token,ZEPHROUTER_BASE_URL:legacyProvider.base_url};
        } catch {
          return json({ error: "provider_decryption_failed" }, 503, cors);
        }
      } else {
        // Do not silently route to a global/default ZephRouter credential.
        // Legacy streaming is available only after an explicit legacy-provider import.
        return json({ error: "provider_not_configured" }, 503, cors);
      }

      const requestedModel = typeof body.model === "string" ? body.model.trim() : "";
      if (!requestedModel || requestedModel.length > 160) return json({ error: "model_required" }, 400, cors);
      const maxTokens = Math.max(1, Math.min(
        Number.isInteger(body.max_tokens) ? Number(body.max_tokens) : (body.compact_mode ? 512 : 2048),
        4096,
      ));

      let activeModel = requestedModel;
      const fallbackFrom: string | null = null;
      const upstream = await callUpstreamStream(requestedModel, body.messages, maxTokens, relayEnv);

      if (!upstream.ok || !upstream.body) {
        return json({ error: `Upstream relay status ${upstream.status}` }, upstream.status === 429 ? 429 : 502, cors);
      }

      const provider = upstream.provider;
      const upstreamBody = upstream.body;
      const stream = new ReadableStream({
        async start(controller) {
          const reader = upstreamBody.getReader();
          const decoder = new TextDecoder();
          const encoder = new TextEncoder();
          let carry = "";
          let sentFallbackBadge = false;
          const processLine = (line: string): void => {
            const trimmed = line.trim();
            if (!trimmed.startsWith("data:")) return;
            const raw = trimmed.slice(5).trim();
            if (!raw || raw === "[DONE]") return;
            try {
              const parsed = JSON.parse(raw);
              const delta = provider === "openai"
                ? (parsed?.choices?.[0]?.delta?.content ?? "")
                : (parsed?.candidates?.[0]?.content?.parts?.[0]?.text ?? "");
              if (typeof delta !== "string") return;
              if (delta || (fallbackFrom && !sentFallbackBadge)) {
                const payload = {
                  delta,
                  active_model: activeModel,
                  fallback_from: fallbackFrom && !sentFallbackBadge ? fallbackFrom : null,
                  done: false,
                };
                if (fallbackFrom) sentFallbackBadge = true;
                controller.enqueue(encoder.encode(`data: ${JSON.stringify(payload)}\n\n`));
              }
            } catch {
              // Ignore non-JSON heartbeat lines.
            }
          };
          try {
            while (true) {
              const { value, done } = await reader.read();
              if (done) break;
              carry += decoder.decode(value, { stream: true });
              const lines = carry.split("\n");
              carry = lines.pop() ?? "";
              for (const line of lines) processLine(line);
            }
            carry += decoder.decode();
            if (carry.trim()) processLine(carry);
            controller.enqueue(encoder.encode("data: [DONE]\n\n"));
          } catch {
            try { await reader.cancel(); } catch { /* upstream already closed */ }
          } finally {
            try { reader.releaseLock(); } catch { /* reader already released */ }
            try { controller.close(); } catch { /* client cancelled the stream */ }
          }
        },
      });

      return new Response(stream, {
        headers: {
          "Content-Type": "text/event-stream; charset=utf-8",
          "Cache-Control": "no-store, no-cache, must-revalidate",
          Connection: "keep-alive",
          ...cors,
        },
      });
    }

    return json({ error: "Not found" }, 404, cors);
  },

  async scheduled(_event: ScheduledController, env: Env): Promise<void> {
    const now = Date.now();
    await env.DB.prepare("UPDATE voucher_idempotency SET encrypted_response = NULL, status = 'purged', ciphertext_purged_at_utc_ms = ?1 WHERE encrypted_response IS NOT NULL AND ciphertext_expires_at_utc_ms <= ?1").bind(now).run();
    await env.DB.prepare("DELETE FROM activation_rate_limits WHERE updated_at_utc_ms <= ?1").bind(now - 24 * 60 * 60 * 1000).run();
  },
};
