import {
  decryptAdminCredential,
  decryptRecoveryPayload,
  decryptTenantSecret,
  encryptAdminCredential,
  encryptRecoveryPayload,
  encryptTenantSecret,
  hmacSha256Hex,
  pepperedHash,
  randomHex,
  timingSafeEqualHex,
} from "./crypto";

export interface TenantEnv {
  DB: D1Database;
  SESSION_SIGNING_SECRET: string;
  VOUCHER_PEPPER: string;
  VOUCHER_RECOVERY_KEY?: string;
  PROVIDER_ENCRYPTION_ROOT?: string;
  ADMIN_CREDENTIAL_ENCRYPTION_KEY?: string;
  ZEPHROUTER_API_KEY?: string;
  ZEPHROUTER_BASE_URL?: string;
}

const ADMIN_TTL = 30 * 24 * 60 * 60 * 1000;
const CHALLENGE_TTL = 5 * 60 * 1000;
const MIGRATION_CODE_TTL = 15 * 60 * 1000;
const NONCE_TTL_MS = 5 * 60 * 1000;
const VOUCHER_RECOVERY_TTL_MS = 15 * 60 * 1000;
const LEGACY_TENANT = "seller_001";
const ACTIVATION_RATE_WINDOW_MS = 15 * 60 * 1000;

const UPSTREAM_HEADER_TIMEOUT_MS = 30_000;
const DISCOVERY_TIMEOUT_MS = 10_000;
const DEFAULT_MAX_JSON_BYTES = 1_048_576;
const CHAT_MAX_JSON_BYTES = 9 * 1024 * 1024;
const D1_IN_CLAUSE_CHUNK_SIZE = 50;

const RATE_LIMIT_MAX_USER = 5;
const RATE_LIMIT_MAX_IP = 10;
const ADMIN_CHALLENGE_RATE_MAX_IP = 20;
const ADMIN_VERIFY_RATE_MAX_CHALLENGE = 3;
const ADMIN_VERIFY_RATE_MAX_IP = 10;
const ADMIN_VERIFY_RATE_MAX_ADMIN = 10;
const CHAT_RATE_MAX_VOUCHER = 60;
const CHAT_RATE_MAX_TENANT = 600;

const NONCE_PATTERN = /^[A-Za-z0-9_-]{12,128}$/;
const DEVICE_HASH_PATTERN = /^[0-9a-f]{64}$/i;
const HEX_64_PATTERN = /^[0-9a-f]{64}$/i;
const HEX_32_PATTERN = /^[0-9a-f]{32}$/i;
const CHALLENGE_ID_PATTERN = /^[A-Za-z0-9._-]{1,128}$/;
const TENANT_SLUG_PATTERN = /^[a-z0-9][a-z0-9-]{2,39}$/;
const ADMIN_USERNAME_PATTERN = /^[a-z0-9][a-z0-9._-]{2,39}$/;
const BUYER_USERNAME_PATTERN = /^[A-Za-z0-9._-]{3,40}$/;
const PACKAGE_ID_PATTERN = /^[A-Za-z0-9._-]{1,64}$/;
const PUBLIC_MODEL_ID_PATTERN = /^[a-zA-Z0-9._-]{1,80}$/;
const IDEMPOTENCY_KEY_PATTERN = /^[A-Za-z0-9._-]{16,64}$/;
const PROVIDER_NAME_PATTERN = /^[A-Za-z0-9][A-Za-z0-9 ._-]{1,39}$/;
const FORBIDDEN_SECRET_PATTERN = /(AIza[0-9A-Za-z\-_]{20,}|sk-[A-Za-z0-9\-_]{16,}|ghp_[A-Za-z0-9]{20,}|XIAO-[A-Z0-9]{4}-[A-Z0-9]{4}(?:-[A-Z0-9]{4})?)/i;
const FORBIDDEN_METADATA_KEY_PATTERN = /token|secret|password|authorization|api[_-]?key/i;

interface RateLimitRow {
  key_hash: string;
  window_started_at_utc_ms: number;
  attempt_count: number;
}

interface VoucherIdempotencyRow {
  request_hash: string;
  encrypted_response: string | null;
  ciphertext_expires_at_utc_ms: number;
  voucher_id: string;
  voucher_hint: string;
  package_id: string;
}

interface AdminChallengeRow {
  challenge_id: string;
  challenge_hex: string;
  nonce: string;
  tenant_id: string;
  admin_id: string;
  expires_at_utc_ms: number;
  credential_ciphertext: string;
  credential_nonce: string;
  credential_tag: string;
  key_version: number;
  tenant_status: string | null;
  membership_status: string | null;
  identity_status: string | null;
}

type JsonParseResult<T> =
  | { ok: true; data: T }
  | { ok: false; reason: "too_large" | "invalid" };

function reply(body: unknown, status = 200, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...headers,
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
    },
  });
}

async function parseJsonLimited<T>(
  req: Request,
  maxBytes = DEFAULT_MAX_JSON_BYTES,
): Promise<JsonParseResult<T>> {
  const declaredRaw = req.headers.get("Content-Length");
  if (declaredRaw !== null) {
    const declaredLength = Number(declaredRaw);
    if (Number.isFinite(declaredLength) && declaredLength > maxBytes) {
      return { ok: false, reason: "too_large" };
    }
  }
  const reader = req.body?.getReader();
  if (!reader) return { ok: false, reason: "invalid" };
  const chunks: Uint8Array[] = [];
  let totalBytes = 0;
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      if (!value) continue;
      totalBytes += value.byteLength;
      if (totalBytes > maxBytes) {
        try { await reader.cancel(); } catch { /* stream already closed */ }
        return { ok: false, reason: "too_large" };
      }
      chunks.push(value);
    }
  } catch {
    return { ok: false, reason: "invalid" };
  } finally {
    try { reader.releaseLock(); } catch { /* stream already cancelled or released */ }
  }
  const bytes = new Uint8Array(totalBytes);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.byteLength;
  }
  try {
    const parsed: unknown = JSON.parse(new TextDecoder().decode(bytes));
    if (parsed === null || typeof parsed !== "object" || Array.isArray(parsed)) {
      return { ok: false, reason: "invalid" };
    }
    return { ok: true, data: parsed as T };
  } catch {
    return { ok: false, reason: "invalid" };
  }
}

async function readJsonResponseLimited(
  response: Response,
  maxBytes = DEFAULT_MAX_JSON_BYTES,
): Promise<unknown | null> {
  const declaredRaw = response.headers.get("Content-Length");
  if (declaredRaw !== null) {
    const declaredLength = Number(declaredRaw);
    if (Number.isFinite(declaredLength) && declaredLength > maxBytes) {
      try { await response.body?.cancel(); } catch { /* ignore */ }
      return null;
    }
  }
  const reader = response.body?.getReader();
  if (!reader) return null;
  const chunks: Uint8Array[] = [];
  let totalBytes = 0;
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      if (!value) continue;
      totalBytes += value.byteLength;
      if (totalBytes > maxBytes) {
        try { await reader.cancel(); } catch { /* ignore */ }
        return null;
      }
      chunks.push(value);
    }
  } catch {
    return null;
  } finally {
    try { reader.releaseLock(); } catch { /* stream already cancelled */ }
  }
  const bytes = new Uint8Array(totalBytes);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.byteLength;
  }
  try {
    return JSON.parse(new TextDecoder().decode(bytes)) as unknown;
  } catch {
    return null;
  }
}

async function consumeNonce(db: D1Database, nonce: string, now: number): Promise<boolean> {
  if (typeof nonce !== "string" || !NONCE_PATTERN.test(nonce)) return false;
  await db.prepare("DELETE FROM used_nonces WHERE expires_at_utc_ms<=?1").bind(now).run();
  const nonceResult = await db
    .prepare("INSERT OR IGNORE INTO used_nonces (nonce,expires_at_utc_ms) VALUES (?1,?2)")
    .bind(nonce, now + NONCE_TTL_MS)
    .run();
  return (nonceResult.meta.changes ?? 0) === 1;
}

async function isRateLimitExceeded(
  env: TenantEnv,
  keyHash: string,
  maxAttempts: number,
  now: number,
): Promise<{ limited: boolean; retryAfterSeconds: number }> {
  const row = await env.DB
    .prepare("SELECT key_hash,window_started_at_utc_ms,attempt_count FROM activation_rate_limits WHERE key_hash=?1")
    .bind(keyHash)
    .first<RateLimitRow>();
  if (!row || row.window_started_at_utc_ms <= now - ACTIVATION_RATE_WINDOW_MS) {
    return { limited: false, retryAfterSeconds: 0 };
  }
  if (row.attempt_count >= maxAttempts) {
    const retryAt = row.window_started_at_utc_ms + ACTIVATION_RATE_WINDOW_MS;
    return { limited: true, retryAfterSeconds: Math.max(1, Math.ceil((retryAt - now) / 1000)) };
  }
  return { limited: false, retryAfterSeconds: 0 };
}

async function incrementRateLimitKey(
  env: TenantEnv,
  keyHash: string,
  now: number,
): Promise<RateLimitRow | null> {
  await env.DB
    .prepare(
      "INSERT INTO activation_rate_limits (key_hash,window_started_at_utc_ms,attempt_count,updated_at_utc_ms) VALUES (?1,?2,1,?2) ON CONFLICT(key_hash) DO UPDATE SET attempt_count=CASE WHEN activation_rate_limits.window_started_at_utc_ms<=?2-?3 THEN 1 ELSE activation_rate_limits.attempt_count+1 END,window_started_at_utc_ms=CASE WHEN activation_rate_limits.window_started_at_utc_ms<=?2-?3 THEN ?2 ELSE activation_rate_limits.window_started_at_utc_ms END,updated_at_utc_ms=?2",
    )
    .bind(keyHash, now, ACTIVATION_RATE_WINDOW_MS)
    .run();
  return env.DB
    .prepare("SELECT key_hash,window_started_at_utc_ms,attempt_count FROM activation_rate_limits WHERE key_hash=?1")
    .bind(keyHash)
    .first<RateLimitRow>();
}

async function reserveRateLimitPair(
  env: TenantEnv,
  namespace: string,
  subject: string,
  ip: string,
  now: number,
): Promise<{ limited: boolean; retryAfterSeconds: number; keys: string[] }> {
  const keys = await Promise.all([
    hmacSha256Hex(env.SESSION_SIGNING_SECRET, `${namespace}:user:${subject.toLowerCase()}`),
    hmacSha256Hex(env.SESSION_SIGNING_SECRET, `${namespace}:ip:${ip}`),
  ]);
  await env.DB.batch(
    keys.map((key) =>
      env.DB
        .prepare(
          "INSERT INTO activation_rate_limits (key_hash,window_started_at_utc_ms,attempt_count,updated_at_utc_ms) VALUES (?1,?2,1,?2) ON CONFLICT(key_hash) DO UPDATE SET attempt_count=CASE WHEN activation_rate_limits.window_started_at_utc_ms<=?2-?3 THEN 1 ELSE activation_rate_limits.attempt_count+1 END,window_started_at_utc_ms=CASE WHEN activation_rate_limits.window_started_at_utc_ms<=?2-?3 THEN ?2 ELSE activation_rate_limits.window_started_at_utc_ms END,updated_at_utc_ms=?2",
        )
        .bind(key, now, ACTIVATION_RATE_WINDOW_MS),
    ),
  );
  const rows = await env.DB
    .prepare("SELECT key_hash,window_started_at_utc_ms,attempt_count FROM activation_rate_limits WHERE key_hash IN (?1,?2)")
    .bind(keys[0], keys[1])
    .all<RateLimitRow>();
  const byKey = new Map((rows.results ?? []).map((row) => [row.key_hash, row]));
  const userRow = byKey.get(keys[0]);
  const ipRow = byKey.get(keys[1]);
  const userLimited = (userRow?.attempt_count ?? 0) > RATE_LIMIT_MAX_USER;
  const ipLimited = (ipRow?.attempt_count ?? 0) > RATE_LIMIT_MAX_IP;
  const retryAt = Math.max(
    userLimited ? (userRow?.window_started_at_utc_ms ?? now) + ACTIVATION_RATE_WINDOW_MS : now,
    ipLimited ? (ipRow?.window_started_at_utc_ms ?? now) + ACTIVATION_RATE_WINDOW_MS : now,
  );
  return {
    limited: userLimited || ipLimited,
    retryAfterSeconds: Math.max(1, Math.ceil((retryAt - now) / 1000)),
    keys,
  };
}

async function clearRateLimitKeys(env: TenantEnv, keys: string[]): Promise<void> {
  if (keys.length === 0) return;
  const placeholders = keys.map((_, index) => `?${index + 1}`).join(",");
  await env.DB
    .prepare(`DELETE FROM activation_rate_limits WHERE key_hash IN (${placeholders})`)
    .bind(...keys)
    .run();
}

/** Counts one chat request against the voucher and tenant quota of the current window. */
export async function reserveChatQuota(
  env: Pick<TenantEnv, "DB" | "SESSION_SIGNING_SECRET">,
  tenantId: string,
  voucherId: string,
  now: number,
): Promise<{ limited: boolean; retryAfterSeconds: number }> {
  const take = async (subject: string, maximum: number) => {
    const key = await hmacSha256Hex(env.SESSION_SIGNING_SECRET, `chat:${subject}`);
    const row = await incrementRateLimitKey(env as TenantEnv, key, now);
    const limited = (row?.attempt_count ?? 0) > maximum;
    const retryAt = (row?.window_started_at_utc_ms ?? now) + ACTIVATION_RATE_WINDOW_MS;
    return { limited, retryAfterSeconds: limited ? Math.max(1, Math.ceil((retryAt - now) / 1000)) : 0 };
  };
  // The tenant counter only moves when the voucher is still within its own quota,
  // so one buyer cannot use up the quota of the whole tenant.
  const voucher = await take(`voucher:${tenantId}:${voucherId}`, CHAT_RATE_MAX_VOUCHER);
  if (voucher.limited) return voucher;
  return take(`tenant:${tenantId}`, CHAT_RATE_MAX_TENANT);
}

/**
 * Validate a tenant-admin supplied public provider URL.
 *
 * Provider hosts are configured per tenant; they are not restricted to a
 * platform-wide ZephRouter hostname allowlist. Literal IPs and reserved
 * local/internal DNS suffixes are rejected here. Every provider fetch must
 * also use redirect:"manual" so a public provider cannot redirect to an
 * internal target. Note: DNS rebinding verification awaits isolated lab testing.
 */
export function validateProviderBaseUrl(value: unknown, _legacyAllowlistRaw?: string): string | null {
  if (typeof value !== "string" || value.length > 300) return null;
  try {
    const u = new URL(value);
    const host = u.hostname.toLowerCase().replace(/\.$/, "");
    const validHostname = /^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)(?:\.(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?))+$/;
    const reservedSuffixes = [
      ".localhost", ".local", ".internal", ".test", ".invalid", ".example",
      ".home", ".lan", ".corp", ".intranet", ".onion", ".arpa", ".localdomain",
    ];
    if (u.protocol !== "https:" || u.username || u.password || (u.port && u.port !== "443")) return null;
    if (!host || host.length > 253 || !validHostname.test(host) || /^[0-9.]+$/.test(host) || host.includes(":")) return null;
    if (reservedSuffixes.some((suffix) => host === suffix.slice(1) || host.endsWith(suffix))) return null;
    if (host === "metadata.google.internal") return null;
    u.hostname = host;
    u.hash = "";
    u.search = "";
    return u.toString().replace(/\/$/, "");
  } catch {
    return null;
  }
}

function validatedOrigin(value: unknown): string | null {
  const url = validateProviderBaseUrl(value);
  return url ? new URL(url).origin : null;
}

function validateMetadataJson(metadata: unknown): string | null {
  const value = metadata === undefined ? {} : metadata;
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  try {
    const serialized = JSON.stringify(value);
    if (!serialized || serialized.length > 4000) return null;
    if (FORBIDDEN_METADATA_KEY_PATTERN.test(serialized) || FORBIDDEN_SECRET_PATTERN.test(serialized)) {
      return null;
    }
    return serialized;
  } catch {
    return null;
  }
}

async function platformAuthorized(req: Request, env: TenantEnv, now = Date.now()): Promise<boolean> {
  const proof = req.headers.get("X-Admin-Proof")?.trim() ?? "";
  if (proof.length < 32 || proof.length > 256 || !env.SESSION_SIGNING_SECRET?.trim()) return false;
  const hash = await pepperedHash(proof, env.SESSION_SIGNING_SECRET);
  const row = await env.DB
    .prepare("SELECT expires_at_utc_ms, revoked FROM admin_sessions WHERE token_hash=?1 AND admin_id IS NULL AND tenant_id IS NULL")
    .bind(hash)
    .first<{ expires_at_utc_ms: number; revoked: number }>();
  return !!row && row.revoked === 0 && now < row.expires_at_utc_ms;
}

interface AdminContext {
  tenantId: string;
  adminId: string;
  role: string;
}

async function tenantAdmin(req: Request, env: TenantEnv, tenantId: string): Promise<AdminContext | null> {
  const proof = req.headers.get("X-Admin-Proof")?.trim() ?? "";
  if (!tenantId || proof.length < 32 || proof.length > 256 || !env.SESSION_SIGNING_SECRET?.trim()) return null;
  const tokenHash = await pepperedHash(proof, env.SESSION_SIGNING_SECRET);
  return env.DB
    .prepare(
      `SELECT s.tenant_id AS tenantId, s.admin_id AS adminId, m.role AS role
       FROM admin_sessions s
       JOIN tenant_admins m ON m.tenant_id=s.tenant_id AND m.admin_id=s.admin_id
       JOIN tenants t ON t.tenant_id=s.tenant_id
       JOIN admin_identities a ON a.admin_id=s.admin_id
       WHERE s.token_hash=?1 AND s.tenant_id=?2 AND s.revoked=0 AND s.expires_at_utc_ms>?3
         AND m.status='active' AND a.status='active' AND t.status='active'`,
    )
    .bind(tokenHash, tenantId, Date.now())
    .first<AdminContext>();
}

function canWrite(role: string): boolean {
  return role === "owner" || role === "admin" || role === "operator";
}

async function auditTenant(
  env: TenantEnv,
  tenantId: string,
  event: string,
  detail: string,
  actorFingerprint = "admin",
): Promise<void> {
  await env.DB
    .prepare(
      "INSERT INTO audit_logs (id, tenant_id, event_type, actor_fingerprint, detail, created_at_utc_ms) VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
    )
    .bind(crypto.randomUUID(), tenantId, event, actorFingerprint, detail.slice(0, 240), Date.now())
    .run();
}

async function getBuyer(
  req: Request,
  env: TenantEnv,
): Promise<{ tenantId: string; voucherId: string; deviceHash: string; sessionHash: string; username: string } | null> {
  const auth = req.headers.get("Authorization") ?? "";
  const deviceHash = req.headers.get("X-Device-ID") ?? "";
  if (!auth.startsWith("Bearer ") || !DEVICE_HASH_PATTERN.test(deviceHash) || !env.SESSION_SIGNING_SECRET?.trim()) {
    return null;
  }
  const token = auth.slice(7).trim();
  if (token.length < 32 || token.length > 256) return null;
  const tokenHash = await pepperedHash(token, env.SESSION_SIGNING_SECRET);
  return env.DB
    .prepare(
      `SELECT v.tenant_id AS tenantId, v.id AS voucherId, s.device_hash AS deviceHash,
              s.session_hash AS sessionHash, v.username AS username
       FROM sessions s JOIN vouchers v ON v.id=s.voucher_id AND v.tenant_id=s.tenant_id
       JOIN tenants t ON t.tenant_id=v.tenant_id
       WHERE s.session_hash=?1 AND s.tenant_id=v.tenant_id AND s.device_hash=?2 AND v.bound_device_hash=s.device_hash
         AND s.revoked=0 AND s.expires_at_utc_ms>?3 AND v.expires_at_utc_ms>?3
         AND v.is_banned=0 AND t.status='active'`,
    )
    .bind(tokenHash, deviceHash, Date.now())
    .first<{ tenantId: string; voucherId: string; deviceHash: string; sessionHash: string; username: string }>();
}

// Renewal alone may authenticate an expired buyer session. The stored bearer token
// and device binding are still required; all other buyer routes use getBuyer().
async function getBuyerForRenewal(req: Request, env: TenantEnv): Promise<{ tenantId: string; voucherId: string; deviceHash: string; sessionHash: string; username: string } | null> {
  const auth = req.headers.get("Authorization") ?? "";
  const deviceHash = req.headers.get("X-Device-ID") ?? "";
  if (!auth.startsWith("Bearer ") || !DEVICE_HASH_PATTERN.test(deviceHash) || !env.SESSION_SIGNING_SECRET?.trim()) return null;
  const token = auth.slice(7).trim();
  if (token.length < 32 || token.length > 256) return null;
  const tokenHash = await pepperedHash(token, env.SESSION_SIGNING_SECRET);
  return env.DB.prepare(
    `SELECT v.tenant_id AS tenantId, v.id AS voucherId, s.device_hash AS deviceHash,
            s.session_hash AS sessionHash, v.username AS username
     FROM sessions s JOIN vouchers v ON v.id=s.voucher_id AND v.tenant_id=s.tenant_id
     JOIN tenants t ON t.tenant_id=v.tenant_id
     WHERE s.session_hash=?1 AND s.tenant_id=v.tenant_id AND s.device_hash=?2 AND v.bound_device_hash=s.device_hash
       AND s.revoked=0 AND v.is_banned=0 AND t.status='active'`,
  ).bind(tokenHash, deviceHash).first<{ tenantId: string; voucherId: string; deviceHash: string; sessionHash: string; username: string }>();
}
async function findTenantVoucherIdempotency(
  env: TenantEnv,
  tenantId: string,
  idemKey: string,
): Promise<VoucherIdempotencyRow | null> {
  return env.DB
    .prepare(
      "SELECT request_hash,encrypted_response,ciphertext_expires_at_utc_ms,voucher_id,voucher_hint,package_id FROM voucher_idempotency WHERE idempotency_key=?1 AND tenant_id=?2",
    )
    .bind(idemKey, tenantId)
    .first<VoucherIdempotencyRow>();
}

async function replayTenantVoucherCreation(
  row: VoucherIdempotencyRow,
  idemKey: string,
  requestHash: string,
  recoveryKey: string,
  cors: Record<string, string>,
): Promise<Response> {
  if (row.request_hash !== requestHash) return reply({ error: "idempotency_key_conflict" }, 409, cors);
  if (Date.now() >= row.ciphertext_expires_at_utc_ms) {
    return reply(
      {
        voucher_id: row.voucher_id,
        voucher_hint: row.voucher_hint,
        package_id: row.package_id,
        voucher_code: null,
        idempotent_replay: true,
        recovery_expired: true,
      },
      200,
      cors,
    );
  }
  if (!row.encrypted_response) {
    return reply(
      {
        error: "recovery_unavailable",
        voucher_id: row.voucher_id,
        voucher_hint: row.voucher_hint,
        package_id: row.package_id,
        voucher_code: null,
        idempotent_replay: true,
        recovery_expired: false,
      },
      500,
      cors,
    );
  }
  try {
    const plaintext = await decryptRecoveryPayload(
      row.encrypted_response,
      recoveryKey,
      `${idemKey}:${requestHash}`,
    );
    if (Date.now() >= row.ciphertext_expires_at_utc_ms) {
      return reply(
        {
          voucher_id: row.voucher_id,
          voucher_hint: row.voucher_hint,
          package_id: row.package_id,
          voucher_code: null,
          idempotent_replay: true,
          recovery_expired: true,
        },
        200,
        cors,
      );
    }
    const payload = JSON.parse(plaintext) as Record<string, unknown>;
    return reply({ ...payload, idempotent_replay: true, recovery_expired: false }, 200, cors);
  } catch {
    return reply(
      {
        error: "recovery_unavailable",
        voucher_id: row.voucher_id,
        voucher_hint: row.voucher_hint,
        package_id: row.package_id,
        voucher_code: null,
        idempotent_replay: true,
        recovery_expired: false,
      },
      500,
      cors,
    );
  }
}

async function fetchProviderStatusesChunked(
  env: TenantEnv,
  tenantId: string,
  providerIds: string[],
): Promise<Map<string, string>> {
  const uniqueIds = [...new Set(providerIds)];
  const statusById = new Map<string, string>();
  for (let i = 0; i < uniqueIds.length; i += D1_IN_CLAUSE_CHUNK_SIZE) {
    const chunk = uniqueIds.slice(i, i + D1_IN_CLAUSE_CHUNK_SIZE);
    const placeholders = chunk.map((_, index) => `?${index + 2}`).join(",");
    const rows = await env.DB
      .prepare(`SELECT provider_id, status FROM tenant_providers WHERE tenant_id=?1 AND provider_id IN (${placeholders})`)
      .bind(tenantId, ...chunk)
      .all<{ provider_id: string; status: string }>();
    for (const row of rows.results ?? []) {
      statusById.set(row.provider_id, row.status);
    }
  }
  return statusById;
}

export async function handleTenantRoutes(
  req: Request,
  env: TenantEnv,
  cors: Record<string, string>,
  now: number,
): Promise<Response | null> {
  const url = new URL(req.url);
  const path = url.pathname;
  const clientIp = req.headers.get("CF-Connecting-IP") ?? "unknown";

  if (path === "/v2/platform/tenants" && req.method === "GET") {
    if (!(await platformAuthorized(req, env, now))) return reply({ error: "platform_admin_required" }, 401, cors);
    const rows = await env.DB
      .prepare("SELECT tenant_id,slug,display_name,status,created_at_utc_ms,updated_at_utc_ms FROM tenants ORDER BY created_at_utc_ms")
      .all();
    return reply({ tenants: rows.results ?? [] }, 200, cors);
  }

  if (path === "/v2/platform/tenants" && req.method === "POST") {
    if (!(await platformAuthorized(req, env, now))) return reply({ error: "platform_admin_required" }, 401, cors);
    const parsed = await parseJsonLimited<{ slug?: unknown; display_name?: unknown }>(req);
    if (!parsed.ok) {
      return reply(
        { error: parsed.reason === "too_large" ? "payload_too_large" : "invalid_tenant" },
        parsed.reason === "too_large" ? 413 : 400,
        cors,
      );
    }
    const slug = typeof parsed.data.slug === "string" ? parsed.data.slug.trim().toLowerCase() : "";
    const name = typeof parsed.data.display_name === "string" ? parsed.data.display_name.trim() : "";
    if (!TENANT_SLUG_PATTERN.test(slug) || !name || name.length > 80) {
      return reply({ error: "invalid_tenant" }, 400, cors);
    }
    const id = crypto.randomUUID();
    try {
      await env.DB
        .prepare("INSERT INTO tenants (tenant_id,slug,display_name,status,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,?3,'active',?4,?4)")
        .bind(id, slug, name, now)
        .run();
    } catch {
      return reply({ error: "tenant_slug_conflict" }, 409, cors);
    }
    await auditTenant(env, id, "TENANT_CREATED", `Tenant ${slug} created`, "platform_admin");
    return reply({ tenant: { tenant_id: id, slug, display_name: name, status: "active" } }, 201, cors);
  }

  if (path === "/v2/platform/legacy-provider/import" && req.method === "POST") {
    if (!(await platformAuthorized(req, env, now))) return reply({ error: "platform_admin_required" }, 401, cors);
    if (
      !env.PROVIDER_ENCRYPTION_ROOT ||
      !HEX_64_PATTERN.test(env.PROVIDER_ENCRYPTION_ROOT) ||
      !env.ZEPHROUTER_API_KEY?.trim() ||
      !env.ZEPHROUTER_BASE_URL?.trim()
    ) {
      return reply({ error: "legacy_provider_secrets_missing" }, 503, cors);
    }
    const baseUrl = validateProviderBaseUrl(env.ZEPHROUTER_BASE_URL);
    if (!baseUrl) return reply({ error: "legacy_provider_url_invalid" }, 400, cors);
    const tenant = await env.DB
      .prepare("SELECT tenant_id FROM tenants WHERE tenant_id=?1 AND status='active'")
      .bind(LEGACY_TENANT)
      .first();
    if (!tenant) return reply({ error: "legacy_tenant_missing" }, 409, cors);
    const providerId = "provider_legacy_zephrouter";
    const sealed = await encryptTenantSecret(
      env.ZEPHROUTER_API_KEY.trim(),
      env.PROVIDER_ENCRYPTION_ROOT,
      LEGACY_TENANT,
      providerId,
      1,
    );
    await env.DB
      .prepare(
        "INSERT INTO tenant_providers (provider_id,tenant_id,provider_name,base_url,token_ciphertext,token_nonce,token_tag,key_version,status,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,'ZephRouter',?3,?4,?5,?6,1,'active',?7,?7) ON CONFLICT(tenant_id,provider_id) DO UPDATE SET base_url=excluded.base_url,token_ciphertext=excluded.token_ciphertext,token_nonce=excluded.token_nonce,token_tag=excluded.token_tag,key_version=1,updated_at_utc_ms=excluded.updated_at_utc_ms,status='active'",
      )
      .bind(providerId, LEGACY_TENANT, baseUrl, sealed.ciphertext, sealed.nonce, sealed.tag, now)
      .run();
    await auditTenant(
      env,
      LEGACY_TENANT,
      "LEGACY_PROVIDER_IMPORTED",
      "ZephRouter imported into Xiao Official tenant",
      "platform_admin",
    );
    return reply(
      {
        imported: true,
        tenant_id: LEGACY_TENANT,
        provider_id: providerId,
        provider_name: "ZephRouter",
        base_url: baseUrl,
        plaintext_token_returned: false,
      },
      200,
      cors,
    );
  }

  const tenantStatus = path.match(/^\/v2\/platform\/tenants\/([^/]+)\/status$/);
  if (tenantStatus && req.method === "POST") {
    if (!(await platformAuthorized(req, env, now))) return reply({ error: "platform_admin_required" }, 401, cors);
    const parsed = await parseJsonLimited<{ status?: unknown }>(req);
    const status = parsed.ok ? parsed.data.status : undefined;
    if (status !== "active" && status !== "suspended") return reply({ error: "invalid_status" }, 400, cors);
    const tenantId = tenantStatus[1];
    const tenant = await env.DB
      .prepare("SELECT tenant_id FROM tenants WHERE tenant_id=?1")
      .bind(tenantId)
      .first();
    if (!tenant) return reply({ error: "tenant_not_found" }, 404, cors);
    const statements = [
      env.DB
        .prepare("UPDATE tenants SET status=?1,updated_at_utc_ms=?2 WHERE tenant_id=?3")
        .bind(status, now, tenantId),
    ];
    if (status === "suspended") {
      statements.push(
        env.DB.prepare("UPDATE sessions SET revoked=1 WHERE tenant_id=?1").bind(tenantId),
        env.DB.prepare("UPDATE admin_sessions SET revoked=1 WHERE tenant_id=?1").bind(tenantId),
      );
    }
    await env.DB.batch(statements);
    await auditTenant(env, tenantId, "TENANT_STATUS_CHANGED", `Tenant status set to ${status}`, "platform_admin");
    return reply({ tenant_id: tenantId, status }, 200, cors);
  }

  const adminProvision = path.match(/^\/v2\/platform\/tenants\/([^/]+)\/admins$/);
  if (adminProvision && req.method === "POST") {
    if (!(await platformAuthorized(req, env, now))) return reply({ error: "platform_admin_required" }, 401, cors);
    if (!env.ADMIN_CREDENTIAL_ENCRYPTION_KEY || !HEX_64_PATTERN.test(env.ADMIN_CREDENTIAL_ENCRYPTION_KEY)) {
      return reply({ error: "admin_credential_key_missing" }, 503, cors);
    }
    const tenantId = adminProvision[1];
    const parsed = await parseJsonLimited<{ username?: unknown; role?: unknown }>(req);
    if (!parsed.ok) {
      return reply(
        { error: parsed.reason === "too_large" ? "payload_too_large" : "invalid_admin" },
        parsed.reason === "too_large" ? 413 : 400,
        cors,
      );
    }
    const username = typeof parsed.data.username === "string" ? parsed.data.username.trim().toLowerCase() : "";
    const role = parsed.data.role === undefined ? "admin" : parsed.data.role;
    if (
      !ADMIN_USERNAME_PATTERN.test(username) ||
      typeof role !== "string" ||
      !["owner", "admin", "operator", "viewer"].includes(role)
    ) {
      return reply({ error: "invalid_admin" }, 400, cors);
    }
    const tenant = await env.DB
      .prepare("SELECT tenant_id FROM tenants WHERE tenant_id=?1 AND status='active'")
      .bind(tenantId)
      .first();
    if (!tenant) return reply({ error: "tenant_not_found" }, 404, cors);
    const identity = await env.DB
      .prepare("SELECT admin_id, status FROM admin_identities WHERE username=?1")
      .bind(username)
      .first<{ admin_id: string; status: string }>();
    if (identity && identity.status !== "active") {
      return reply({ error: "admin_identity_disabled" }, 409, cors);
    }
    const adminId = identity?.admin_id ?? crypto.randomUUID();
    const existingMembership = await env.DB
      .prepare("SELECT 1 FROM tenant_admins WHERE tenant_id=?1 AND admin_id=?2")
      .bind(tenantId, adminId)
      .first();
    if (existingMembership) return reply({ error: "admin_already_assigned" }, 409, cors);
    const credential = randomHex(32);
    const envelope = await encryptAdminCredential(
      credential,
      env.ADMIN_CREDENTIAL_ENCRYPTION_KEY,
      tenantId,
      adminId,
    );
    try {
      await env.DB.batch([
        env.DB
          .prepare("INSERT OR IGNORE INTO admin_identities (admin_id,username,status,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,'active',?3,?3)")
          .bind(adminId, username, now),
        env.DB
          .prepare("INSERT INTO tenant_admins (tenant_id,admin_id,role,status,created_at_utc_ms) VALUES (?1,?2,?3,'active',?4) ON CONFLICT(tenant_id,admin_id) DO UPDATE SET role=excluded.role,status='active'")
          .bind(tenantId, adminId, role, now),
        env.DB
          .prepare("INSERT INTO tenant_admin_credentials (tenant_id,admin_id,credential_ciphertext,credential_nonce,credential_tag,key_version,updated_at_utc_ms) VALUES (?1,?2,?3,?4,?5,1,?6) ON CONFLICT(tenant_id,admin_id) DO UPDATE SET credential_ciphertext=excluded.credential_ciphertext,credential_nonce=excluded.credential_nonce,credential_tag=excluded.credential_tag,key_version=1,updated_at_utc_ms=excluded.updated_at_utc_ms")
          .bind(tenantId, adminId, envelope.ciphertext, envelope.nonce, envelope.tag, now),
      ]);
    } catch {
      return reply({ error: "admin_provision_failed" }, 409, cors);
    }
    await auditTenant(
      env,
      tenantId,
      "ADMIN_PROVISIONED",
      `Provisioned admin ${adminId} with role ${role}`,
      "platform_admin",
    );
    return reply(
      {
        admin_id: adminId,
        username,
        tenant_id: tenantId,
        role,
        admin_hmac_secret: credential,
        warning: "Credential is shown once. Store it securely; it is not returned again.",
      },
      201,
      cors,
    );
  }

  if (path === "/v2/admin/auth/challenge" && req.method === "POST") {
    if (
      !env.ADMIN_CREDENTIAL_ENCRYPTION_KEY ||
      !HEX_64_PATTERN.test(env.ADMIN_CREDENTIAL_ENCRYPTION_KEY) ||
      !env.SESSION_SIGNING_SECRET?.trim()
    ) {
      return reply({ error: "admin_credential_key_missing" }, 503, cors);
    }
    // Rate limit per IP only so an attacker knowing a username cannot lock out the real admin.
    const challengeIpKey = await hmacSha256Hex(
      env.SESSION_SIGNING_SECRET,
      `admin-v2-challenge:ip:${clientIp}`,
    );
    const challengeRate = await incrementRateLimitKey(env, challengeIpKey, now);
    if ((challengeRate?.attempt_count ?? 0) > ADMIN_CHALLENGE_RATE_MAX_IP) {
      const retryAt = (challengeRate?.window_started_at_utc_ms ?? now) + ACTIVATION_RATE_WINDOW_MS;
      const retryAfterSeconds = Math.max(1, Math.ceil((retryAt - now) / 1000));
      return reply(
        { error: "admin_auth_rate_limited", retry_after_seconds: retryAfterSeconds },
        429,
        { ...cors, "Retry-After": String(retryAfterSeconds) },
      );
    }

    const parsed = await parseJsonLimited<{ tenant_id?: unknown; username?: unknown }>(req);
    if (!parsed.ok) {
      return reply(
        { error: parsed.reason === "too_large" ? "payload_too_large" : "invalid_payload" },
        parsed.reason === "too_large" ? 413 : 400,
        cors,
      );
    }
    const tenantId = typeof parsed.data.tenant_id === "string" ? parsed.data.tenant_id.trim() : "";
    const username = typeof parsed.data.username === "string" ? parsed.data.username.trim().toLowerCase() : "";
    if (!tenantId || tenantId.length > 128 || !ADMIN_USERNAME_PATTERN.test(username)) {
      return reply({ error: "invalid_payload" }, 400, cors);
    }
    await env.DB
      .prepare("DELETE FROM tenant_admin_challenges WHERE expires_at_utc_ms<=?1")
      .bind(now)
      .run();

    const row = await env.DB
      .prepare(
        `SELECT i.admin_id
         FROM admin_identities i
         JOIN tenant_admins m ON m.admin_id=i.admin_id
         JOIN tenant_admin_credentials c ON c.admin_id=i.admin_id AND c.tenant_id=m.tenant_id
         JOIN tenants t ON t.tenant_id=m.tenant_id
         WHERE i.username=?1 AND m.tenant_id=?2 AND i.status='active' AND m.status='active' AND t.status='active'`,
      )
      .bind(username, tenantId)
      .first<{ admin_id: string }>();

    const challenge = randomHex(32);
    const nonce = randomHex(16);
    const expires = now + CHALLENGE_TTL;
    const id = crypto.randomUUID();

    // Anti-enumeration: always respond with the same 200 payload shape; only persist real challenges.
    if (row) {
      await env.DB
        .prepare(
          "INSERT INTO tenant_admin_challenges (challenge_id,challenge_hex,nonce,tenant_id,admin_id,expires_at_utc_ms,consumed,created_at_utc_ms) VALUES (?1,?2,?3,?4,?5,?6,0,?7)",
        )
        .bind(id, challenge, nonce, tenantId, row.admin_id, expires, now)
        .run();
    }
    return reply(
      { challenge_id: id, challenge_hex: challenge, nonce, expires_at_utc_ms: expires, server_utc_ms: now },
      200,
      cors,
    );
  }

  if (path === "/v2/admin/auth/verify" && req.method === "POST") {
    if (
      !env.ADMIN_CREDENTIAL_ENCRYPTION_KEY ||
      !HEX_64_PATTERN.test(env.ADMIN_CREDENTIAL_ENCRYPTION_KEY) ||
      !env.SESSION_SIGNING_SECRET?.trim()
    ) {
      return reply({ error: "admin_credential_key_missing" }, 503, cors);
    }
    const parsed = await parseJsonLimited<{
      challenge_id?: unknown;
      challenge_hex?: unknown;
      nonce?: unknown;
      hmac_tag_hex?: unknown;
    }>(req);
    if (!parsed.ok) {
      return reply(
        { error: parsed.reason === "too_large" ? "payload_too_large" : "invalid_payload" },
        parsed.reason === "too_large" ? 413 : 400,
        cors,
      );
    }
    const challengeId = typeof parsed.data.challenge_id === "string" ? parsed.data.challenge_id.trim() : "";
    const challengeHexRaw = typeof parsed.data.challenge_hex === "string" ? parsed.data.challenge_hex.trim() : "";
    const nonceRaw = typeof parsed.data.nonce === "string" ? parsed.data.nonce.trim() : "";
    const hmacTagHexRaw = typeof parsed.data.hmac_tag_hex === "string" ? parsed.data.hmac_tag_hex.trim() : "";
    if (
      !CHALLENGE_ID_PATTERN.test(challengeId) ||
      !HEX_64_PATTERN.test(challengeHexRaw) ||
      !HEX_32_PATTERN.test(nonceRaw) ||
      !HEX_64_PATTERN.test(hmacTagHexRaw)
    ) {
      return reply({ error: "invalid_payload" }, 400, cors);
    }
    const challengeHex = challengeHexRaw.toLowerCase();
    const nonce = nonceRaw.toLowerCase();
    const hmacTagHex = hmacTagHexRaw.toLowerCase();

    const [ipKey, chKey] = await Promise.all([
      hmacSha256Hex(env.SESSION_SIGNING_SECRET, `admin-v2-verify:ip:${clientIp}`),
      hmacSha256Hex(env.SESSION_SIGNING_SECRET, `admin-v2-verify:ch:${challengeId}`),
    ]);
    const [ipLimit, chLimit] = await Promise.all([
      isRateLimitExceeded(env, ipKey, ADMIN_VERIFY_RATE_MAX_IP, now),
      isRateLimitExceeded(env, chKey, ADMIN_VERIFY_RATE_MAX_CHALLENGE, now),
    ]);
    if (ipLimit.limited || chLimit.limited) {
      const retryAfterSeconds = Math.max(ipLimit.retryAfterSeconds, chLimit.retryAfterSeconds);
      return reply(
        { error: "rate_limited", retry_after_seconds: retryAfterSeconds },
        429,
        { ...cors, "Retry-After": String(retryAfterSeconds) },
      );
    }

    const row = await env.DB
      .prepare(
        `SELECT c.challenge_id,c.challenge_hex,c.nonce,c.tenant_id,c.admin_id,c.expires_at_utc_ms,
                e.credential_ciphertext,e.credential_nonce,e.credential_tag,e.key_version,
                t.status AS tenant_status,m.status AS membership_status,a.status AS identity_status
         FROM tenant_admin_challenges c
         JOIN tenant_admin_credentials e ON e.tenant_id=c.tenant_id AND e.admin_id=c.admin_id
         LEFT JOIN tenants t ON t.tenant_id=c.tenant_id
         LEFT JOIN tenant_admins m ON m.tenant_id=c.tenant_id AND m.admin_id=c.admin_id
         LEFT JOIN admin_identities a ON a.admin_id=c.admin_id
         WHERE c.challenge_id=?1 AND c.challenge_hex=?2 AND c.nonce=?3
           AND c.consumed=0 AND c.expires_at_utc_ms>?4`,
      )
      .bind(challengeId, challengeHex, nonce, now)
      .first<AdminChallengeRow>();
    if (!row) {
      await Promise.all([
        incrementRateLimitKey(env, ipKey, now),
        incrementRateLimitKey(env, chKey, now),
      ]);
      return reply({ error: "challenge_invalid" }, 403, cors);
    }

    const adminKey = await hmacSha256Hex(
      env.SESSION_SIGNING_SECRET,
      `admin-v2-verify:admin:${row.tenant_id}:${row.admin_id}:${clientIp}`,
    );
    const adminLimit = await isRateLimitExceeded(env, adminKey, ADMIN_VERIFY_RATE_MAX_ADMIN, now);
    if (adminLimit.limited) {
      await auditTenant(
        env,
        row.tenant_id,
        "ADMIN_VERIFY_RATE_LIMITED",
        `Rate limit exceeded for admin ${row.admin_id}`,
      );
      return reply(
        { error: "rate_limited", retry_after_seconds: adminLimit.retryAfterSeconds },
        429,
        { ...cors, "Retry-After": String(adminLimit.retryAfterSeconds) },
      );
    }

    let secret: string;
    try {
      secret = await decryptAdminCredential(
        {
          ciphertext: row.credential_ciphertext,
          nonce: row.credential_nonce,
          tag: row.credential_tag,
        },
        env.ADMIN_CREDENTIAL_ENCRYPTION_KEY,
        row.tenant_id,
        row.admin_id,
      );
    } catch {
      return reply({ error: "admin_credential_unavailable" }, 503, cors);
    }

    const expected = await hmacSha256Hex(secret, `${row.challenge_hex}:${row.nonce}`);
    if (!timingSafeEqualHex(expected, hmacTagHex)) {
      await Promise.all([
        incrementRateLimitKey(env, ipKey, now),
        incrementRateLimitKey(env, chKey, now),
        incrementRateLimitKey(env, adminKey, now),
      ]);
      await auditTenant(env, row.tenant_id, "ADMIN_VERIFY_FAIL", `HMAC mismatch for admin ${row.admin_id}`);
      return reply({ error: "challenge_invalid" }, 403, cors);
    }

    if (
      row.tenant_status !== "active" ||
      row.membership_status !== "active" ||
      row.identity_status !== "active"
    ) {
      await auditTenant(
        env,
        row.tenant_id,
        "ADMIN_VERIFY_INACTIVE",
        `Blocked inactive tenant/admin login for ${row.admin_id}`,
      );
      return reply({ error: "admin_inactive" }, 403, cors);
    }

    const token = randomHex(32);
    const tokenHash = await pepperedHash(token, env.SESSION_SIGNING_SECRET);
    const expires = now + ADMIN_TTL;
    let issued: D1Result[];
    try {
      issued = await env.DB.batch([
        env.DB
          .prepare(
            `UPDATE tenant_admin_challenges
             SET consumed=1
             WHERE challenge_id=?1 AND challenge_hex=?2 AND nonce=?3
               AND consumed=0 AND expires_at_utc_ms>?4
               AND EXISTS (SELECT 1 FROM tenants t WHERE t.tenant_id=?5 AND t.status='active')
               AND EXISTS (SELECT 1 FROM tenant_admins m WHERE m.tenant_id=?5 AND m.admin_id=?6 AND m.status='active')
               AND EXISTS (SELECT 1 FROM admin_identities a WHERE a.admin_id=?6 AND a.status='active')`,
          )
          .bind(row.challenge_id, row.challenge_hex, row.nonce, now, row.tenant_id, row.admin_id),
        env.DB
          .prepare(
            "INSERT INTO admin_sessions (token_hash,tenant_id,admin_id,expires_at_utc_ms,revoked,created_at_utc_ms) SELECT ?1,?2,?3,?4,0,?5 WHERE changes()=1",
          )
          .bind(tokenHash, row.tenant_id, row.admin_id, expires, now),
      ]);
    } catch {
      return reply({ error: "admin_session_issue_failed" }, 503, cors);
    }

    if ((issued[0]?.meta?.changes ?? 0) !== 1 || (issued[1]?.meta?.changes ?? 0) !== 1) {
      const statusCheck = await env.DB
        .prepare(
          `SELECT t.status AS tenant_status,m.status AS membership_status,a.status AS identity_status
           FROM tenants t
           LEFT JOIN tenant_admins m ON m.tenant_id=t.tenant_id AND m.admin_id=?2
           LEFT JOIN admin_identities a ON a.admin_id=?2
           WHERE t.tenant_id=?1`,
        )
        .bind(row.tenant_id, row.admin_id)
        .first<{ tenant_status: string | null; membership_status: string | null; identity_status: string | null }>();
      if (
        !statusCheck ||
        statusCheck.tenant_status !== "active" ||
        statusCheck.membership_status !== "active" ||
        statusCheck.identity_status !== "active"
      ) {
        await auditTenant(
          env,
          row.tenant_id,
          "ADMIN_VERIFY_INACTIVE",
          `Blocked inactive tenant/admin login race for ${row.admin_id}`,
        );
        return reply({ error: "admin_inactive" }, 403, cors);
      }
      return reply({ error: "challenge_replayed" }, 409, cors);
    }

    await clearRateLimitKeys(env, [ipKey, chKey, adminKey]);
    await auditTenant(env, row.tenant_id, "ADMIN_LOGIN_OK", `Admin session issued for ${row.admin_id}`);
    return reply(
      {
        verified: true,
        admin_proof_token: token,
        tenant_id: row.tenant_id,
        expires_at_utc_ms: expires,
        server_utc_ms: now,
      },
      200,
      cors,
    );
  }

  if (path === "/v2/admin/session" && req.method === "GET") {
    const tenantId = (url.searchParams.get("tenant_id") ?? "").trim();
    const ctx = await tenantAdmin(req, env, tenantId);
    return ctx
      ? reply({ valid: true, tenant_id: ctx.tenantId, admin_id: ctx.adminId, role: ctx.role }, 200, cors)
      : reply({ valid: false }, 401, cors);
  }

  if (path === "/v2/admin/logout" && req.method === "POST") {
    if (!env.SESSION_SIGNING_SECRET?.trim()) return reply({ error: "server_misconfigured" }, 503, cors);
    const proof = req.headers.get("X-Admin-Proof")?.trim() ?? "";
    if (proof.length < 32 || proof.length > 256) return reply({ error: "admin_proof_required" }, 401, cors);
    const hash = await pepperedHash(proof, env.SESSION_SIGNING_SECRET);
    const existing = await env.DB
      .prepare("SELECT tenant_id,admin_id FROM admin_sessions WHERE token_hash=?1 AND tenant_id IS NOT NULL AND admin_id IS NOT NULL AND revoked=0")
      .bind(hash)
      .first<{ tenant_id: string; admin_id: string }>();
    const result = await env.DB
      .prepare("UPDATE admin_sessions SET revoked=1 WHERE token_hash=?1 AND tenant_id IS NOT NULL AND admin_id IS NOT NULL AND revoked=0")
      .bind(hash)
      .run();
    const revoked = (result.meta.changes ?? 0) === 1;
    if (revoked && existing) {
      await auditTenant(env, existing.tenant_id, "ADMIN_LOGOUT", `Admin session revoked for ${existing.admin_id}`);
    }
    return reply({ revoked }, 200, cors);
  }

  const providers = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/providers$/);
  if (providers && (req.method === "GET" || req.method === "POST")) {
    const tenantId = providers[1];
    const ctx = await tenantAdmin(req, env, tenantId);
    if (!ctx) return reply({ error: "tenant_admin_required" }, 403, cors);
    if (req.method === "GET") {
      const rows = await env.DB
        .prepare("SELECT provider_id,provider_name,base_url,adapter_type,key_version,metadata_json,status,created_at_utc_ms,updated_at_utc_ms FROM tenant_providers WHERE tenant_id=?1 ORDER BY created_at_utc_ms")
        .bind(tenantId)
        .all();
      return reply({ providers: rows.results ?? [] }, 200, cors);
    }
    if (!canWrite(ctx.role)) return reply({ error: "forbidden" }, 403, cors);
    if (!env.PROVIDER_ENCRYPTION_ROOT || !HEX_64_PATTERN.test(env.PROVIDER_ENCRYPTION_ROOT)) {
      return reply({ error: "provider_encryption_key_missing" }, 503, cors);
    }
    const parsed = await parseJsonLimited<{
      provider_name?: unknown;
      base_url?: unknown;
      api_token?: unknown;
      metadata?: unknown;
      adapter_type?: unknown;
    }>(req);
    if (!parsed.ok) {
      return reply(
        { error: parsed.reason === "too_large" ? "payload_too_large" : "invalid_provider_config" },
        parsed.reason === "too_large" ? 413 : 400,
        cors,
      );
    }
    const name = typeof parsed.data.provider_name === "string" ? parsed.data.provider_name.trim() : "";
    const baseUrl = validateProviderBaseUrl(parsed.data.base_url);
    const token = typeof parsed.data.api_token === "string" ? parsed.data.api_token.trim() : "";
    if (
      !PROVIDER_NAME_PATTERN.test(name) ||
      FORBIDDEN_SECRET_PATTERN.test(name) ||
      !baseUrl ||
      token.length < 8 ||
      token.length > 4096
    ) {
      return reply({ error: "invalid_provider_config" }, 400, cors);
    }
    const metadataJson = validateMetadataJson(parsed.data.metadata);
    if (!metadataJson) return reply({ error: "invalid_provider_metadata" }, 400, cors);
    const adapterType = parsed.data.adapter_type === undefined ? "openai_compatible" : parsed.data.adapter_type;
    if (adapterType !== "openai_compatible" && adapterType !== "gemini_native" && adapterType !== "claude_native") return reply({ error: "invalid_provider_adapter" }, 400, cors);

    const providerId = crypto.randomUUID();
    const sealed = await encryptTenantSecret(token, env.PROVIDER_ENCRYPTION_ROOT, tenantId, providerId, 1);
    await env.DB
      .prepare(
        "INSERT INTO tenant_providers (provider_id,tenant_id,provider_name,base_url,token_ciphertext,token_nonce,token_tag,key_version,metadata_json,status,created_at_utc_ms,updated_at_utc_ms,adapter_type) VALUES (?1,?2,?3,?4,?5,?6,?7,1,?8,'active',?9,?9,?10)",
      )
      .bind(providerId, tenantId, name, baseUrl, sealed.ciphertext, sealed.nonce, sealed.tag, metadataJson, now, adapterType)
      .run();
    await auditTenant(env, tenantId, "PROVIDER_CREATED", `Provider ${name} created`);
    return reply(
      { provider: { provider_id: providerId, provider_name: name, base_url: baseUrl, adapter_type: adapterType, status: "active" }, token_stored: true },
      201,
      cors,
    );
  }

  const providerItem = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/providers\/([^/]+)$/);
  if (providerItem && req.method === "PUT") {
    const [, tenantId, providerId] = providerItem;
    const ctx = await tenantAdmin(req, env, tenantId);
    if (!ctx) return reply({ error: "tenant_admin_required" }, 403, cors);
    if (!canWrite(ctx.role)) return reply({ error: "forbidden" }, 403, cors);
    const current = await env.DB
      .prepare("SELECT provider_id,base_url,status,key_version,adapter_type FROM tenant_providers WHERE tenant_id=?1 AND provider_id=?2")
      .bind(tenantId, providerId)
      .first<{ provider_id: string; base_url: string; status: string; key_version: number; adapter_type: string }>();
    if (!current) return reply({ error: "provider_not_found" }, 404, cors);

    const parsed = await parseJsonLimited<{
      provider_name?: unknown;
      base_url?: unknown;
      api_token?: unknown;
      metadata?: unknown;
      adapter_type?: unknown;
      status?: unknown;
    }>(req);
    if (!parsed.ok) {
      return reply(
        { error: parsed.reason === "too_large" ? "payload_too_large" : "invalid_provider_config" },
        parsed.reason === "too_large" ? 413 : 400,
        cors,
      );
    }
    const name = typeof parsed.data.provider_name === "string" ? parsed.data.provider_name.trim() : "";
    const baseUrl = validateProviderBaseUrl(parsed.data.base_url);
    if (parsed.data.api_token !== undefined && typeof parsed.data.api_token !== "string") {
      return reply({ error: "invalid_provider_config" }, 400, cors);
    }
    const token = typeof parsed.data.api_token === "string" ? parsed.data.api_token.trim() : "";
    if (
      !PROVIDER_NAME_PATTERN.test(name) ||
      FORBIDDEN_SECRET_PATTERN.test(name) ||
      !baseUrl ||
      (token.length > 0 && (token.length < 8 || token.length > 4096))
    ) {
      return reply({ error: "invalid_provider_config" }, 400, cors);
    }
    const metadataJson = validateMetadataJson(parsed.data.metadata);
    if (!metadataJson) return reply({ error: "invalid_provider_metadata" }, 400, cors);
    const adapterType = parsed.data.adapter_type === undefined
      ? (current.adapter_type === "gemini_native" || current.adapter_type === "claude_native" ? current.adapter_type : "openai_compatible")
      : parsed.data.adapter_type;
    const status = parsed.data.status === undefined
      ? (current.status === "disabled" ? "disabled" : "active")
      : parsed.data.status;
    if ((adapterType !== "openai_compatible" && adapterType !== "gemini_native" && adapterType !== "claude_native") || (status !== "active" && status !== "disabled")) return reply({ error: "invalid_provider_config" }, 400, cors);

    // A stored token must never follow the provider to a different host.
    if (!token && new URL(baseUrl).origin !== validatedOrigin(current.base_url)) {
      return reply({ error: "api_token_required_for_new_base_url" }, 400, cors);
    }

    // Preserve existing status and key_version rather than reactivating disabled providers.
    const keyVersion = Number.isInteger(current.key_version) && current.key_version >= 1 ? current.key_version : 1;
    if (token) {
      if (!env.PROVIDER_ENCRYPTION_ROOT || !HEX_64_PATTERN.test(env.PROVIDER_ENCRYPTION_ROOT)) {
        return reply({ error: "provider_encryption_key_missing" }, 503, cors);
      }
      const sealed = await encryptTenantSecret(
        token,
        env.PROVIDER_ENCRYPTION_ROOT,
        tenantId,
        providerId,
        keyVersion,
      );
      await env.DB
        .prepare(
          "UPDATE tenant_providers SET provider_name=?1,base_url=?2,token_ciphertext=?3,token_nonce=?4,token_tag=?5,key_version=?6,metadata_json=?7,status=?8,adapter_type=?9,updated_at_utc_ms=?10 WHERE tenant_id=?11 AND provider_id=?12",
        )
        .bind(name, baseUrl, sealed.ciphertext, sealed.nonce, sealed.tag, keyVersion, metadataJson, status, adapterType, now, tenantId, providerId)
        .run();
    } else {
      await env.DB
        .prepare(
          "UPDATE tenant_providers SET provider_name=?1,base_url=?2,metadata_json=?3,status=?4,adapter_type=?5,updated_at_utc_ms=?6 WHERE tenant_id=?7 AND provider_id=?8",
        )
        .bind(name, baseUrl, metadataJson, status, adapterType, now, tenantId, providerId)
        .run();
    }
    await auditTenant(env, tenantId, "PROVIDER_UPDATED", `Provider ${name} updated`);
    return reply(
      {
        provider: { provider_id: providerId, provider_name: name, base_url: baseUrl, adapter_type: adapterType, status },
        token_stored: true,
      },
      200,
      cors,
    );
  }

  if (providerItem && req.method === "DELETE") {
    const [, tenantId, providerId] = providerItem;
    const ctx = await tenantAdmin(req, env, tenantId);
    if (!ctx) return reply({ error: "tenant_admin_required" }, 403, cors);
    if (ctx.role !== "owner" && ctx.role !== "admin") return reply({ error: "forbidden" }, 403, cors);
    const results = await env.DB.batch([
      env.DB.prepare("DELETE FROM tenant_models WHERE tenant_id=?1 AND provider_id=?2").bind(tenantId, providerId),
      env.DB.prepare("DELETE FROM tenant_providers WHERE tenant_id=?1 AND provider_id=?2").bind(tenantId, providerId),
    ]);
    const deleted = (results[1]?.meta.changes ?? 0) === 1;
    if (deleted) {
      await auditTenant(env, tenantId, "PROVIDER_DELETED", `Provider ${providerId} deleted`);
    }
    return reply({ deleted }, 200, cors);
  }

  const providerTest = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/providers\/([^/]+)\/test$/);
  if (providerTest && req.method === "POST") {
    const [, tenantId, providerId] = providerTest;
    const ctx = await tenantAdmin(req, env, tenantId);
    if (!ctx) return reply({ error: "tenant_admin_required" }, 403, cors);
    if (!canWrite(ctx.role)) return reply({ error: "forbidden" }, 403, cors);
    if (!env.PROVIDER_ENCRYPTION_ROOT || !HEX_64_PATTERN.test(env.PROVIDER_ENCRYPTION_ROOT)) {
      return reply({ error: "provider_encryption_key_missing" }, 503, cors);
    }
    const p = await env.DB
      .prepare("SELECT base_url,token_ciphertext,token_nonce,token_tag,key_version FROM tenant_providers WHERE tenant_id=?1 AND provider_id=?2 AND status='active'")
      .bind(tenantId, providerId)
      .first<{ base_url: string; token_ciphertext: string; token_nonce: string; token_tag: string; key_version: number }>();
    if (!p) return reply({ error: "provider_not_found" }, 404, cors);
    const safeBaseUrl = validateProviderBaseUrl(p.base_url);
    if (!safeBaseUrl) return reply({ error: "provider_url_rejected" }, 503, cors);
    let token: string;
    try {
      token = await decryptTenantSecret(
        { ciphertext: p.token_ciphertext, nonce: p.token_nonce, tag: p.token_tag },
        env.PROVIDER_ENCRYPTION_ROOT,
        tenantId,
        providerId,
        p.key_version,
      );
    } catch {
      return reply({ error: "provider_credential_unavailable" }, 503, cors);
    }
    try {
      const response = await fetch(`${safeBaseUrl}/models`, {
        method: "GET",
        headers: { Authorization: `Bearer ${token}`, Accept: "application/json" },
        redirect: "manual",
        signal: AbortSignal.timeout(DISCOVERY_TIMEOUT_MS),
      });
      try { await response.body?.cancel(); } catch { /* ignore */ }
      if (response.status >= 300 && response.status < 400) {
        return reply({ reachable: false, error: "provider_redirect_blocked" }, 502, cors);
      }
      return reply({ reachable: response.ok, status: response.status }, 200, cors);
    } catch {
      return reply({ reachable: false, error: "provider_unreachable" }, 502, cors);
    }
  }

  const providerDiscover = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/providers\/([^/]+)\/discover-models$/);
  if (providerDiscover && req.method === "POST") {
    const [, tenantId, providerId] = providerDiscover;
    const ctx = await tenantAdmin(req, env, tenantId);
    if (!ctx) return reply({ error: "tenant_admin_required" }, 403, cors);
    if (!canWrite(ctx.role)) return reply({ error: "forbidden" }, 403, cors);
    if (!env.PROVIDER_ENCRYPTION_ROOT || !HEX_64_PATTERN.test(env.PROVIDER_ENCRYPTION_ROOT)) {
      return reply({ error: "provider_encryption_key_missing" }, 503, cors);
    }
    const provider = await env.DB
      .prepare("SELECT base_url,token_ciphertext,token_nonce,token_tag,key_version FROM tenant_providers WHERE tenant_id=?1 AND provider_id=?2 AND status='active'")
      .bind(tenantId, providerId)
      .first<{ base_url: string; token_ciphertext: string; token_nonce: string; token_tag: string; key_version: number }>();
    if (!provider) return reply({ error: "provider_not_found" }, 404, cors);
    const safeBaseUrl = validateProviderBaseUrl(provider.base_url);
    if (!safeBaseUrl) return reply({ error: "provider_url_rejected" }, 503, cors);
    let token: string;
    try {
      token = await decryptTenantSecret(
        { ciphertext: provider.token_ciphertext, nonce: provider.token_nonce, tag: provider.token_tag },
        env.PROVIDER_ENCRYPTION_ROOT,
        tenantId,
        providerId,
        provider.key_version,
      );
    } catch {
      return reply({ error: "provider_credential_unavailable" }, 503, cors);
    }
    try {
      const response = await fetch(`${safeBaseUrl}/models`, {
        method: "GET",
        headers: { Authorization: `Bearer ${token}`, Accept: "application/json" },
        redirect: "manual",
        signal: AbortSignal.timeout(DISCOVERY_TIMEOUT_MS),
      });
      if (response.status >= 300 && response.status < 400) {
        try { await response.body?.cancel(); } catch { /* ignore */ }
        return reply({ error: "provider_redirect_blocked" }, 502, cors);
      }
      if (!response.ok) {
        try { await response.body?.cancel(); } catch { /* ignore */ }
        return reply({ error: "provider_model_discovery_failed", provider_status: response.status }, 502, cors);
      }
      const payload = await readJsonResponseLimited(response);
      if (!payload || typeof payload !== "object" || Array.isArray(payload)) {
        return reply({ error: "provider_model_catalog_invalid" }, 502, cors);
      }
      const record = payload as Record<string, unknown>;
      const rawModels = Array.isArray(record.data) ? record.data : Array.isArray(record.models) ? record.models : null;
      if (!rawModels) return reply({ error: "provider_model_catalog_invalid" }, 502, cors);
      const unique = new Map<string, { upstream_model_id: string; display_name: string }>();
      let inspected = 0;
      for (const item of rawModels) {
        if (inspected >= 100) break;
        inspected += 1;
        if (!item || typeof item !== "object" || Array.isArray(item)) continue;
        const model = item as Record<string, unknown>;
        const modelId = typeof model.id === "string" ? model.id.trim() : "";
        if (!/^[\x21-\x7e]{1,160}$/.test(modelId) || unique.has(modelId)) continue;
        const displayCandidate =
          typeof model.name === "string"
            ? model.name
            : typeof model.display_name === "string"
              ? model.display_name
              : modelId;
        const displayName = displayCandidate.trim().slice(0, 80) || modelId;
        unique.set(modelId, { upstream_model_id: modelId, display_name: displayName });
        if (unique.size >= 100) break;
      }
      if (unique.size === 0) return reply({ error: "provider_model_catalog_empty" }, 502, cors);
      return reply(
        {
          provider_id: providerId,
          models: [...unique.values()],
          total_available: rawModels.length,
          truncated: rawModels.length > inspected,
        },
        200,
        cors,
      );
    } catch {
      return reply({ error: "provider_model_discovery_failed" }, 502, cors);
    }
  }

  const models = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/models$/);
  if (models && (req.method === "GET" || req.method === "PUT")) {
    const tenantId = models[1];
    const ctx = await tenantAdmin(req, env, tenantId);
    if (!ctx) return reply({ error: "tenant_admin_required" }, 403, cors);
    if (req.method === "GET") {
      const rows = await env.DB
        .prepare("SELECT public_model_id,provider_id,upstream_model_id,display_name,is_default,is_fallback,is_active,sort_order FROM tenant_models WHERE tenant_id=?1 ORDER BY sort_order")
        .bind(tenantId)
        .all();
      return reply({ models: rows.results ?? [] }, 200, cors);
    }
    if (!canWrite(ctx.role)) return reply({ error: "forbidden" }, 403, cors);
    const parsed = await parseJsonLimited<{ models?: unknown }>(req);
    if (!parsed.ok) {
      return reply(
        { error: parsed.reason === "too_large" ? "payload_too_large" : "invalid_models" },
        parsed.reason === "too_large" ? 413 : 400,
        cors,
      );
    }
    if (
      !Array.isArray(parsed.data.models) ||
      parsed.data.models.length > 100 ||
      parsed.data.models.some((item) => !item || typeof item !== "object" || Array.isArray(item))
    ) {
      return reply({ error: "invalid_models" }, 400, cors);
    }

    const normalized: Array<{
      publicId: string;
      providerId: string;
      upstream: string;
      display: string;
      isDefault: boolean;
      isFallback: boolean;
      isActive: boolean;
      sortOrder: number;
    }> = [];
    const seenPublicIds = new Set<string>();
    let defaults = 0;
    let fallbacks = 0;

    for (const raw of parsed.data.models) {
      const m = raw as Record<string, unknown>;
      if (
        (m.is_default !== undefined && typeof m.is_default !== "boolean") ||
        (m.is_fallback !== undefined && typeof m.is_fallback !== "boolean") ||
        (m.is_active !== undefined && typeof m.is_active !== "boolean") ||
        (m.sort_order !== undefined && (typeof m.sort_order !== "number" || !Number.isInteger(m.sort_order) || m.sort_order < 0))
      ) {
        return reply({ error: "invalid_model_flags" }, 400, cors);
      }
      const publicId = typeof m.public_model_id === "string" ? m.public_model_id.trim() : "";
      const providerId = typeof m.provider_id === "string" ? m.provider_id.trim() : "";
      const upstream = typeof m.upstream_model_id === "string" ? m.upstream_model_id.trim() : "";
      const display = typeof m.display_name === "string" ? m.display_name.trim() : "";
      const isDefault = m.is_default === true;
      const isFallback = m.is_fallback === true;
      const isActive = m.is_active !== false;
      const sortOrder = typeof m.sort_order === "number" ? m.sort_order : 0;

      if (
        !PUBLIC_MODEL_ID_PATTERN.test(publicId) ||
        !providerId ||
        providerId.length > 128 ||
        !upstream ||
        upstream.length > 160 ||
        !display ||
        display.length > 80 ||
        FORBIDDEN_SECRET_PATTERN.test(display)
      ) {
        return reply({ error: "invalid_model" }, 400, cors);
      }
      if (seenPublicIds.has(publicId)) {
        return reply({ error: "duplicate_public_model_id" }, 400, cors);
      }
      seenPublicIds.add(publicId);
      if (isDefault) defaults += 1;
      if (isFallback) fallbacks += 1;
      if (isDefault && isFallback) return reply({ error: "default_and_fallback_must_be_different" }, 400, cors);
      if (isDefault && !isActive) return reply({ error: "default_model_must_be_active" }, 400, cors);
      if (isFallback && !isActive) return reply({ error: "fallback_model_must_be_active" }, 400, cors);

      normalized.push({ publicId, providerId, upstream, display, isDefault, isFallback, isActive, sortOrder });
    }
    if (defaults > 1) return reply({ error: "only_one_default_model_allowed" }, 400, cors);
    if (fallbacks > 1) return reply({ error: "only_one_fallback_model_allowed" }, 400, cors);

    if (normalized.length > 0) {
      // Chunk IN (...) lookups to stay well below Cloudflare D1's 100 bound-parameter limit.
      const providerStatuses = await fetchProviderStatusesChunked(
        env,
        tenantId,
        normalized.map((m) => m.providerId),
      );
      for (const m of normalized) {
        const status = providerStatuses.get(m.providerId);
        if (!status) return reply({ error: "model_provider_tenant_mismatch" }, 409, cors);
        if (m.isActive && status !== "active") {
          return reply({ error: "model_provider_inactive" }, 409, cors);
        }
      }
    }

    const statements: D1PreparedStatement[] = [
      env.DB.prepare("DELETE FROM tenant_models WHERE tenant_id=?1").bind(tenantId),
    ];
    for (const m of normalized) {
      statements.push(
        env.DB
          .prepare(
            "INSERT INTO tenant_models (tenant_id,public_model_id,provider_id,upstream_model_id,display_name,is_default,is_fallback,is_active,sort_order,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?10)",
          )
          .bind(
            tenantId,
            m.publicId,
            m.providerId,
            m.upstream,
            m.display,
            m.isDefault ? 1 : 0,
            m.isFallback ? 1 : 0,
            m.isActive ? 1 : 0,
            m.sortOrder,
            now,
          ),
      );
    }
    try {
      await env.DB.batch(statements);
    } catch {
      return reply({ error: "model_provider_tenant_mismatch" }, 409, cors);
    }
    await auditTenant(env, tenantId, "MODELS_SYNC", `Saved ${normalized.length} models`);
    return reply(
      {
        saved: normalized.length,
        default_model: normalized.find((m) => m.isDefault)?.publicId ?? null,
        fallback_model: normalized.find((m) => m.isFallback)?.publicId ?? null,
      },
      200,
      cors,
    );
  }

  const packages = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/packages$/);
  if (packages && (req.method === "GET" || req.method === "PUT")) {
    const tenantId = packages[1];
    const ctx = await tenantAdmin(req, env, tenantId);
    if (!ctx) return reply({ error: "tenant_admin_required" }, 403, cors);
    if (req.method === "GET") {
      const rows = await env.DB
        .prepare("SELECT id,name,duration_days,price_idr,currency,quota_note,is_active,sort_order,updated_at_utc_ms FROM voucher_packages WHERE tenant_id=?1 ORDER BY sort_order")
        .bind(tenantId)
        .all<Record<string, unknown>>();
      const list = rows.results ?? [];
      return reply({ packages: list, server_utc_ms: now }, 200, cors);
    }
    if (!canWrite(ctx.role)) return reply({ error: "forbidden" }, 403, cors);
    const parsed = await parseJsonLimited<{ packages?: unknown }>(req);
    if (!parsed.ok) {
      return reply(
        { error: parsed.reason === "too_large" ? "payload_too_large" : "invalid_packages" },
        parsed.reason === "too_large" ? 413 : 400,
        cors,
      );
    }
    if (
      !Array.isArray(parsed.data.packages) ||
      parsed.data.packages.length > 50 ||
      parsed.data.packages.some((item) => !item || typeof item !== "object" || Array.isArray(item))
    ) {
      return reply({ error: "invalid_packages" }, 400, cors);
    }

    const statements: D1PreparedStatement[] = [
      env.DB
        .prepare("UPDATE voucher_packages SET is_active=0,updated_at_utc_ms=?1 WHERE tenant_id=?2")
        .bind(now, tenantId),
    ];
    const seenIds = new Set<string>();
    for (const raw of parsed.data.packages) {
      const p = raw as Record<string, unknown>;
      if (
        typeof p.id !== "string" ||
        typeof p.name !== "string" ||
        typeof p.duration_days !== "number" ||
        typeof p.price_idr !== "number" ||
        (p.currency !== undefined && typeof p.currency !== "string") ||
        (p.quota_note !== undefined && typeof p.quota_note !== "string") ||
        (p.is_active !== undefined && typeof p.is_active !== "boolean") ||
        (p.sort_order !== undefined && (typeof p.sort_order !== "number" || !Number.isInteger(p.sort_order) || p.sort_order < 0))
      ) {
        return reply({ error: "invalid_package" }, 400, cors);
      }
      const id = p.id.trim();
      const name = p.name.trim();
      const days = p.duration_days;
      const price = p.price_idr;
      const currency = (typeof p.currency === "string" ? p.currency : "IDR").toUpperCase();
      const note = (typeof p.quota_note === "string" ? p.quota_note : "").trim();
      const sortOrder = typeof p.sort_order === "number" ? p.sort_order : 0;
      if (
        !PACKAGE_ID_PATTERN.test(id) ||
        seenIds.has(id) ||
        !name ||
        name.length > 80 ||
        !Number.isInteger(days) ||
        days < 1 ||
        days > 3650 ||
        !Number.isFinite(price) ||
        price <= 0 ||
        price > 1e9 ||
        !["IDR", "USD"].includes(currency) ||
        note.length > 240 ||
        FORBIDDEN_SECRET_PATTERN.test(name) ||
        FORBIDDEN_SECRET_PATTERN.test(note)
      ) {
        return reply({ error: "invalid_package" }, 400, cors);
      }
      seenIds.add(id);
      statements.push(
        env.DB
          .prepare(
            "INSERT INTO voucher_packages (id,tenant_id,name,duration_days,price_idr,currency,quota_note,is_active,sort_order,updated_at_utc_ms) VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10) ON CONFLICT(tenant_id,id) DO UPDATE SET name=excluded.name,duration_days=excluded.duration_days,price_idr=excluded.price_idr,currency=excluded.currency,quota_note=excluded.quota_note,is_active=excluded.is_active,sort_order=excluded.sort_order,updated_at_utc_ms=excluded.updated_at_utc_ms",
          )
          .bind(id, tenantId, name, days, Math.round(price), currency, note, p.is_active === false ? 0 : 1, sortOrder, now),
      );
    }
    try {
      await env.DB.batch(statements);
    } catch {
      return reply({ error: "package_save_failed" }, 409, cors);
    }
    const savedCount = parsed.data.packages.length;
    const rows = await env.DB
      .prepare("SELECT id,name,duration_days,price_idr,currency,quota_note,is_active,sort_order,updated_at_utc_ms FROM voucher_packages WHERE tenant_id=?1 ORDER BY sort_order")
      .bind(tenantId)
      .all<Record<string, unknown>>();
    const savedPackages = (rows.results ?? []).map((item) => ({ ...item, is_active: Number(item.is_active) === 1 }));
    await auditTenant(env, tenantId, "PACKAGES_SYNC", `Saved ${savedCount} packages`);
    return reply({ saved: savedCount, packages: savedPackages, server_utc_ms: now }, 200, cors);
  }

  const buyers = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/buyers$/);
  if (buyers && req.method === "GET") {
    const tenantId = buyers[1];
    const ctx = await tenantAdmin(req, env, tenantId);
    if (!ctx) return reply({ error: "tenant_admin_required" }, 403, cors);
    const rows = await env.DB
      .prepare(
        `SELECT b.buyer_id,b.username,b.created_at_utc_ms,
          MAX(v.created_at_utc_ms) AS last_voucher_created_at_utc_ms,
          COUNT(v.id) AS voucher_count,
          SUM(CASE WHEN v.is_banned=1 THEN 1 ELSE 0 END) AS banned_voucher_count,
          SUM(CASE WHEN v.expires_at_utc_ms>?2 AND v.is_banned=0 THEN 1 ELSE 0 END) AS valid_voucher_count
         FROM buyer_accounts b LEFT JOIN vouchers v
           ON v.tenant_id=b.tenant_id AND v.buyer_id=b.buyer_id
         WHERE b.tenant_id=?1
         GROUP BY b.tenant_id,b.buyer_id,b.username,b.created_at_utc_ms
         ORDER BY b.created_at_utc_ms DESC LIMIT 500`,
      )
      .bind(tenantId, now)
      .all();
    return reply({ buyers: rows.results ?? [] }, 200, cors);
  }

  const migrationCodeIssue = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/vouchers\/([^/]+)\/migration-code$/);
  if (migrationCodeIssue && req.method === "POST") {
    const [, tenantId, voucherId] = migrationCodeIssue;
    const ctx = await tenantAdmin(req, env, tenantId);
    if (!ctx) return reply({ error: "tenant_admin_required" }, 403, cors);
    if (!canWrite(ctx.role)) return reply({ error: "forbidden" }, 403, cors);
    if (!env.VOUCHER_PEPPER?.trim()) return reply({ error: "server_misconfigured" }, 503, cors);
    const voucher = await env.DB
      .prepare("SELECT id,username,expires_at_utc_ms,is_banned,bound_device_hash FROM vouchers WHERE tenant_id=?1 AND id=?2")
      .bind(tenantId, voucherId)
      .first<{ id: string; username: string; expires_at_utc_ms: number; is_banned: number; bound_device_hash: string | null }>();
    if (!voucher || voucher.is_banned !== 0 || voucher.expires_at_utc_ms <= now || !voucher.bound_device_hash) {
      return reply({ error: "voucher_not_eligible" }, 404, cors);
    }
    const migrationCode = `XIAO-MIG-${randomHex(16).toUpperCase()}`;
    const codeHash = await pepperedHash(migrationCode, env.VOUCHER_PEPPER);
    const expiresAt = now + MIGRATION_CODE_TTL;
    await env.DB.batch([
      env.DB
        .prepare("UPDATE migration_codes SET used=1 WHERE tenant_id=?1 AND voucher_id=?2 AND used=0")
        .bind(tenantId, voucherId),
      env.DB
        .prepare("INSERT INTO migration_codes (code_hash,voucher_id,used,expires_at_utc_ms,created_at_utc_ms,tenant_id) VALUES (?1,?2,0,?3,?4,?5)")
        .bind(codeHash, voucherId, expiresAt, now, tenantId),
    ]);
    await auditTenant(
      env,
      tenantId,
      "MIGRATION_CODE_ISSUED",
      `One-time device migration code issued for voucher ${voucherId}`,
    );
    return reply({ migration_code: migrationCode, expires_at_utc_ms: expiresAt, one_time: true }, 201, cors);
  }

  const voucherBan = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/vouchers\/([^/]+)\/ban$/);
  if (voucherBan && req.method === "POST") {
    const [, tenantId, voucherId] = voucherBan;
    const ctx = await tenantAdmin(req, env, tenantId);
    if (!ctx) return reply({ error: "tenant_admin_required" }, 403, cors);
    if (!canWrite(ctx.role)) return reply({ error: "forbidden" }, 403, cors);
    const voucher = await env.DB
      .prepare("SELECT id FROM vouchers WHERE tenant_id=?1 AND id=?2")
      .bind(tenantId, voucherId)
      .first();
    if (!voucher) return reply({ error: "voucher_not_found" }, 404, cors);
    await env.DB.batch([
      env.DB.prepare("UPDATE vouchers SET is_banned=1 WHERE tenant_id=?1 AND id=?2").bind(tenantId, voucherId),
      env.DB.prepare("UPDATE sessions SET revoked=1 WHERE tenant_id=?1 AND voucher_id=?2").bind(tenantId, voucherId),
    ]);
    await auditTenant(env, tenantId, "VOUCHER_BANNED", `Voucher ${voucherId} banned`);
    return reply({ voucher_id: voucherId, banned: true }, 200, cors);
  }

  const vouchers = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/vouchers$/);
  if (vouchers && (req.method === "GET" || req.method === "POST")) {
    const tenantId = vouchers[1];
    const ctx = await tenantAdmin(req, env, tenantId);
    if (!ctx) return reply({ error: "tenant_admin_required" }, 403, cors);
    if (req.method === "GET") {
      const rows = await env.DB
        .prepare("SELECT id,username,package_id,created_at_utc_ms,expires_at_utc_ms,activated_at_utc_ms,is_banned,device_fingerprint_short FROM vouchers WHERE tenant_id=?1 ORDER BY created_at_utc_ms DESC LIMIT 500")
        .bind(tenantId)
        .all();
      return reply({ vouchers: rows.results ?? [] }, 200, cors);
    }
    if (!canWrite(ctx.role)) return reply({ error: "forbidden" }, 403, cors);
    if (!env.VOUCHER_PEPPER?.trim() || !env.SESSION_SIGNING_SECRET?.trim()) {
      return reply({ error: "server_misconfigured" }, 503, cors);
    }
    const idem = (req.headers.get("Idempotency-Key") ?? "").trim();
    if (!IDEMPOTENCY_KEY_PATTERN.test(idem)) return reply({ error: "invalid_idempotency_key" }, 400, cors);
    const parsed = await parseJsonLimited<Record<string, unknown>>(req);
    if (!parsed.ok) {
      return reply(
        { error: parsed.reason === "too_large" ? "payload_too_large" : "invalid_payload" },
        parsed.reason === "too_large" ? 413 : 400,
        cors,
      );
    }
    if (Object.keys(parsed.data).some((key) => key !== "username" && key !== "package_id")) {
      return reply({ error: "invalid_payload" }, 400, cors);
    }
    const username = typeof parsed.data.username === "string" ? parsed.data.username.trim() : "";
    const packageId = typeof parsed.data.package_id === "string" ? parsed.data.package_id.trim() : "";
    if (!BUYER_USERNAME_PATTERN.test(username) || !PACKAGE_ID_PATTERN.test(packageId)) {
      return reply({ error: "invalid_payload" }, 400, cors);
    }
    const recoveryKey = env.VOUCHER_RECOVERY_KEY;
    if (!recoveryKey || !HEX_64_PATTERN.test(recoveryKey)) {
      return reply({ error: "voucher_recovery_key_missing" }, 503, cors);
    }

    const idemKey = `${tenantId}:${idem}`;
    const requestHash = await hmacSha256Hex(env.SESSION_SIGNING_SECRET, `${tenantId}:${username}:${packageId}`);
    const existing = await findTenantVoucherIdempotency(env, tenantId, idemKey);
    if (existing) {
      return replayTenantVoucherCreation(existing, idemKey, requestHash, recoveryKey, cors);
    }

    const pkg = await env.DB
      .prepare("SELECT id,name,duration_days,is_active FROM voucher_packages WHERE tenant_id=?1 AND id=?2")
      .bind(tenantId, packageId)
      .first<{ id: string; name: string; duration_days: number; is_active: number }>();
    if (!pkg || pkg.is_active !== 1) return reply({ error: "package_not_found_or_inactive" }, 404, cors);
    const durationDays = pkg.duration_days;
    if (!Number.isInteger(durationDays) || durationDays < 1 || durationDays > 3650) {
      return reply({ error: "package_changed" }, 409, cors);
    }
    const expires = now + durationDays * 86_400_000;
    if (!Number.isSafeInteger(expires)) return reply({ error: "voucher_generation_failed" }, 500, cors);

    for (let attempt = 0; attempt < 3; attempt++) {
      const voucherCode = `XIAO-${randomHex(4).toUpperCase()}-${randomHex(4).toUpperCase()}`;
      const voucherId = crypto.randomUUID();
      const voucherHint = voucherCode.slice(-4);
      const voucherHash = await pepperedHash(voucherCode, env.VOUCHER_PEPPER);
      const recoveryExpires = now + VOUCHER_RECOVERY_TTL_MS;
      const payload = {
        voucher_id: voucherId,
        voucher_code: voucherCode,
        voucher_hint: voucherHint,
        username,
        package_id: packageId,
        package_name: pkg.name,
        duration_days: durationDays,
        created_at_utc_ms: now,
        expires_at_utc_ms: expires,
        recovery_expires_at_utc_ms: recoveryExpires,
        recovery_expired: false,
        idempotent_replay: false,
      };
      const encrypted = await encryptRecoveryPayload(
        JSON.stringify(payload),
        recoveryKey,
        `${idemKey}:${requestHash}`,
      );
      try {
        await env.DB.batch([
          env.DB
            .prepare(
              "INSERT INTO vouchers (id,tenant_id,username,voucher_hash,expires_at_utc_ms,is_banned,created_at_utc_ms,package_id) VALUES (?1,?2,?3,?4,?5 + (SELECT duration_days * 86400000 FROM voucher_packages WHERE tenant_id=?2 AND id=?6 AND is_active=1 AND duration_days=?7),0,?5,?6)",
            )
            .bind(voucherId, tenantId, username, voucherHash, now, packageId, durationDays),
          env.DB
            .prepare(
              "INSERT INTO voucher_idempotency (idempotency_key,tenant_id,request_hash,status,voucher_id,voucher_hint,package_id,response_status,encrypted_response,created_at_utc_ms,ciphertext_expires_at_utc_ms,ciphertext_purged_at_utc_ms) VALUES (?1,?2,?3,'completed',?4,?5,?6,201,?7,?8,?9,NULL)",
            )
            .bind(idemKey, tenantId, requestHash, voucherId, voucherHint, packageId, encrypted, now, recoveryExpires),
        ]);
        if (Date.now() >= recoveryExpires) {
          return reply(
            {
              voucher_id: voucherId,
              voucher_hint: voucherHint,
              package_id: packageId,
              voucher_code: null,
              idempotent_replay: false,
              recovery_expired: true,
            },
            200,
            cors,
          );
        }
        await auditTenant(env, tenantId, "VOUCHER_CREATED", `Voucher created for package ${packageId}`);
        return reply(payload, 201, cors);
      } catch {
        const winner = await findTenantVoucherIdempotency(env, tenantId, idemKey);
        if (winner) {
          return replayTenantVoucherCreation(winner, idemKey, requestHash, recoveryKey, cors);
        }
        const latestPackage = await env.DB
          .prepare("SELECT id,is_active,duration_days FROM voucher_packages WHERE tenant_id=?1 AND id=?2")
          .bind(tenantId, packageId)
          .first<{ id: string; is_active: number; duration_days: number }>();
        if (!latestPackage) return reply({ error: "package_not_found" }, 404, cors);
        if (latestPackage.is_active !== 1) return reply({ error: "package_inactive" }, 409, cors);
        if (latestPackage.duration_days !== durationDays) return reply({ error: "package_changed" }, 409, cors);
      }
    }
    return reply({ error: "voucher_generation_failed" }, 500, cors);
  }

  if (path === "/v2/vouchers/activate" && req.method === "POST") {
    if (!env.VOUCHER_PEPPER?.trim() || !env.SESSION_SIGNING_SECRET?.trim()) {
      return reply({ error: "server_misconfigured" }, 503, cors);
    }
    const deviceHash = req.headers.get("X-Device-ID") ?? "";
    if (!DEVICE_HASH_PATTERN.test(deviceHash)) return reply({ error: "invalid_device_id" }, 400, cors);
    const parsed = await parseJsonLimited<{ username?: unknown; voucher_code?: unknown; nonce?: unknown }>(req);
    if (!parsed.ok) {
      return reply(
        { error: parsed.reason === "too_large" ? "payload_too_large" : "invalid_payload" },
        parsed.reason === "too_large" ? 413 : 400,
        cors,
      );
    }
    const username = typeof parsed.data.username === "string" ? parsed.data.username.trim() : "";
    const voucherCode = typeof parsed.data.voucher_code === "string" ? parsed.data.voucher_code.trim() : "";
    const nonce = typeof parsed.data.nonce === "string" ? parsed.data.nonce.trim() : "";
    if (
      !BUYER_USERNAME_PATTERN.test(username) ||
      voucherCode.length < 8 ||
      voucherCode.length > 64 ||
      !NONCE_PATTERN.test(nonce)
    ) {
      return reply({ error: "invalid_payload" }, 400, cors);
    }
    const rateLimit = await reserveRateLimitPair(env, "activation", username, clientIp, now);
    if (rateLimit.limited) {
      return reply(
        { error: "activation_rate_limited", retry_after_seconds: rateLimit.retryAfterSeconds },
        429,
        { ...cors, "Retry-After": String(rateLimit.retryAfterSeconds) },
      );
    }
    if (!(await consumeNonce(env.DB, nonce, now))) {
      return reply({ error: "nonce_replayed" }, 409, cors);
    }
    const voucherHash = await pepperedHash(voucherCode, env.VOUCHER_PEPPER);
    const voucher = await env.DB
      .prepare(
        "SELECT v.id,v.tenant_id,v.username,v.expires_at_utc_ms,v.is_banned,v.package_id FROM vouchers v JOIN tenants t ON t.tenant_id=v.tenant_id AND t.status='active' WHERE v.voucher_hash=?1 AND v.username=?2",
      )
      .bind(voucherHash, username)
      .first<{ id: string; tenant_id: string; username: string; expires_at_utc_ms: number; is_banned: number; package_id: string | null }>();
    if (!voucher || voucher.is_banned !== 0 || now >= voucher.expires_at_utc_ms) {
      return reply({ error: "invalid_voucher" }, 401, cors);
    }
    const short = `${deviceHash.slice(0, 4)}…${deviceHash.slice(-4)}`;
    const token = randomHex(32);
    const tokenHash = await pepperedHash(token, env.SESSION_SIGNING_SECRET);
    let activationBatch: D1Result[];
    try {
      activationBatch = await env.DB.batch([
        env.DB
          .prepare(
            "UPDATE vouchers SET bound_device_hash=?1,device_fingerprint_short=?2,activated_at_utc_ms=?3 WHERE tenant_id=?4 AND id=?5 AND bound_device_hash IS NULL AND activated_at_utc_ms IS NULL AND is_banned=0 AND expires_at_utc_ms>?3 AND EXISTS (SELECT 1 FROM tenants t WHERE t.tenant_id=?4 AND t.status='active')",
          )
          .bind(deviceHash, short, now, voucher.tenant_id, voucher.id),
        env.DB
          .prepare(
            "INSERT INTO sessions (session_hash,tenant_id,voucher_id,device_hash,expires_at_utc_ms,revoked,created_at_utc_ms) SELECT ?1,?2,?3,?4,?5,0,?6 WHERE changes()=1",
          )
          .bind(tokenHash, voucher.tenant_id, voucher.id, deviceHash, voucher.expires_at_utc_ms, now),
      ]);
    } catch {
      return reply({ error: "voucher_activation_failed" }, 503, cors);
    }
    if ((activationBatch[0]?.meta?.changes ?? 0) !== 1 || (activationBatch[1]?.meta?.changes ?? 0) !== 1) {
      return reply({ error: "voucher_already_activated" }, 409, cors);
    }
    await clearRateLimitKeys(env, rateLimit.keys);
    return reply(
      {
        session_token: token,
        tenant_id: voucher.tenant_id,
        username,
        expires_at_utc_ms: voucher.expires_at_utc_ms,
        server_utc_ms: now,
      },
      200,
      cors,
    );
  }

  if (path === "/v2/vouchers/renew" && req.method === "POST") {
    if (!env.VOUCHER_PEPPER?.trim() || !env.SESSION_SIGNING_SECRET?.trim()) {
      return reply({ error: "server_misconfigured" }, 503, cors);
    }
    const buyer = await getBuyerForRenewal(req, env);
    if (!buyer) return reply({ error: "unauthorized" }, 401, cors);
    const parsed = await parseJsonLimited<{ voucher_code?: unknown; nonce?: unknown }>(req);
    if (!parsed.ok) {
      return reply(
        { error: parsed.reason === "too_large" ? "payload_too_large" : "invalid_payload" },
        parsed.reason === "too_large" ? 413 : 400,
        cors,
      );
    }
    const voucherCode = typeof parsed.data.voucher_code === "string" ? parsed.data.voucher_code.trim() : "";
    const nonce = typeof parsed.data.nonce === "string" ? parsed.data.nonce.trim() : "";
    if (voucherCode.length < 8 || voucherCode.length > 64 || !NONCE_PATTERN.test(nonce)) {
      return reply({ error: "invalid_payload" }, 400, cors);
    }

    const rateLimit = await reserveRateLimitPair(env, "activation", buyer.username, clientIp, now);
    if (rateLimit.limited) {
      return reply(
        { error: "activation_rate_limited", retry_after_seconds: rateLimit.retryAfterSeconds },
        429,
        { ...cors, "Retry-After": String(rateLimit.retryAfterSeconds) },
      );
    }

    const nonceAccepted = await consumeNonce(env.DB, nonce, now);

    const voucherHash = await pepperedHash(voucherCode, env.VOUCHER_PEPPER);
    const additionalVoucher = await env.DB
      .prepare(
        `SELECT id,created_at_utc_ms,expires_at_utc_ms,is_banned,bound_device_hash,activated_at_utc_ms
         FROM vouchers
         WHERE tenant_id=?1 AND voucher_hash=?2 AND username=?3 AND id<>?4`,
      )
      .bind(buyer.tenantId, voucherHash, buyer.username, buyer.voucherId)
      .first<{
        id: string;
        created_at_utc_ms: number;
        expires_at_utc_ms: number;
        is_banned: number;
        bound_device_hash: string | null;
        activated_at_utc_ms: number | null;
      }>();
    if (
      !additionalVoucher ||
      additionalVoucher.id === buyer.voucherId ||
      additionalVoucher.is_banned !== 0 ||
      additionalVoucher.created_at_utc_ms > now
    ) {
      return reply({ error: "renewal_voucher_invalid_or_used" }, 403, cors);
    }

    if (additionalVoucher.bound_device_hash !== null || additionalVoucher.activated_at_utc_ms !== null) {
      const receipt = await env.DB
        .prepare(
          `SELECT r.active_voucher_id,r.device_hash,r.extended_by_ms,r.expires_at_utc_ms
           FROM voucher_renewals r
           WHERE r.tenant_id=?1 AND r.consumed_voucher_id=?2 AND r.active_voucher_id=?3`,
        )
        .bind(buyer.tenantId, additionalVoucher.id, buyer.voucherId)
        .first<{ active_voucher_id: string; device_hash: string; extended_by_ms: number; expires_at_utc_ms: number }>();
      if (!receipt || receipt.device_hash !== buyer.deviceHash) {
        return reply({ error: "renewal_voucher_invalid_or_used" }, 403, cors);
      }
      await clearRateLimitKeys(env, rateLimit.keys);
      return reply(
        {
          renewed: true,
          replayed: true,
          tenant_id: buyer.tenantId,
          expires_at_utc_ms: receipt.expires_at_utc_ms,
          extended_by_ms: receipt.extended_by_ms,
          consumed_voucher_hint: voucherCode.slice(-4),
          server_utc_ms: now,
        },
        200,
        cors,
      );
    }

    if (additionalVoucher.expires_at_utc_ms <= now) {
      return reply({ error: "renewal_voucher_invalid_or_used" }, 403, cors);
    }

    if (!nonceAccepted) {
      return reply({ error: "nonce_replayed" }, 409, cors);
    }

    const extensionMs = additionalVoucher.expires_at_utc_ms - additionalVoucher.created_at_utc_ms;
    if (!Number.isSafeInteger(extensionMs) || extensionMs <= 0 || extensionMs > 3650 * 86_400_000) {
      return reply({ error: "renewal_duration_invalid" }, 409, cors);
    }

    const shortFingerprint = `${buyer.deviceHash.slice(0, 4)}…${buyer.deviceHash.slice(-4)}`;
    let renewalBatch: D1Result[];
    try {
      renewalBatch = await env.DB.batch([
        env.DB
          .prepare(
            `UPDATE vouchers
             SET bound_device_hash=?1,device_fingerprint_short=?2,activated_at_utc_ms=?3
             WHERE tenant_id=?4 AND id=?5 AND voucher_hash=?6 AND username=?7
               AND bound_device_hash IS NULL AND activated_at_utc_ms IS NULL
               AND is_banned=0 AND created_at_utc_ms<=?3 AND expires_at_utc_ms>?3
               AND NOT EXISTS (
                 SELECT 1 FROM voucher_renewals r
                 WHERE r.tenant_id=?4 AND r.consumed_voucher_id=?5
               )
               AND EXISTS (
                 SELECT 1 FROM sessions s JOIN vouchers current
                   ON current.tenant_id=s.tenant_id AND current.id=s.voucher_id
                 WHERE s.session_hash=?8 AND s.tenant_id=?4 AND s.voucher_id=?9
                   AND s.device_hash=?1 AND s.revoked=0
                   AND current.username=?7 AND current.bound_device_hash=?1
                   AND current.is_banned=0
               )`,
          )
          .bind(
            buyer.deviceHash,
            shortFingerprint,
            now,
            buyer.tenantId,
            additionalVoucher.id,
            voucherHash,
            buyer.username,
            buyer.sessionHash,
            buyer.voucherId,
          ),
        env.DB
          .prepare(
            `UPDATE vouchers
             SET expires_at_utc_ms=MAX(expires_at_utc_ms,?6)+?1
             WHERE tenant_id=?2 AND id=?3 AND username=?4 AND bound_device_hash=?5
               AND is_banned=0 AND changes()=1`,
          )
          .bind(extensionMs, buyer.tenantId, buyer.voucherId, buyer.username, buyer.deviceHash, now),
        env.DB
          .prepare(
            `UPDATE sessions
             SET expires_at_utc_ms=(
               SELECT v.expires_at_utc_ms FROM vouchers v
               WHERE v.tenant_id=?1 AND v.id=?2 AND v.bound_device_hash=?3 AND v.is_banned=0
             )
             WHERE session_hash=?4 AND tenant_id=?1 AND voucher_id=?2
               AND device_hash=?3 AND revoked=0 AND changes()=1`,
          )
          .bind(buyer.tenantId, buyer.voucherId, buyer.deviceHash, buyer.sessionHash, now),
        env.DB
          .prepare(
            `INSERT INTO voucher_renewals
              (tenant_id,consumed_voucher_id,active_voucher_id,device_hash,extended_by_ms,expires_at_utc_ms,created_at_utc_ms)
             SELECT ?1,?2,?3,?4,?5,CASE WHEN changes()=1 THEN v.expires_at_utc_ms ELSE NULL END,?6
             FROM (SELECT 1) AS renewal_guard
             LEFT JOIN vouchers v ON v.tenant_id=?1 AND v.id=?3
               AND v.bound_device_hash=?4 AND v.is_banned=0`,
          )
          .bind(buyer.tenantId, additionalVoucher.id, buyer.voucherId, buyer.deviceHash, extensionMs, now),
      ]);
    } catch {
      return reply({ error: "voucher_renewal_failed" }, 503, cors);
    }
    if (
      (renewalBatch[0]?.meta?.changes ?? 0) !== 1 ||
      (renewalBatch[1]?.meta?.changes ?? 0) !== 1 ||
      (renewalBatch[2]?.meta?.changes ?? 0) !== 1 ||
      (renewalBatch[3]?.meta?.changes ?? 0) !== 1
    ) {
      return reply({ error: "voucher_renewal_conflict" }, 409, cors);
    }

    await clearRateLimitKeys(env, rateLimit.keys);
    const updatedVoucher = await env.DB
      .prepare("SELECT expires_at_utc_ms FROM vouchers WHERE tenant_id=?1 AND id=?2 AND bound_device_hash=?3")
      .bind(buyer.tenantId, buyer.voucherId, buyer.deviceHash)
      .first<{ expires_at_utc_ms: number }>();
    if (!updatedVoucher) return reply({ error: "voucher_renewal_state_unavailable" }, 503, cors);
    await auditTenant(
      env,
      buyer.tenantId,
      "VOUCHER_RENEWED",
      `Additional voucher ${additionalVoucher.id} added ${extensionMs}ms to active voucher ${buyer.voucherId}`,
    );
    return reply(
      {
        renewed: true,
        replayed: false,
        tenant_id: buyer.tenantId,
        expires_at_utc_ms: updatedVoucher.expires_at_utc_ms,
        extended_by_ms: extensionMs,
        consumed_voucher_hint: voucherCode.slice(-4),
        server_utc_ms: now,
      },
      200,
      cors,
    );
  }

  if (path === "/v2/vouchers/refresh" && req.method === "POST") {
    const buyer = await getBuyer(req, env);
    if (!buyer) return reply({ error: "unauthorized" }, 401, cors);
    const voucher = await env.DB
      .prepare("SELECT expires_at_utc_ms,is_banned FROM vouchers WHERE tenant_id=?1 AND id=?2")
      .bind(buyer.tenantId, buyer.voucherId)
      .first<{ expires_at_utc_ms: number; is_banned: number }>();
    if (!voucher || voucher.is_banned !== 0 || voucher.expires_at_utc_ms <= now) {
      return reply({ error: "voucher_inactive" }, 401, cors);
    }
    return reply({ server_utc_ms: now, expires_at_utc_ms: voucher.expires_at_utc_ms, is_banned: false }, 200, cors);
  }

  if (path === "/v2/vouchers/migrate" && req.method === "POST") {
    if (!env.VOUCHER_PEPPER?.trim() || !env.SESSION_SIGNING_SECRET?.trim()) {
      return reply({ error: "server_misconfigured" }, 503, cors);
    }
    const deviceHash = req.headers.get("X-Device-ID") ?? "";
    if (!DEVICE_HASH_PATTERN.test(deviceHash)) return reply({ error: "invalid_device_id" }, 400, cors);
    const parsed = await parseJsonLimited<{ username?: unknown; migration_code?: unknown; nonce?: unknown }>(req);
    if (!parsed.ok) {
      return reply(
        { error: parsed.reason === "too_large" ? "payload_too_large" : "invalid_payload" },
        parsed.reason === "too_large" ? 413 : 400,
        cors,
      );
    }
    const username = typeof parsed.data.username === "string" ? parsed.data.username.trim() : "";
    const migrationCode = typeof parsed.data.migration_code === "string" ? parsed.data.migration_code.trim() : "";
    const nonce = typeof parsed.data.nonce === "string" ? parsed.data.nonce.trim() : "";
    if (
      !username ||
      username.length > 120 ||
      migrationCode.length < 8 ||
      migrationCode.length > 128 ||
      !NONCE_PATTERN.test(nonce)
    ) {
      return reply({ error: "invalid_payload" }, 400, cors);
    }
    const rateLimit = await reserveRateLimitPair(env, "migration", username, clientIp, now);
    if (rateLimit.limited) {
      return reply(
        { error: "migration_rate_limited", retry_after_seconds: rateLimit.retryAfterSeconds },
        429,
        { ...cors, "Retry-After": String(rateLimit.retryAfterSeconds) },
      );
    }
    if (!(await consumeNonce(env.DB, nonce, now))) {
      return reply({ error: "nonce_replayed" }, 409, cors);
    }
    const codeHash = await pepperedHash(migrationCode, env.VOUCHER_PEPPER);
    const migration = await env.DB
      .prepare(
        "SELECT m.voucher_id,m.tenant_id FROM migration_codes m JOIN tenants t ON t.tenant_id=m.tenant_id AND t.status='active' WHERE m.code_hash=?1 AND m.used=0 AND m.expires_at_utc_ms>?2",
      )
      .bind(codeHash, now)
      .first<{ voucher_id: string; tenant_id: string }>();
    if (!migration) return reply({ error: "migration_code_invalid" }, 403, cors);
    const voucher = await env.DB
      .prepare(
        "SELECT id,username,expires_at_utc_ms,is_banned,bound_device_hash FROM vouchers WHERE tenant_id=?1 AND id=?2 AND username=?3",
      )
      .bind(migration.tenant_id, migration.voucher_id, username)
      .first<{ id: string; username: string; expires_at_utc_ms: number; is_banned: number; bound_device_hash: string | null }>();
    if (!voucher || voucher.is_banned !== 0 || voucher.expires_at_utc_ms <= now || !voucher.bound_device_hash) {
      return reply({ error: "voucher_not_eligible" }, 403, cors);
    }
    const shortFingerprint = `${deviceHash.slice(0, 4)}…${deviceHash.slice(-4)}`;
    const sessionToken = randomHex(32);
    const sessionHash = await pepperedHash(sessionToken, env.SESSION_SIGNING_SECRET);
    let migrationBatch: D1Result[];
    try {
      migrationBatch = await env.DB.batch([
        env.DB
          .prepare(
            "UPDATE vouchers SET bound_device_hash=?1,device_fingerprint_short=?2 WHERE tenant_id=?3 AND id=?4 AND bound_device_hash IS NOT NULL AND bound_device_hash<>?1 AND is_banned=0 AND expires_at_utc_ms>?5 AND EXISTS (SELECT 1 FROM tenants WHERE tenant_id=?3 AND status='active') AND EXISTS (SELECT 1 FROM migration_codes WHERE tenant_id=?3 AND code_hash=?6 AND voucher_id=?4 AND used=0 AND expires_at_utc_ms>?5)",
          )
          .bind(deviceHash, shortFingerprint, migration.tenant_id, voucher.id, now, codeHash),
        env.DB
          .prepare(
            "UPDATE migration_codes SET used=1 WHERE tenant_id=?1 AND code_hash=?2 AND voucher_id=?3 AND used=0 AND expires_at_utc_ms>?4 AND changes()=1",
          )
          .bind(migration.tenant_id, codeHash, voucher.id, now),
        env.DB
          .prepare(
            "INSERT INTO sessions (session_hash,tenant_id,voucher_id,device_hash,expires_at_utc_ms,revoked,created_at_utc_ms) SELECT ?1,?2,?3,?4,?5,0,?6 WHERE changes()=1",
          )
          .bind(sessionHash, migration.tenant_id, voucher.id, deviceHash, voucher.expires_at_utc_ms, now),
        env.DB
          .prepare(
            "UPDATE sessions SET revoked=1 WHERE tenant_id=?1 AND voucher_id=?2 AND session_hash<>?3 AND revoked=0 AND EXISTS (SELECT 1 FROM sessions WHERE session_hash=?3 AND revoked=0)",
          )
          .bind(migration.tenant_id, voucher.id, sessionHash),
      ]);
    } catch {
      return reply({ error: "migration_session_issue_failed" }, 503, cors);
    }
    if (
      (migrationBatch[0]?.meta?.changes ?? 0) !== 1 ||
      (migrationBatch[1]?.meta?.changes ?? 0) !== 1 ||
      (migrationBatch[2]?.meta?.changes ?? 0) !== 1
    ) {
      return reply({ error: "voucher_rebind_failed" }, 409, cors);
    }
    await clearRateLimitKeys(env, rateLimit.keys);
    await auditTenant(env, migration.tenant_id, "DEVICE_MIGRATE", `Voucher device binding migrated for ${voucher.id}`);
    return reply(
      {
        session_token: sessionToken,
        tenant_id: migration.tenant_id,
        username: voucher.username,
        voucher_hint: "MIGRATED",
        expires_at_utc_ms: voucher.expires_at_utc_ms,
        server_utc_ms: now,
        device_fingerprint_short: shortFingerprint,
      },
      200,
      cors,
    );
  }

  if ((path === "/v2/client/config" || path === "/v2/models") && req.method === "GET") {
    const buyer = await getBuyer(req, env);
    if (!buyer) return reply({ error: "unauthorized" }, 401, cors);
    const tenant = await env.DB
      .prepare("SELECT slug,display_name FROM tenants WHERE tenant_id=?1 AND status='active'")
      .bind(buyer.tenantId)
      .first();
    const rows = await env.DB
      .prepare(
        `SELECT m.public_model_id,m.display_name,m.is_default,m.is_fallback,m.sort_order
         FROM tenant_models m
         JOIN tenant_providers p ON p.tenant_id=m.tenant_id AND p.provider_id=m.provider_id
         WHERE m.tenant_id=?1 AND m.is_active=1 AND p.status='active'
         ORDER BY m.sort_order`,
      )
      .bind(buyer.tenantId)
      .all<Record<string, unknown>>();
    const modelList = rows.results ?? [];
    const defaultModel = modelList.find((item) => item.is_default === 1)?.public_model_id ?? null;
    const fallbackModel = modelList.find((item) => item.is_fallback === 1)?.public_model_id ?? null;
    return reply(
      path === "/v2/client/config"
        ? { tenant, models: modelList, default_model: defaultModel, fallback_model: fallbackModel }
        : { models: modelList, default_model: defaultModel, fallback_model: fallbackModel },
      200,
      cors,
    );
  }

  if (path === "/v2/client/packages" && req.method === "GET") {
    const buyer = await getBuyer(req, env);
    if (!buyer) return reply({ error: "unauthorized" }, 401, cors);
    const rows = await env.DB
      .prepare("SELECT id,name,duration_days,price_idr,currency,quota_note,is_active,sort_order,updated_at_utc_ms FROM voucher_packages WHERE tenant_id=?1 AND is_active=1 ORDER BY sort_order")
      .bind(buyer.tenantId)
      .all<Record<string, unknown>>();
      return reply({
        packages: (rows.results ?? []).map((row) => ({
          ...row,
          is_active: row.is_active === 1,
        })),
        server_utc_ms: now,
      }, 200, cors);
  }

  if (path === "/v2/chat/completions" && req.method === "POST") {
    const buyer = await getBuyer(req, env);
    if (!buyer) return reply({ error: "unauthorized" }, 401, cors);
    if (!env.PROVIDER_ENCRYPTION_ROOT || !HEX_64_PATTERN.test(env.PROVIDER_ENCRYPTION_ROOT)) {
      return reply({ error: "provider_encryption_key_missing" }, 503, cors);
    }
    const parsed = await parseJsonLimited<{
      model?: unknown;
      messages?: unknown;
      max_tokens?: unknown;
    }>(req, CHAT_MAX_JSON_BYTES);
    if (!parsed.ok) {
      return reply(
        { error: parsed.reason === "too_large" ? "chat_payload_too_large" : "invalid_chat_payload" },
        parsed.reason === "too_large" ? 413 : 400,
        cors,
      );
    }
    const b = parsed.data;
    if (b.model !== undefined && (typeof b.model !== "string" || b.model.length > 80)) {
      return reply({ error: "invalid_chat_payload" }, 400, cors);
    }
    if (b.max_tokens !== undefined && (typeof b.max_tokens !== "number" || !Number.isInteger(b.max_tokens) || b.max_tokens < 1)) {
      return reply({ error: "invalid_chat_payload" }, 400, cors);
    }
    if (!Array.isArray(b.messages) || b.messages.length === 0 || b.messages.length > 100) {
      return reply({ error: "invalid_chat_payload" }, 400, cors);
    }
    const requestedModelId = typeof b.model === "string" ? b.model.trim() : "";

    let imageCount = 0;
    let textBytes = 0;
    const textEncoder = new TextEncoder();
    const validatedMessages: Array<{ role: string; content: string | Array<Record<string, unknown>> }> = [];
    for (const rawMessage of b.messages) {
      if (!rawMessage || typeof rawMessage !== "object" || Array.isArray(rawMessage)) {
        return reply({ error: "invalid_message_role" }, 400, cors);
      }
      const message = rawMessage as Record<string, unknown>;
      if (typeof message.role !== "string" || !["system", "user", "assistant"].includes(message.role)) {
        return reply({ error: "invalid_message_role" }, 400, cors);
      }
      if (typeof message.content === "string") {
        textBytes += textEncoder.encode(message.content).length;
        validatedMessages.push({ role: message.role, content: message.content });
      } else if (Array.isArray(message.content)) {
        const parts: Array<Record<string, unknown>> = [];
        for (const rawPart of message.content) {
          if (!rawPart || typeof rawPart !== "object" || Array.isArray(rawPart)) {
            return reply({ error: "invalid_content_part" }, 400, cors);
          }
          const part = rawPart as Record<string, unknown>;
          if (part.type === "text" && typeof part.text === "string") {
            textBytes += textEncoder.encode(part.text).length;
            parts.push(part);
          } else if (part.type === "image_url" && part.image_url && typeof part.image_url === "object" && !Array.isArray(part.image_url)) {
            imageCount += 1;
            const imageUrl = (part.image_url as Record<string, unknown>).url;
            if (
              typeof imageUrl !== "string" ||
              !/^data:image\/(jpeg|png|webp);base64,[A-Za-z0-9+/=]+$/.test(imageUrl) ||
              imageUrl.length > 7 * 1024 * 1024
            ) {
              return reply({ error: "invalid_image_attachment" }, 413, cors);
            }
            parts.push(part);
          } else {
            return reply({ error: "unsupported_content_part" }, 400, cors);
          }
        }
        validatedMessages.push({ role: message.role, content: parts });
      } else {
        return reply({ error: "invalid_message_content" }, 400, cors);
      }
    }
    if (imageCount > 4 || textBytes > 1024 * 1024) {
      return reply({ error: "chat_payload_too_large" }, 413, cors);
    }

    const quota = await reserveChatQuota(env, buyer.tenantId, buyer.voucherId, now);
    if (quota.limited) {
      return reply(
        { error: "chat_rate_limited", retry_after_seconds: quota.retryAfterSeconds },
        429,
        { ...cors, "Retry-After": String(quota.retryAfterSeconds) },
      );
    }

    type CandidateModel = {
      public_model_id: string;
      upstream_model_id: string;
      is_default: number;
      is_fallback: number;
      provider_id: string;
      base_url: string;
      token_ciphertext: string;
      token_nonce: string;
      token_tag: string;
      key_version: number;
    };

    const modelSql = `SELECT m.public_model_id,m.upstream_model_id,m.is_default,m.is_fallback,p.provider_id,p.base_url,p.token_ciphertext,p.token_nonce,p.token_tag,p.key_version
       FROM tenant_models m JOIN tenant_providers p ON p.tenant_id=m.tenant_id AND p.provider_id=m.provider_id
       WHERE m.tenant_id=?1 AND m.public_model_id=?2 AND m.is_active=1 AND p.status='active'`;
    const model = requestedModelId
      ? await env.DB.prepare(modelSql).bind(buyer.tenantId, requestedModelId).first<CandidateModel>()
      : await env.DB
          .prepare(
            `SELECT m.public_model_id,m.upstream_model_id,m.is_default,m.is_fallback,p.provider_id,p.base_url,p.token_ciphertext,p.token_nonce,p.token_tag,p.key_version
             FROM tenant_models m JOIN tenant_providers p ON p.tenant_id=m.tenant_id AND p.provider_id=m.provider_id
             WHERE m.tenant_id=?1 AND m.is_default=1 AND m.is_active=1 AND p.status='active' LIMIT 1`,
          )
          .bind(buyer.tenantId)
          .first<CandidateModel>();
    if (!model) {
      return reply(
        { error: requestedModelId ? "model_not_allowed" : "default_model_not_configured" },
        requestedModelId ? 403 : 409,
        cors,
      );
    }

    const maxTokens = Math.max(
      1,
      Math.min(typeof b.max_tokens === "number" && Number.isInteger(b.max_tokens) ? b.max_tokens : 2048, 4096),
    );
    const providerRequest = async (
      candidate: CandidateModel,
    ): Promise<{ response: Response | null; networkError: boolean; redirectBlocked: boolean }> => {
      const base = validateProviderBaseUrl(candidate.base_url);
      if (!base) return { response: null, networkError: false, redirectBlocked: false };
      let token: string;
      try {
        token = await decryptTenantSecret(
          {
            ciphertext: candidate.token_ciphertext,
            nonce: candidate.token_nonce,
            tag: candidate.token_tag,
          },
          env.PROVIDER_ENCRYPTION_ROOT!,
          buyer.tenantId,
          candidate.provider_id,
          candidate.key_version,
        );
      } catch {
        return { response: null, networkError: false, redirectBlocked: false };
      }
      // Abort timeout applies only while awaiting response headers so long SSE streams are not truncated.
      const controller = new AbortController();
      const timeoutId = setTimeout(() => controller.abort(), UPSTREAM_HEADER_TIMEOUT_MS);
      try {
        const response = await fetch(`${base}/chat/completions`, {
          method: "POST",
          headers: { "Content-Type": "application/json", Authorization: `Bearer ${token}` },
          body: JSON.stringify({
            model: candidate.upstream_model_id,
            messages: validatedMessages,
            stream: true,
            max_tokens: maxTokens,
          }),
          redirect: "manual",
          signal: controller.signal,
        });
        if (response.status >= 300 && response.status < 400) {
          try { await response.body?.cancel(); } catch { /* ignore */ }
          return { response: null, networkError: false, redirectBlocked: true };
        }
        return { response, networkError: false, redirectBlocked: false };
      } catch {
        return { response: null, networkError: true, redirectBlocked: false };
      } finally {
        clearTimeout(timeoutId);
      }
    };

    const primary = await providerRequest(model);
    const primaryResponse = primary.response;
    const retryable =
      primary.networkError || (!!primaryResponse && (primaryResponse.status === 429 || primaryResponse.status >= 500));
    let activeResponse = primaryResponse;
    let activeModelId = model.public_model_id;
    let fallbackFrom: string | null = null;
    let failureStatus = primaryResponse?.status ?? 502;
    if (retryable) {
      const fallback = await env.DB
        .prepare(
          `SELECT m.public_model_id,m.upstream_model_id,m.is_default,m.is_fallback,p.provider_id,p.base_url,p.token_ciphertext,p.token_nonce,p.token_tag,p.key_version
           FROM tenant_models m JOIN tenant_providers p ON p.tenant_id=m.tenant_id AND p.provider_id=m.provider_id
           WHERE m.tenant_id=?1 AND m.is_fallback=1 AND m.is_active=1 AND p.status='active' AND m.public_model_id<>?2 LIMIT 1`,
        )
        .bind(buyer.tenantId, model.public_model_id)
        .first<CandidateModel>();
      if (fallback) {
        const fallbackResult = await providerRequest(fallback);
        if (fallbackResult.response?.ok && fallbackResult.response.body) {
          try { await primaryResponse?.body?.cancel(); } catch { /* ignore */ }
          activeResponse = fallbackResult.response;
          activeModelId = fallback.public_model_id;
          fallbackFrom = model.public_model_id;
        } else if (fallbackResult.response) {
          failureStatus = fallbackResult.response.status;
          try { await fallbackResult.response.body?.cancel(); } catch { /* ignore */ }
        }
      }
    }
    if (!activeResponse?.ok || !activeResponse.body) {
      try { await activeResponse?.body?.cancel(); } catch { /* ignore */ }
      return reply(
        { error: retryable ? "provider_unavailable" : primary.redirectBlocked ? "provider_redirect_blocked" : "provider_error", status: failureStatus },
        502,
        cors,
      );
    }
    const responseHeaders: Record<string, string> = {
      ...cors,
      "Content-Type": "text/event-stream; charset=utf-8",
      "Cache-Control": "no-store, no-cache, must-revalidate",
      Connection: "keep-alive",
      "X-Xiao-Active-Model": activeModelId,
    };
    if (fallbackFrom) responseHeaders["X-Xiao-Fallback-From"] = fallbackFrom;
    return new Response(activeResponse.body, { status: 200, headers: responseHeaders });
  }

  return null;
}
