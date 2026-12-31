import { isRecord, parseJsonObject } from "./validation";

import {
  decryptAdminCredential,
  decryptTenantSecret,
  encryptAdminCredential,
  encryptTenantSecret,
  hmacSha256Hex,
  pepperedHash,
  randomHex,
  timingSafeEqualHex,
  encryptRecoveryPayload,
  decryptRecoveryPayload,
} from "./crypto";

export interface TenantEnv {
  DB: D1Database;
  ADMIN_HMAC_SECRET: string;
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
const LEGACY_TENANT = "seller_001";
const ACTIVATION_RATE_WINDOW_MS = 15 * 60 * 1000;

interface ActivationRateLimitRow {
  key_hash: string;
  window_started_at_utc_ms: number;
  attempt_count: number;
}

interface ProviderSecretRow {
  provider_id: string;
  base_url: string;
  token_ciphertext: string;
  token_nonce: string;
  token_tag: string;
  key_version: number;
}
interface TenantAdminChallengeRow {
  challenge_id: string; challenge_hex: string; nonce: string; tenant_id: string; admin_id: string;
  credential_ciphertext: string; credential_nonce: string; credential_tag: string; key_version: number;
}
interface VoucherIdempotencyRow {
  request_hash: string; encrypted_response: string | null; ciphertext_expires_at_utc_ms: number;
  voucher_id: string; voucher_hint: string; package_id: string;
}
interface VoucherPackageRow { id: string; name: string; duration_days: number; is_active: number; }
interface ActivatedVoucherRow {
  id: string; tenant_id: string; username: string; expires_at_utc_ms: number;
  is_banned: number; package_id: string | null;
}
interface TenantSummaryRow { slug: string; display_name: string; }
interface TenantPublicModelRow {
  public_model_id: string; display_name: string; is_default: number; is_fallback: number; sort_order: number;
}
interface ChatProviderModelRow extends ProviderSecretRow {
  public_model_id: string; upstream_model_id: string; is_default: number; is_fallback: number;
}

async function reserveActivationAttempt(
  env: TenantEnv,
  username: string,
  ip: string,
  now: number,
  namespace = "activation",
): Promise<{limited:boolean;retryAfterSeconds:number;keys:string[]}> {
  const keys = await Promise.all([
    hmacSha256Hex(env.SESSION_SIGNING_SECRET,namespace+":user:"+username.toLowerCase()),
    hmacSha256Hex(env.SESSION_SIGNING_SECRET,namespace+":ip:"+ip),
  ]);
  await env.DB.batch(keys.map(key => env.DB.prepare(
    "INSERT INTO activation_rate_limits (key_hash,window_started_at_utc_ms,attempt_count,updated_at_utc_ms) VALUES (?1,?2,1,?2) ON CONFLICT(key_hash) DO UPDATE SET attempt_count=CASE WHEN activation_rate_limits.window_started_at_utc_ms<=?2-?3 THEN 1 ELSE activation_rate_limits.attempt_count+1 END,window_started_at_utc_ms=CASE WHEN activation_rate_limits.window_started_at_utc_ms<=?2-?3 THEN ?2 ELSE activation_rate_limits.window_started_at_utc_ms END,updated_at_utc_ms=?2",
  ).bind(key,now,ACTIVATION_RATE_WINDOW_MS)));
  const rows = await env.DB.prepare(
    "SELECT key_hash,window_started_at_utc_ms,attempt_count FROM activation_rate_limits WHERE key_hash IN (?1,?2)",
  ).bind(keys[0],keys[1]).all<ActivationRateLimitRow>();
  const byKey = new Map((rows.results ?? []).map(row => [row.key_hash,row]));
  const userRow = byKey.get(keys[0]);
  const ipRow = byKey.get(keys[1]);
  const limited = (userRow?.attempt_count ?? 0)>5 || (ipRow?.attempt_count ?? 0)>10;
  const retryAt = Math.max(
    (userRow?.attempt_count ?? 0)>5 ? (userRow?.window_started_at_utc_ms ?? now)+ACTIVATION_RATE_WINDOW_MS : now,
    (ipRow?.attempt_count ?? 0)>10 ? (ipRow?.window_started_at_utc_ms ?? now)+ACTIVATION_RATE_WINDOW_MS : now,
  );
  return {limited,retryAfterSeconds:Math.max(1,Math.ceil((retryAt-now)/1000)),keys};
}

async function clearActivationRateLimit(env: TenantEnv, keys: string[]): Promise<void> {
  await env.DB.prepare("DELETE FROM activation_rate_limits WHERE key_hash IN (?1,?2)").bind(keys[0],keys[1]).run();
}

function reply(body: unknown, status = 200, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store", ...headers } });
}
const bodyJson = parseJsonObject;
/**
 * Validate a tenant-admin supplied public provider URL.
 *
 * Provider hosts are configured per tenant; they are not restricted to a
 * platform-wide ZephRouter hostname allowlist. Literal IPs and reserved
 * local/internal DNS suffixes are rejected here. Cloudflare Workers' egress
 * network rejects DNS resolutions to private/loopback/link-local addresses,
 * and every provider fetch must use redirect:"manual" so a public provider
 * cannot redirect the request to an internal target.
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
  } catch { return null; }
}

async function readJsonResponseLimited(response: Response, maxBytes = 1_048_576): Promise<unknown | null> {
  const reader = response.body?.getReader();
  if (!reader) return null;
  const chunks: Uint8Array[] = [];
  let totalBytes = 0;
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      totalBytes += value.byteLength;
      if (totalBytes > maxBytes) {
        await reader.cancel();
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
async function platformAuthorized(req: Request, env: TenantEnv): Promise<boolean> {
  const proof = req.headers.get("X-Admin-Proof")?.trim() ?? "";
  if (proof.length < 32) return false;
  const hash = await pepperedHash(proof, env.SESSION_SIGNING_SECRET);
  const row = await env.DB.prepare(
    "SELECT expires_at_utc_ms, revoked FROM admin_sessions WHERE token_hash=?1 AND tenant_id IS NULL AND admin_id IS NULL",
  ).bind(hash).first<{expires_at_utc_ms:number;revoked:number}>();
  return !!row && row.revoked === 0 && Date.now() < row.expires_at_utc_ms;
}
interface AdminContext { tenantId: string; adminId: string; role: string; }
async function tenantAdmin(req: Request, env: TenantEnv, tenantId: string): Promise<AdminContext | null> {
  const proof = req.headers.get("X-Admin-Proof")?.trim() ?? "";
  if (proof.length < 32) return null;
  const tokenHash = await pepperedHash(proof, env.SESSION_SIGNING_SECRET);
  return env.DB.prepare(
    `SELECT s.tenant_id AS tenantId, s.admin_id AS adminId, m.role AS role
     FROM admin_sessions s
     JOIN tenant_admins m ON m.tenant_id=s.tenant_id AND m.admin_id=s.admin_id
     JOIN tenants t ON t.tenant_id=s.tenant_id
     JOIN admin_identities a ON a.admin_id=s.admin_id
     WHERE s.token_hash=?1 AND s.tenant_id=?2 AND s.revoked=0 AND s.expires_at_utc_ms>?3
       AND m.status='active' AND a.status='active' AND t.status='active'`,
  ).bind(tokenHash, tenantId, Date.now()).first<AdminContext>();
}
function canWrite(role: string): boolean { return role === "owner" || role === "admin" || role === "operator"; }
async function auditTenant(env: TenantEnv, tenantId: string, event: string, detail: string): Promise<void> {
  await env.DB.prepare(
    "INSERT INTO audit_logs (id, tenant_id, event_type, actor_fingerprint, detail, created_at_utc_ms) VALUES (?1, ?2, ?3, 'admin', ?4, ?5)",
  ).bind(crypto.randomUUID(), tenantId, event, detail.slice(0, 240), Date.now()).run();
}
async function getBuyer(req: Request, env: TenantEnv): Promise<{tenantId:string;voucherId:string;deviceHash:string;sessionHash:string;username:string}|null> {
  const auth = req.headers.get("Authorization") ?? "";
  const deviceHash = req.headers.get("X-Device-ID") ?? "";
  if (!auth.startsWith("Bearer ") || !/^[0-9a-f]{64}$/i.test(deviceHash)) return null;
  const tokenHash = await pepperedHash(auth.slice(7).trim(), env.SESSION_SIGNING_SECRET);
  return env.DB.prepare(
    `SELECT v.tenant_id AS tenantId, v.id AS voucherId, s.device_hash AS deviceHash,
            s.session_hash AS sessionHash, v.username AS username
     FROM sessions s JOIN vouchers v ON v.id=s.voucher_id AND v.tenant_id=s.tenant_id
     JOIN tenants t ON t.tenant_id=v.tenant_id
     WHERE s.session_hash=?1 AND s.tenant_id=v.tenant_id AND s.device_hash=?2 AND v.bound_device_hash=s.device_hash
       AND s.revoked=0 AND s.expires_at_utc_ms>?3 AND v.expires_at_utc_ms>?3
       AND v.is_banned=0 AND t.status='active'`,
  ).bind(tokenHash, deviceHash, Date.now()).first<{tenantId:string;voucherId:string;deviceHash:string;sessionHash:string;username:string}>();
}

export async function handleTenantRoutes(req: Request, env: TenantEnv, cors: Record<string,string>, now: number): Promise<Response | null> {
  const url = new URL(req.url);
  const path = url.pathname;

  if (path === "/v2/platform/tenants" && req.method === "GET") {
    if (!(await platformAuthorized(req, env))) return reply({error:"platform_admin_required"},401,cors);
    const rows = await env.DB.prepare("SELECT tenant_id,slug,display_name,status,created_at_utc_ms,updated_at_utc_ms FROM tenants ORDER BY created_at_utc_ms").all();
    return reply({tenants:rows.results ?? []},200,cors);
  }
  if (path === "/v2/platform/tenants" && req.method === "POST") {
    if (!(await platformAuthorized(req, env))) return reply({error:"platform_admin_required"},401,cors);
    const b = await bodyJson<{slug?:unknown;display_name?:unknown}>(req);
    if (typeof b?.slug !== "string" || typeof b.display_name !== "string") {
      return reply({error:"invalid_tenant"},400,cors);
    }
    const slug = b.slug.trim().toLowerCase();
    const name = b.display_name.trim();
    if (!/^[a-z0-9][a-z0-9-]{2,39}$/.test(slug) || !name || name.length > 80) return reply({error:"invalid_tenant"},400,cors);
    const id = crypto.randomUUID();
    try {
      await env.DB.prepare("INSERT INTO tenants (tenant_id,slug,display_name,status,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,?3,'active',?4,?4)")
        .bind(id,slug,name,now).run();
    } catch { return reply({error:"tenant_slug_conflict"},409,cors); }
    return reply({tenant:{tenant_id:id,slug,display_name:name,status:"active"}},201,cors);
  }

  if (path === "/v2/platform/legacy-provider/import" && req.method === "POST") {
    if (!(await platformAuthorized(req, env))) return reply({error:"platform_admin_required"},401,cors);
    if (!env.PROVIDER_ENCRYPTION_ROOT || !env.ZEPHROUTER_API_KEY || !env.ZEPHROUTER_BASE_URL) return reply({error:"legacy_provider_secrets_missing"},503,cors);
    const baseUrl = validateProviderBaseUrl(env.ZEPHROUTER_BASE_URL);
    if (!baseUrl) return reply({error:"legacy_provider_url_invalid"},400,cors);
    const tenant = await env.DB.prepare("SELECT tenant_id FROM tenants WHERE tenant_id=?1 AND status='active'").bind(LEGACY_TENANT).first();
    if (!tenant) return reply({error:"legacy_tenant_missing"},409,cors);
    const providerId = "provider_legacy_zephrouter";
    const sealed = await encryptTenantSecret(env.ZEPHROUTER_API_KEY,env.PROVIDER_ENCRYPTION_ROOT,LEGACY_TENANT,providerId,1);
    await env.DB.prepare(
      "INSERT INTO tenant_providers (provider_id,tenant_id,provider_name,base_url,token_ciphertext,token_nonce,token_tag,key_version,status,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,'ZephRouter',?3,?4,?5,?6,1,'active',?7,?7) ON CONFLICT(tenant_id,provider_id) DO UPDATE SET base_url=excluded.base_url,token_ciphertext=excluded.token_ciphertext,token_nonce=excluded.token_nonce,token_tag=excluded.token_tag,key_version=1,updated_at_utc_ms=excluded.updated_at_utc_ms,status='active'",
    ).bind(providerId,LEGACY_TENANT,baseUrl,sealed.ciphertext,sealed.nonce,sealed.tag,now).run();
    await auditTenant(env,LEGACY_TENANT,"LEGACY_PROVIDER_IMPORTED","ZephRouter imported into Xiao Official tenant");
    return reply({imported:true,tenant_id:LEGACY_TENANT,provider_id:providerId,provider_name:"ZephRouter",base_url:baseUrl,plaintext_token_returned:false},200,cors);
  }

  const adminProvision = path.match(/^\/v2\/platform\/tenants\/([^/]+)\/admins$/);
  if (adminProvision && req.method === "POST") {
    if (!(await platformAuthorized(req, env))) return reply({error:"platform_admin_required"},401,cors);
    if (!env.ADMIN_CREDENTIAL_ENCRYPTION_KEY) return reply({error:"admin_credential_key_missing"},503,cors);
    const tenantId = adminProvision[1];
    const b = await bodyJson<{username?:unknown;role?:unknown}>(req);
    if (typeof b?.username !== "string" || (b.role !== undefined && typeof b.role !== "string")) {
      return reply({error:"invalid_admin"},400,cors);
    }
    const username = b.username.trim().toLowerCase();
    const role = typeof b.role === "string" ? b.role : "admin";
    if (!/^[a-z0-9][a-z0-9._-]{2,39}$/.test(username) || !["owner","admin","operator","viewer"].includes(role)) return reply({error:"invalid_admin"},400,cors);
    const tenant = await env.DB.prepare("SELECT tenant_id FROM tenants WHERE tenant_id=?1 AND status='active'").bind(tenantId).first();
    if (!tenant) return reply({error:"tenant_not_found"},404,cors);
    const identity = await env.DB.prepare(
      "SELECT admin_id,status FROM admin_identities WHERE username=?1",
    ).bind(username).first<{admin_id:string;status:string}>();
    if (identity?.status !== undefined && identity.status !== "active") {
      return reply({error:"admin_identity_disabled"},409,cors);
    }
    const adminId = identity?.admin_id ?? crypto.randomUUID();
    const existingMembership = await env.DB.prepare("SELECT 1 FROM tenant_admins WHERE tenant_id=?1 AND admin_id=?2").bind(tenantId,adminId).first();
    if (existingMembership) return reply({error:"admin_already_assigned"},409,cors);
    const credential = randomHex(32);
    const envelope = await encryptAdminCredential(credential,env.ADMIN_CREDENTIAL_ENCRYPTION_KEY,tenantId,adminId);
    try {
      await env.DB.batch([
        env.DB.prepare("INSERT INTO admin_identities (admin_id,username,status,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,'active',?3,?3)").bind(adminId,username,now),
        env.DB.prepare("INSERT INTO tenant_admins (tenant_id,admin_id,role,status,created_at_utc_ms) VALUES (?1,?2,?3,'active',?4) ON CONFLICT(tenant_id,admin_id) DO UPDATE SET role=excluded.role,status='active'").bind(tenantId,adminId,role,now),
        env.DB.prepare("INSERT INTO tenant_admin_credentials (tenant_id,admin_id,credential_ciphertext,credential_nonce,credential_tag,key_version,updated_at_utc_ms) VALUES (?1,?2,?3,?4,?5,1,?6) ON CONFLICT(tenant_id,admin_id) DO UPDATE SET credential_ciphertext=excluded.credential_ciphertext,credential_nonce=excluded.credential_nonce,credential_tag=excluded.credential_tag,key_version=1,updated_at_utc_ms=excluded.updated_at_utc_ms")
          .bind(tenantId,adminId,envelope.ciphertext,envelope.nonce,envelope.tag,now),
      ]);
    } catch { return reply({error:"admin_provision_failed"},409,cors); }
    return reply({admin_id:adminId,username,tenant_id:tenantId,role,admin_hmac_secret:credential,warning:"Credential is shown once. Store it securely; it is not returned again."},201,cors);
  }

  if (path === "/v2/admin/auth/challenge" && req.method === "POST") {
    if (!env.ADMIN_CREDENTIAL_ENCRYPTION_KEY) return reply({error:"admin_credential_key_missing"},503,cors);
    const b = await bodyJson<{tenant_id?:unknown;username?:unknown}>(req);
    if (typeof b?.tenant_id !== "string" || typeof b.username !== "string") {
      return reply({error:"invalid_payload"},400,cors);
    }
    const tenantId = b.tenant_id.trim();
    const username = b.username.trim().toLowerCase();
    if (!tenantId || !/^[a-z0-9][a-z0-9._-]{2,39}$/.test(username)) return reply({error:"invalid_payload"},400,cors);
    const ip = req.headers.get("CF-Connecting-IP") ?? "unknown";
    const authLimit = await reserveActivationAttempt(env,username,ip,now,"admin-challenge");
    if (authLimit.limited) {
      return reply({error:"admin_auth_rate_limited",retry_after_seconds:authLimit.retryAfterSeconds},429,{
        ...cors,
        "Retry-After":String(authLimit.retryAfterSeconds),
      });
    }
    const row = await env.DB.prepare(
      `SELECT i.admin_id,c.credential_ciphertext,c.credential_nonce,c.credential_tag,c.key_version
       FROM admin_identities i JOIN tenant_admins m ON m.admin_id=i.admin_id
       JOIN tenant_admin_credentials c ON c.admin_id=i.admin_id AND c.tenant_id=m.tenant_id
       JOIN tenants t ON t.tenant_id=m.tenant_id
       WHERE i.username=?1 AND m.tenant_id=?2 AND i.status='active' AND m.status='active' AND t.status='active'`,
    ).bind(username,tenantId).first<{admin_id:string;credential_ciphertext:string;credential_nonce:string;credential_tag:string;key_version:number}>();
    if (!row) return reply({error:"admin_not_found"},404,cors);
    const challenge = randomHex(32);
    const nonce = randomHex(16);
    const expires = now + CHALLENGE_TTL;
    const id = crypto.randomUUID();
    await env.DB.prepare("INSERT INTO tenant_admin_challenges (challenge_id,challenge_hex,nonce,tenant_id,admin_id,expires_at_utc_ms,consumed,created_at_utc_ms) VALUES (?1,?2,?3,?4,?5,?6,0,?7)")
      .bind(id,challenge,nonce,tenantId,row.admin_id,expires,now).run();
    return reply({challenge_id:id,challenge_hex:challenge,nonce,expires_at_utc_ms:expires,server_utc_ms:now},200,cors);
  }

  if (path === "/v2/admin/auth/verify" && req.method === "POST") {
    if (!env.ADMIN_CREDENTIAL_ENCRYPTION_KEY) return reply({error:"admin_credential_key_missing"},503,cors);
    const b = await bodyJson<{challenge_id?:unknown;challenge_hex?:unknown;nonce?:unknown;hmac_tag_hex?:unknown}>(req);
    if (typeof b?.challenge_id !== "string" || typeof b.challenge_hex !== "string" ||
        typeof b.nonce !== "string" || typeof b.hmac_tag_hex !== "string" ||
        !/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(b.challenge_id) ||
        !/^[0-9a-f]{64}$/i.test(b.challenge_hex) ||
        !/^[0-9a-f]{32}$/i.test(b.nonce) ||
        !/^[0-9a-f]{64}$/i.test(b.hmac_tag_hex)) {
      return reply({error:"invalid_payload"},400,cors);
    }
    const ip = req.headers.get("CF-Connecting-IP") ?? "unknown";
    const authLimit = await reserveActivationAttempt(env,b.challenge_id,ip,now,"admin-verify");
    if (authLimit.limited) {
      return reply({error:"admin_auth_rate_limited",retry_after_seconds:authLimit.retryAfterSeconds},429,{
        ...cors,
        "Retry-After":String(authLimit.retryAfterSeconds),
      });
    }
    const row = await env.DB.prepare(
      `SELECT c.*,e.credential_ciphertext,e.credential_nonce,e.credential_tag,e.key_version
       FROM tenant_admin_challenges c JOIN tenant_admin_credentials e
       ON e.tenant_id=c.tenant_id AND e.admin_id=c.admin_id
       WHERE c.challenge_id=?1 AND c.challenge_hex=?2 AND c.nonce=?3 AND c.consumed=0 AND c.expires_at_utc_ms>?4`,
    ).bind(b.challenge_id,b.challenge_hex,b.nonce,now).first<TenantAdminChallengeRow>();
    if (!row) return reply({error:"challenge_invalid"},403,cors);
    const secret = await decryptAdminCredential(
      {ciphertext:row.credential_ciphertext,nonce:row.credential_nonce,tag:row.credential_tag},
      env.ADMIN_CREDENTIAL_ENCRYPTION_KEY,row.tenant_id,row.admin_id,
    );
    const expected = await hmacSha256Hex(secret,row.challenge_hex + ":" + row.nonce);
    if (!timingSafeEqualHex(expected,b.hmac_tag_hex)) return reply({error:"invalid_signature"},403,cors);
    const token = randomHex(32);
    const tokenHash = await pepperedHash(token,env.SESSION_SIGNING_SECRET);
    const expires = now + ADMIN_TTL;
    const issued = await env.DB.batch([
      env.DB.prepare("UPDATE tenant_admin_challenges SET consumed=1 WHERE challenge_id=?1 AND consumed=0 AND expires_at_utc_ms>?2")
        .bind(row.challenge_id,now),
      env.DB.prepare("INSERT INTO admin_sessions (token_hash,tenant_id,admin_id,expires_at_utc_ms,revoked,created_at_utc_ms) SELECT ?1,?2,?3,?4,0,?5 WHERE changes()=1")
        .bind(tokenHash,row.tenant_id,row.admin_id,expires,now),
    ]);
    if ((issued[0]?.meta?.changes ?? 0) !== 1 || (issued[1]?.meta?.changes ?? 0) !== 1) {
      return reply({error:"challenge_replayed"},409,cors);
    }
    return reply({verified:true,admin_proof_token:token,tenant_id:row.tenant_id,expires_at_utc_ms:expires},200,cors);
  }

  const adminSession = path === "/v2/admin/session";
  if (adminSession && req.method === "GET") {
    const tenantId = url.searchParams.get("tenant_id") ?? "";
    const ctx = await tenantAdmin(req,env,tenantId);
    return ctx ? reply({valid:true,tenant_id:ctx.tenantId,admin_id:ctx.adminId,role:ctx.role},200,cors) : reply({valid:false},401,cors);
  }
  if (path === "/v2/admin/logout" && req.method === "POST") {
    const proof = req.headers.get("X-Admin-Proof")?.trim() ?? "";
    if (proof.length < 32) return reply({error:"admin_proof_required"},401,cors);
    const hash = await pepperedHash(proof,env.SESSION_SIGNING_SECRET);
    const result = await env.DB.prepare("UPDATE admin_sessions SET revoked=1 WHERE token_hash=?1 AND admin_id IS NOT NULL AND revoked=0").bind(hash).run();
    return reply({revoked:(result.meta.changes ?? 0) === 1},200,cors);
  }

  const providers = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/providers$/);
  if (providers && (req.method === "GET" || req.method === "POST")) {
    const tenantId = providers[1];
    const ctx = await tenantAdmin(req,env,tenantId);
    if (!ctx) return reply({error:"tenant_admin_required"},403,cors);
    if (req.method === "GET") {
      const rows = await env.DB.prepare("SELECT provider_id,provider_name,base_url,key_version,metadata_json,status,created_at_utc_ms,updated_at_utc_ms FROM tenant_providers WHERE tenant_id=?1 ORDER BY created_at_utc_ms")
        .bind(tenantId).all();
      return reply({providers:rows.results ?? []},200,cors);
    }
    if (!canWrite(ctx.role)) return reply({error:"forbidden"},403,cors);
    if (!env.PROVIDER_ENCRYPTION_ROOT) return reply({error:"provider_encryption_key_missing"},503,cors);
    const b = await bodyJson<{provider_name?:unknown;base_url?:unknown;api_token?:unknown;metadata?:unknown}>(req);
    if (typeof b?.provider_name !== "string" || typeof b.api_token !== "string") {
      return reply({error:"invalid_provider_config"},400,cors);
    }
    const name = b.provider_name.trim();
    const baseUrl = validateProviderBaseUrl(b.base_url);
    const token = b.api_token.trim();
    if (!/^[A-Za-z0-9][A-Za-z0-9 ._-]{1,39}$/.test(name) || !baseUrl || token.length < 8 || token.length > 4096) return reply({error:"invalid_provider_config"},400,cors);
    const metadata = b?.metadata ?? {};
    let metadataJson: string;
    try { metadataJson = JSON.stringify(metadata) ?? "{}"; if (metadataJson.length > 4000 || !metadata || typeof metadata !== "object" || Array.isArray(metadata) || /token|secret|password|authorization|api[_-]?key/i.test(metadataJson)) throw new Error(); }
    catch { return reply({error:"invalid_provider_metadata"},400,cors); }
    const providerId = crypto.randomUUID();
    const sealed = await encryptTenantSecret(token,env.PROVIDER_ENCRYPTION_ROOT,tenantId,providerId,1);
    await env.DB.prepare(
      "INSERT INTO tenant_providers (provider_id,tenant_id,provider_name,base_url,token_ciphertext,token_nonce,token_tag,key_version,metadata_json,status,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,?3,?4,?5,?6,?7,1,?8,'active',?9,?9)",
    ).bind(providerId,tenantId,name,baseUrl,sealed.ciphertext,sealed.nonce,sealed.tag,metadataJson,now).run();
    await auditTenant(env,tenantId,"PROVIDER_CREATED","Provider " + name + " created");
    return reply({provider:{provider_id:providerId,provider_name:name,base_url:baseUrl,status:"active"},token_stored:true},201,cors);
  }

  const providerItem = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/providers\/([^/]+)$/);
  if (providerItem && req.method === "PUT") {
    const [,tenantId,providerId] = providerItem;
    const ctx = await tenantAdmin(req,env,tenantId);
    if (!ctx) return reply({error:"tenant_admin_required"},403,cors);
    if (!canWrite(ctx.role)) return reply({error:"forbidden"},403,cors);
    if (!env.PROVIDER_ENCRYPTION_ROOT) return reply({error:"provider_encryption_key_missing"},503,cors);
    const current = await env.DB.prepare("SELECT provider_id FROM tenant_providers WHERE tenant_id=?1 AND provider_id=?2").bind(tenantId,providerId).first();
    if (!current) return reply({error:"provider_not_found"},404,cors);
    const b = await bodyJson<{provider_name?:unknown;base_url?:unknown;api_token?:unknown;metadata?:unknown}>(req);
    if (typeof b?.provider_name !== "string" ||
        (b.api_token !== undefined && typeof b.api_token !== "string")) {
      return reply({error:"invalid_provider_config"},400,cors);
    }
    const name = b.provider_name.trim();
    const baseUrl = validateProviderBaseUrl(b.base_url);
    const token = typeof b.api_token === "string" ? b.api_token.trim() : "";
    if (!/^[A-Za-z0-9][A-Za-z0-9 ._-]{1,39}$/.test(name) || !baseUrl || (token.length > 0 && (token.length < 8 || token.length > 4096))) return reply({error:"invalid_provider_config"},400,cors);
    const metadata = b?.metadata ?? {};
    let metadataJson: string;
    try { metadataJson = JSON.stringify(metadata) ?? "{}"; if (metadataJson.length > 4000 || !metadata || typeof metadata !== "object" || Array.isArray(metadata) || /token|secret|password|authorization|api[_-]?key/i.test(metadataJson)) throw new Error(); }
    catch { return reply({error:"invalid_provider_metadata"},400,cors); }
    if (token) {
      const sealed = await encryptTenantSecret(token,env.PROVIDER_ENCRYPTION_ROOT,tenantId,providerId,1);
      await env.DB.prepare("UPDATE tenant_providers SET provider_name=?1,base_url=?2,token_ciphertext=?3,token_nonce=?4,token_tag=?5,key_version=1,metadata_json=?6,status='active',updated_at_utc_ms=?7 WHERE tenant_id=?8 AND provider_id=?9")
        .bind(name,baseUrl,sealed.ciphertext,sealed.nonce,sealed.tag,metadataJson,now,tenantId,providerId).run();
    } else {
      await env.DB.prepare("UPDATE tenant_providers SET provider_name=?1,base_url=?2,metadata_json=?3,status='active',updated_at_utc_ms=?4 WHERE tenant_id=?5 AND provider_id=?6")
        .bind(name,baseUrl,metadataJson,now,tenantId,providerId).run();
    }
    await auditTenant(env,tenantId,"PROVIDER_UPDATED","Provider " + name + " updated");
    return reply({provider:{provider_id:providerId,provider_name:name,base_url:baseUrl,status:"active"},token_stored:true},200,cors);
  }

  if (providerItem && req.method === "DELETE") {
    const [,tenantId,providerId] = providerItem;
    const ctx = await tenantAdmin(req,env,tenantId);
    if (!ctx) return reply({error:"tenant_admin_required"},403,cors);
    if (ctx.role !== "owner" && ctx.role !== "admin") return reply({error:"forbidden"},403,cors);
    const used = await env.DB.prepare("SELECT 1 FROM tenant_models WHERE tenant_id=?1 AND provider_id=?2 LIMIT 1").bind(tenantId,providerId).first();
    if (used) return reply({error:"provider_in_use"},409,cors);
    const result = await env.DB.prepare("DELETE FROM tenant_providers WHERE tenant_id=?1 AND provider_id=?2").bind(tenantId,providerId).run();
    return reply({deleted:(result.meta.changes ?? 0) === 1},200,cors);
  }

  const providerTest = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/providers\/([^/]+)\/test$/);
  if (providerTest && req.method === "POST") {
    const [,tenantId,providerId] = providerTest;
    const ctx = await tenantAdmin(req,env,tenantId);
    if (!ctx) return reply({error:"tenant_admin_required"},403,cors);
    if (!canWrite(ctx.role)) return reply({error:"forbidden"},403,cors);
    if (!env.PROVIDER_ENCRYPTION_ROOT) return reply({error:"provider_encryption_key_missing"},503,cors);
    const p = await env.DB.prepare("SELECT * FROM tenant_providers WHERE tenant_id=?1 AND provider_id=?2 AND status='active'").bind(tenantId,providerId).first<ProviderSecretRow>();
    if (!p) return reply({error:"provider_not_found"},404,cors);
    const safeBaseUrl = validateProviderBaseUrl(p.base_url);
    if (!safeBaseUrl) return reply({error:"provider_url_rejected"},503,cors);
    try {
      const token = await decryptTenantSecret(
        {ciphertext:p.token_ciphertext,nonce:p.token_nonce,tag:p.token_tag},
        env.PROVIDER_ENCRYPTION_ROOT,tenantId,providerId,p.key_version,
      );
      const response = await fetch(safeBaseUrl + "/models",{
        method:"GET",
        headers:{Authorization:"Bearer " + token,Accept:"application/json"},
        redirect:"manual",
        signal:AbortSignal.timeout(10000),
      });
      if (response.status >= 300 && response.status < 400) {
        return reply({reachable:false,error:"provider_redirect_blocked"},502,cors);
      }
      return reply({reachable:response.ok,status:response.status},200,cors);
    } catch {
      return reply({reachable:false,error:"provider_unavailable"},502,cors);
    }
  }

  const providerDiscover = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/providers\/([^/]+)\/discover-models$/);
  if (providerDiscover && req.method === "POST") {
    const [,tenantId,providerId] = providerDiscover;
    const ctx = await tenantAdmin(req,env,tenantId);
    if (!ctx) return reply({error:"tenant_admin_required"},403,cors);
    if (!canWrite(ctx.role)) return reply({error:"forbidden"},403,cors);
    if (!env.PROVIDER_ENCRYPTION_ROOT) return reply({error:"provider_encryption_key_missing"},503,cors);
    const provider = await env.DB.prepare("SELECT * FROM tenant_providers WHERE tenant_id=?1 AND provider_id=?2 AND status='active'")
      .bind(tenantId,providerId).first<ProviderSecretRow>();
    if (!provider) return reply({error:"provider_not_found"},404,cors);
    const safeBaseUrl = validateProviderBaseUrl(provider.base_url);
    if (!safeBaseUrl) return reply({error:"provider_url_rejected"},503,cors);
    let token: string;
    try {
      token = await decryptTenantSecret(
        {ciphertext:provider.token_ciphertext,nonce:provider.token_nonce,tag:provider.token_tag},
        env.PROVIDER_ENCRYPTION_ROOT,tenantId,providerId,provider.key_version,
      );
    } catch {
      return reply({error:"provider_credential_unavailable"},503,cors);
    }
    try {
      const response = await fetch(safeBaseUrl + "/models",{
        method:"GET",
        headers:{Authorization:"Bearer " + token,Accept:"application/json"},
        redirect:"manual",
        signal:AbortSignal.timeout(10000),
      });
      if (response.status >= 300 && response.status < 400) return reply({error:"provider_redirect_blocked"},502,cors);
      if (!response.ok) return reply({error:"provider_model_discovery_failed",provider_status:response.status},502,cors);
      const payload = await readJsonResponseLimited(response);
      if (!payload || typeof payload !== "object" || Array.isArray(payload)) return reply({error:"provider_model_catalog_invalid"},502,cors);
      const record = payload as Record<string,unknown>;
      const rawModels = Array.isArray(record.data) ? record.data : Array.isArray(record.models) ? record.models : null;
      if (!rawModels) return reply({error:"provider_model_catalog_invalid"},502,cors);
      const unique = new Map<string,{upstream_model_id:string;display_name:string}>();
      let inspected = 0;
      for (const item of rawModels) {
        if (inspected >= 100) break;
        inspected += 1;
        if (!item || typeof item !== "object" || Array.isArray(item)) continue;
        const model = item as Record<string,unknown>;
        const modelId = typeof model.id === "string" ? model.id.trim() : "";
        if (!/^[\x21-\x7e]{1,160}$/.test(modelId) || unique.has(modelId)) continue;
        const displayCandidate = typeof model.name === "string" ? model.name :
          typeof model.display_name === "string" ? model.display_name : modelId;
        const displayName = displayCandidate.trim().slice(0,80) || modelId;
        unique.set(modelId,{upstream_model_id:modelId,display_name:displayName});
        if (unique.size >= 100) break;
      }
      if (unique.size === 0) return reply({error:"provider_model_catalog_empty"},502,cors);
      return reply({provider_id:providerId,models:[...unique.values()],total_available:rawModels.length,truncated:rawModels.length>inspected},200,cors);
    } catch {
      return reply({error:"provider_model_discovery_failed"},502,cors);
    }
  }

  const models = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/models$/);
  if (models && (req.method === "GET" || req.method === "PUT")) {
    const tenantId = models[1];
    const ctx = await tenantAdmin(req,env,tenantId);
    if (!ctx) return reply({error:"tenant_admin_required"},403,cors);
    if (req.method === "GET") {
      const rows = await env.DB.prepare("SELECT public_model_id,provider_id,upstream_model_id,display_name,is_default,is_fallback,is_active,sort_order FROM tenant_models WHERE tenant_id=?1 ORDER BY sort_order")
        .bind(tenantId).all();
      return reply({models:rows.results ?? []},200,cors);
    }
    if (!canWrite(ctx.role)) return reply({error:"forbidden"},403,cors);
    const b = await bodyJson<{models?:Array<{public_model_id?:string;provider_id?:string;upstream_model_id?:string;display_name?:string;is_default?:boolean;is_fallback?:boolean;is_active?:boolean;sort_order?:number}>}>(req);
    if (!Array.isArray(b?.models) || b.models.length > 100 || b.models.some(model => !isRecord(model))) {
      return reply({error:"invalid_models"},400,cors);
    }
    if (b.models.some(m =>
      (m.is_default !== undefined && typeof m.is_default !== "boolean") ||
      (m.is_fallback !== undefined && typeof m.is_fallback !== "boolean") ||
      (m.is_active !== undefined && typeof m.is_active !== "boolean") ||
      (m.sort_order !== undefined && (!Number.isInteger(m.sort_order) || (m.sort_order as number) < 0))
    )) return reply({error:"invalid_model_flags"},400,cors);
    const defaults = b.models.filter(m => m.is_default === true).length;
    const fallbacks = b.models.filter(m => m.is_fallback === true).length;
    if (defaults > 1) return reply({error:"only_one_default_model_allowed"},400,cors);
    if (fallbacks > 1) return reply({error:"only_one_fallback_model_allowed"},400,cors);
    if (b.models.some(m => m.is_default === true && m.is_fallback === true)) return reply({error:"default_and_fallback_must_be_different"},400,cors);
    if (b.models.some(m => m.is_default === true && m.is_active === false)) return reply({error:"default_model_must_be_active"},400,cors);
    if (b.models.some(m => m.is_fallback === true && m.is_active === false)) return reply({error:"fallback_model_must_be_active"},400,cors);
    const providerIds = [...new Set(b.models.map(m => typeof m.provider_id === "string" ? m.provider_id.trim() : ""))];
    if (providerIds.some(id => !id)) return reply({error:"invalid_model"},400,cors);
    if (providerIds.length > 0) {
      const placeholders = providerIds.map((_,index) => "?"+(index+2)).join(",");
      const activeProviders = await env.DB.prepare(
        "SELECT provider_id FROM tenant_providers WHERE tenant_id=?1 AND status='active' AND provider_id IN ("+placeholders+")",
      ).bind(tenantId,...providerIds).all<{provider_id:string}>();
      const activeIds = new Set((activeProviders.results ?? []).map(row => row.provider_id));
      if (providerIds.some(id => !activeIds.has(id))) return reply({error:"model_provider_unavailable"},409,cors);
    }
    const statements: D1PreparedStatement[] = [env.DB.prepare("DELETE FROM tenant_models WHERE tenant_id=?1").bind(tenantId)];
    for (const m of b.models) {
      if (typeof m.public_model_id !== "string" || typeof m.provider_id !== "string" ||
          typeof m.upstream_model_id !== "string" || typeof m.display_name !== "string") {
        return reply({error:"invalid_model"},400,cors);
      }
      const publicId=m.public_model_id.trim(), providerId=m.provider_id.trim();
      const upstream=m.upstream_model_id.trim(), display=m.display_name.trim();
      if (!/^[a-zA-Z0-9._-]{1,80}$/.test(publicId) || !providerId || !upstream || upstream.length>160 || !display || display.length>80) return reply({error:"invalid_model"},400,cors);
      statements.push(env.DB.prepare("INSERT INTO tenant_models (tenant_id,public_model_id,provider_id,upstream_model_id,display_name,is_default,is_fallback,is_active,sort_order,created_at_utc_ms,updated_at_utc_ms) VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?10)")
        .bind(tenantId,publicId,providerId,upstream,display,m.is_default?1:0,m.is_fallback?1:0,m.is_active===false?0:1,Number.isInteger(m.sort_order)?m.sort_order:0,now));
    }
    try { await env.DB.batch(statements); } catch { return reply({error:"model_provider_tenant_mismatch"},409,cors); }
    return reply({saved:b.models.length,default_model:b.models.find(m=>m.is_default===true)?.public_model_id ?? null,fallback_model:b.models.find(m=>m.is_fallback===true)?.public_model_id ?? null},200,cors);
  }

  const packages = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/packages$/);
  if (packages && (req.method === "GET" || req.method === "PUT")) {
    const tenantId = packages[1];
    const ctx = await tenantAdmin(req,env,tenantId);
    if (!ctx) return reply({error:"tenant_admin_required"},403,cors);
    if (req.method === "GET") {
      const rows = await env.DB.prepare("SELECT id,name,duration_days,price_idr,currency,quota_note,is_active,sort_order,updated_at_utc_ms FROM voucher_packages WHERE tenant_id=?1 ORDER BY sort_order")
        .bind(tenantId).all();
      return reply({packages:rows.results ?? []},200,cors);
    }
    if (!canWrite(ctx.role)) return reply({error:"forbidden"},403,cors);
    const b = await bodyJson<{packages?:unknown}>(req);
    if (!Array.isArray(b?.packages) || b.packages.length>50 || b.packages.some(item => !isRecord(item))) {
      return reply({error:"invalid_packages"},400,cors);
    }
    // PUT is a full tenant-local sync: omitted packages are deactivated, never deleted.
    // Keep the operation atomic with the incoming upserts so a failed sync cannot hide packages.
    const statements: D1PreparedStatement[]=[
      env.DB.prepare("UPDATE voucher_packages SET is_active=0,updated_at_utc_ms=?1 WHERE tenant_id=?2")
        .bind(now,tenantId),
    ];
    for (const p of b.packages) {
      const id=typeof p.id==="string"?p.id.trim():"", name=typeof p.name==="string"?p.name.trim():"";
      const days=p.duration_days, price=p.price_idr;
      const currency=typeof p.currency==="string"?p.currency.toUpperCase():"IDR";
      const note=typeof p.quota_note==="string"?p.quota_note.trim():"";
      if (!/^[A-Za-z0-9._-]{1,64}$/.test(id)||!name||name.length>80||
          typeof days!=="number"||!Number.isInteger(days)||days<1||days>3650||
          typeof price!=="number"||!Number.isFinite(price)||price<=0||price>1e9||
          (p.currency!==undefined&&typeof p.currency!=="string")||
          (p.is_active!==undefined&&typeof p.is_active!=="boolean")||
          (p.sort_order!==undefined&&(typeof p.sort_order!=="number"||!Number.isInteger(p.sort_order)||p.sort_order<0))||
          !["IDR","USD"].includes(currency)||note.length>240) return reply({error:"invalid_package"},400,cors);
      statements.push(env.DB.prepare(
        "INSERT INTO voucher_packages (id,tenant_id,name,duration_days,price_idr,currency,quota_note,is_active,sort_order,updated_at_utc_ms) VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10) ON CONFLICT(tenant_id,id) DO UPDATE SET name=excluded.name,duration_days=excluded.duration_days,price_idr=excluded.price_idr,currency=excluded.currency,quota_note=excluded.quota_note,is_active=excluded.is_active,sort_order=excluded.sort_order,updated_at_utc_ms=excluded.updated_at_utc_ms",
      ).bind(id,tenantId,name,days,Math.round(price),currency,note,p.is_active===false?0:1,Number.isInteger(p.sort_order)?p.sort_order:0,now));
    }
    try { if(statements.length) await env.DB.batch(statements); } catch { return reply({error:"package_save_failed"},409,cors); }
    const savedCount=b.packages.length;
    await auditTenant(env,tenantId,"PACKAGES_SYNC","Saved " + savedCount + " packages");
    return reply({saved:savedCount},200,cors);
  }

  const buyers = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/buyers$/);
  if (buyers && req.method === "GET") {
    const tenantId = buyers[1];
    const ctx = await tenantAdmin(req,env,tenantId);
    if (!ctx) return reply({error:"tenant_admin_required"},403,cors);
    const rows = await env.DB.prepare(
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
    ).bind(tenantId,now).all();
    return reply({buyers:rows.results ?? []},200,cors);
  }

  const migrationCodeIssue = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/vouchers\/([^/]+)\/migration-code$/);
  if (migrationCodeIssue && req.method === "POST") {
    const [,tenantId,voucherId] = migrationCodeIssue;
    const ctx = await tenantAdmin(req,env,tenantId);
    if (!ctx) return reply({error:"tenant_admin_required"},403,cors);
    if (!canWrite(ctx.role)) return reply({error:"forbidden"},403,cors);
    const voucher = await env.DB.prepare(
      "SELECT id,username,expires_at_utc_ms,is_banned,bound_device_hash FROM vouchers WHERE tenant_id=?1 AND id=?2",
    ).bind(tenantId,voucherId).first<{id:string;username:string;expires_at_utc_ms:number;is_banned:number;bound_device_hash:string|null}>();
    if (!voucher || voucher.is_banned !== 0 || voucher.expires_at_utc_ms <= now || !voucher.bound_device_hash) return reply({error:"voucher_not_eligible"},404,cors);
    const migrationCode = "XIAO-MIG-" + randomHex(16).toUpperCase();
    const codeHash = await pepperedHash(migrationCode,env.VOUCHER_PEPPER);
    const expiresAt = now + MIGRATION_CODE_TTL;
    await env.DB.batch([
      env.DB.prepare("UPDATE migration_codes SET used=1 WHERE tenant_id=?1 AND voucher_id=?2 AND used=0").bind(tenantId,voucherId),
      env.DB.prepare("INSERT INTO migration_codes (code_hash,voucher_id,used,expires_at_utc_ms,created_at_utc_ms,tenant_id) VALUES (?1,?2,0,?3,?4,?5)")
        .bind(codeHash,voucherId,expiresAt,now,tenantId),
    ]);
    await auditTenant(env,tenantId,"MIGRATION_CODE_ISSUED","One-time device migration code issued for voucher "+voucherId);
    return reply({migration_code:migrationCode,expires_at_utc_ms:expiresAt,one_time:true},201,cors);
  }

  const vouchers = path.match(/^\/v2\/admin\/tenants\/([^/]+)\/vouchers$/);
  if (vouchers && (req.method === "GET" || req.method === "POST")) {
    const tenantId=vouchers[1];
    const ctx=await tenantAdmin(req,env,tenantId);
    if(!ctx) return reply({error:"tenant_admin_required"},403,cors);
    if(req.method==="GET"){
      const rows=await env.DB.prepare("SELECT id,username,package_id,created_at_utc_ms,expires_at_utc_ms,activated_at_utc_ms,is_banned,device_fingerprint_short FROM vouchers WHERE tenant_id=?1 ORDER BY created_at_utc_ms DESC LIMIT 500").bind(tenantId).all();
      return reply({vouchers:rows.results??[]},200,cors);
    }
    if(!canWrite(ctx.role)) return reply({error:"forbidden"},403,cors);
    const idem=(req.headers.get("Idempotency-Key")??"").trim();
    if(!/^[A-Za-z0-9._-]{16,64}$/.test(idem)) return reply({error:"invalid_idempotency_key"},400,cors);
    const b=await bodyJson<{username?:unknown;package_id?:unknown}>(req);
    if (typeof b?.username!=="string" || typeof b.package_id!=="string") {
      return reply({error:"invalid_payload"},400,cors);
    }
    const username=b.username.trim(), packageId=b.package_id.trim();
    if(!/^[A-Za-z0-9._-]{3,40}$/.test(username)||!packageId) return reply({error:"invalid_payload"},400,cors);
    if(!env.VOUCHER_RECOVERY_KEY) return reply({error:"voucher_recovery_key_missing"},503,cors);
    const idemKey=tenantId+":"+idem;
    const requestHash=await hmacSha256Hex(env.SESSION_SIGNING_SECRET,tenantId+":"+username+":"+packageId);
    const old=await env.DB.prepare("SELECT request_hash,encrypted_response,ciphertext_expires_at_utc_ms,voucher_id,voucher_hint,package_id FROM voucher_idempotency WHERE idempotency_key=?1 AND tenant_id=?2")
      .bind(idemKey,tenantId).first<VoucherIdempotencyRow>();
    if(old){
      if(old.request_hash!==requestHash) return reply({error:"idempotency_key_conflict"},409,cors);
      if(old.encrypted_response && now<old.ciphertext_expires_at_utc_ms){
        try { return reply({...JSON.parse(await decryptRecoveryPayload(old.encrypted_response,env.VOUCHER_RECOVERY_KEY,idemKey+":"+requestHash)),idempotent_replay:true},200,cors); } catch {}
      }
      return reply({voucher_id:old.voucher_id,voucher_hint:old.voucher_hint,package_id:old.package_id,voucher_code:null,idempotent_replay:true,recovery_expired:true},200,cors);
    }
    const pkg=await env.DB.prepare("SELECT id,name,duration_days,is_active FROM voucher_packages WHERE tenant_id=?1 AND id=?2").bind(tenantId,packageId).first<VoucherPackageRow>();
    if(!pkg||pkg.is_active!==1) return reply({error:"package_not_found_or_inactive"},404,cors);
    const voucherCode="XIAO-"+randomHex(4).toUpperCase()+"-"+randomHex(4).toUpperCase();
    const voucherId=crypto.randomUUID(), voucherHash=await pepperedHash(voucherCode,env.VOUCHER_PEPPER);
    const expires=now+pkg.duration_days*86400000, recoveryExpires=now+15*60*1000;
    const payload={voucher_id:voucherId,voucher_code:voucherCode,voucher_hint:voucherCode.slice(-4),username,package_id:packageId,package_name:pkg.name,duration_days:pkg.duration_days,created_at_utc_ms:now,expires_at_utc_ms:expires,recovery_expires_at_utc_ms:recoveryExpires,recovery_expired:false,idempotent_replay:false};
    const encrypted=await encryptRecoveryPayload(JSON.stringify(payload),env.VOUCHER_RECOVERY_KEY,idemKey+":"+requestHash);
    try {
      await env.DB.batch([
        env.DB.prepare("INSERT INTO vouchers (id,tenant_id,username,voucher_hash,expires_at_utc_ms,is_banned,created_at_utc_ms,package_id) VALUES (?1,?2,?3,?4,?5,0,?6,?7)")
          .bind(voucherId,tenantId,username,voucherHash,expires,now,packageId),
        env.DB.prepare("INSERT INTO voucher_idempotency (idempotency_key,tenant_id,request_hash,status,voucher_id,voucher_hint,package_id,response_status,encrypted_response,created_at_utc_ms,ciphertext_expires_at_utc_ms,ciphertext_purged_at_utc_ms) VALUES (?1,?2,?3,'completed',?4,?5,?6,201,?7,?8,?9,NULL)")
          .bind(idemKey,tenantId,requestHash,voucherId,voucherCode.slice(-4),packageId,encrypted,now,recoveryExpires),
      ]);
    } catch { return reply({error:"voucher_create_conflict"},409,cors); }
    await auditTenant(env,tenantId,"VOUCHER_CREATED","Voucher created for package "+packageId);
    return reply(payload,201,cors);
  }

  if (path === "/v2/vouchers/activate" && req.method === "POST") {
    const deviceHash=req.headers.get("X-Device-ID")??"";
    if(!/^[0-9a-f]{64}$/i.test(deviceHash)) return reply({error:"invalid_device_id"},400,cors);
    const b=await bodyJson<{username?:unknown;voucher_code?:unknown;nonce?:unknown}>(req);
    if (typeof b?.username!=="string" || typeof b.voucher_code!=="string" || typeof b.nonce!=="string") {
      return reply({error:"invalid_payload"},400,cors);
    }
    const username=b.username.trim(), voucherCode=b.voucher_code.trim(), nonce=b.nonce.trim();
    if(!/^[A-Za-z0-9._-]{3,40}$/.test(username)||voucherCode.length<8||voucherCode.length>64||nonce.length<12||nonce.length>128) return reply({error:"invalid_payload"},400,cors);
    const rateLimit=await reserveActivationAttempt(env,username,req.headers.get("CF-Connecting-IP")??"unknown",now);
    if(rateLimit.limited) return reply({error:"activation_rate_limited",retry_after_seconds:rateLimit.retryAfterSeconds},429,{...cors,"Retry-After":String(rateLimit.retryAfterSeconds)});
    await env.DB.prepare("DELETE FROM used_nonces WHERE expires_at_utc_ms<=?1").bind(now).run();
    const nonceResult=await env.DB.prepare("INSERT OR IGNORE INTO used_nonces (nonce,expires_at_utc_ms) VALUES (?1,?2)").bind(nonce,now+5*60*1000).run();
    if((nonceResult.meta.changes??0)!==1) return reply({error:"nonce_replayed"},409,cors);
    const voucherHash=await pepperedHash(voucherCode,env.VOUCHER_PEPPER);
    const voucher=await env.DB.prepare("SELECT v.id,v.tenant_id,v.username,v.expires_at_utc_ms,v.is_banned,v.package_id FROM vouchers v JOIN tenants t ON t.tenant_id=v.tenant_id AND t.status='active' WHERE v.voucher_hash=?1 AND v.username=?2")
      .bind(voucherHash,username).first<ActivatedVoucherRow>();
    if(!voucher||voucher.is_banned!==0||now>=voucher.expires_at_utc_ms) return reply({error:"invalid_voucher"},401,cors);
    const short=deviceHash.slice(0,4)+"…"+deviceHash.slice(-4);
    const token=randomHex(32), tokenHash=await pepperedHash(token,env.SESSION_SIGNING_SECRET);
    let activationBatch: D1Result[];
    try {
      activationBatch = await env.DB.batch([
        env.DB.prepare("UPDATE vouchers SET bound_device_hash=?1,device_fingerprint_short=?2,activated_at_utc_ms=?3 WHERE tenant_id=?4 AND id=?5 AND bound_device_hash IS NULL AND activated_at_utc_ms IS NULL AND is_banned=0 AND expires_at_utc_ms>?3 AND EXISTS (SELECT 1 FROM tenants t WHERE t.tenant_id=?4 AND t.status='active')")
          .bind(deviceHash,short,now,voucher.tenant_id,voucher.id),
        env.DB.prepare("INSERT INTO sessions (session_hash,tenant_id,voucher_id,device_hash,expires_at_utc_ms,revoked,created_at_utc_ms) SELECT ?1,?2,?3,?4,?5,0,?6 WHERE changes()=1")
          .bind(tokenHash,voucher.tenant_id,voucher.id,deviceHash,voucher.expires_at_utc_ms,now),
      ]);
    } catch {
      return reply({error:"voucher_activation_failed"},503,cors);
    }
    if ((activationBatch[0]?.meta?.changes ?? 0) !== 1 || (activationBatch[1]?.meta?.changes ?? 0) !== 1) {
      return reply({error:"voucher_already_activated"},409,cors);
    }
    await clearActivationRateLimit(env,rateLimit.keys);
    return reply({session_token:token,tenant_id:voucher.tenant_id,username,expires_at_utc_ms:voucher.expires_at_utc_ms,server_utc_ms:now},200,cors);
  }

  if (path === "/v2/vouchers/renew" && req.method === "POST") {
    const buyer = await getBuyer(req,env);
    if (!buyer) return reply({error:"unauthorized"},401,cors);
    const b = await bodyJson<{voucher_code?:unknown;nonce?:unknown}>(req);
    if (typeof b?.voucher_code!=="string" || typeof b.nonce!=="string") {
      return reply({error:"invalid_payload"},400,cors);
    }
    const voucherCode = b.voucher_code.trim();
    const nonce = b.nonce.trim();
    if (voucherCode.length < 8 || voucherCode.length > 64 || nonce.length < 12 || nonce.length > 128) {
      return reply({error:"invalid_payload"},400,cors);
    }

    const rateLimit = await reserveActivationAttempt(env,buyer.username,req.headers.get("CF-Connecting-IP") ?? "unknown",now);
    if (rateLimit.limited) {
      return reply({error:"activation_rate_limited",retry_after_seconds:rateLimit.retryAfterSeconds},429,{...cors,"Retry-After":String(rateLimit.retryAfterSeconds)});
    }

    const voucherHash = await pepperedHash(voucherCode,env.VOUCHER_PEPPER);
    const additionalVoucher = await env.DB.prepare(
      `SELECT id,created_at_utc_ms,expires_at_utc_ms,is_banned,bound_device_hash,activated_at_utc_ms
       FROM vouchers
       WHERE tenant_id=?1 AND voucher_hash=?2 AND username=?3 AND id<>?4`,
    ).bind(buyer.tenantId,voucherHash,buyer.username,buyer.voucherId).first<{
      id:string;created_at_utc_ms:number;expires_at_utc_ms:number;is_banned:number;
      bound_device_hash:string|null;activated_at_utc_ms:number|null;
    }>();
    if (!additionalVoucher || additionalVoucher.id === buyer.voucherId) {
      return reply({error:"renewal_voucher_invalid_or_used"},403,cors);
    }

    // Check the immutable renewal receipt before checking the consumed voucher's
    // current expiry/state. A retry must return the original committed outcome even
    // after the consumed voucher expires or its row is otherwise no longer reusable.
    const receipt = await env.DB.prepare(
      `SELECT r.active_voucher_id,r.device_hash,r.extended_by_ms,r.expires_at_utc_ms
       FROM voucher_renewals r
       WHERE r.tenant_id=?1 AND r.consumed_voucher_id=?2 AND r.active_voucher_id=?3`,
    ).bind(buyer.tenantId,additionalVoucher.id,buyer.voucherId).first<{
      active_voucher_id:string;device_hash:string;extended_by_ms:number;expires_at_utc_ms:number;
    }>();
    if (receipt) {
      if (receipt.device_hash !== buyer.deviceHash) {
        return reply({error:"renewal_voucher_invalid_or_used"},403,cors);
      }
      await clearActivationRateLimit(env,rateLimit.keys);
      return reply({
        renewed:true,
        replayed:true,
        tenant_id:buyer.tenantId,
        expires_at_utc_ms:receipt.expires_at_utc_ms,
        extended_by_ms:receipt.extended_by_ms,
        consumed_voucher_hint:voucherCode.slice(-4),
        server_utc_ms:now,
      },200,cors);
    }

    if (additionalVoucher.is_banned !== 0 || additionalVoucher.created_at_utc_ms > now ||
        additionalVoucher.expires_at_utc_ms <= now ||
        additionalVoucher.bound_device_hash !== null || additionalVoucher.activated_at_utc_ms !== null) {
      return reply({error:"renewal_voucher_invalid_or_used"},403,cors);
    }

    // Receipt lookup above must precede nonce reservation: if the original 200
    // response was lost, the client retries with the same nonce. The persisted
    // receipt proves this exact voucher/device renewal already committed, so return
    // the original result without attempting a second consume/extend transaction.
    await env.DB.prepare("DELETE FROM used_nonces WHERE expires_at_utc_ms<=?1").bind(now).run();
    const nonceResult = await env.DB.prepare("INSERT OR IGNORE INTO used_nonces (nonce,expires_at_utc_ms) VALUES (?1,?2)")
      .bind(nonce,now+5*60*1000).run();
    if ((nonceResult.meta.changes ?? 0) !== 1) return reply({error:"nonce_replayed"},409,cors);

    // Use the duration captured by the voucher's creation/expiry timestamps, not the
    // current package catalog value (which an Admin may have edited since issuing it).
    const extensionMs = additionalVoucher.expires_at_utc_ms - additionalVoucher.created_at_utc_ms;
    if (!Number.isSafeInteger(extensionMs) || extensionMs <= 0 || extensionMs > 3650*86400000) {
      return reply({error:"renewal_duration_invalid"},409,cors);
    }

    const shortFingerprint = buyer.deviceHash.slice(0,4)+"…"+buyer.deviceHash.slice(-4);
    let renewalBatch: D1Result[];
    try {
      renewalBatch = await env.DB.batch([
        // Consume the new voucher by binding it to the already-authenticated device.
        env.DB.prepare(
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
                 AND s.device_hash=?1 AND s.revoked=0 AND s.expires_at_utc_ms>?3
                 AND current.username=?7 AND current.bound_device_hash=?1
                 AND current.is_banned=0 AND current.expires_at_utc_ms>?3
             )`,
        ).bind(buyer.deviceHash,shortFingerprint,now,buyer.tenantId,additionalVoucher.id,voucherHash,buyer.username,buyer.sessionHash,buyer.voucherId),
        // Extend from the current expiry, preserving any time still remaining.
        env.DB.prepare(
          `UPDATE vouchers
           SET expires_at_utc_ms=expires_at_utc_ms+?1
           WHERE tenant_id=?2 AND id=?3 AND username=?4 AND bound_device_hash=?5
             AND is_banned=0 AND expires_at_utc_ms>?6 AND changes()=1`,
        ).bind(extensionMs,buyer.tenantId,buyer.voucherId,buyer.username,buyer.deviceHash,now),
        // Keep the exact authenticated session in step with the updated voucher expiry.
        env.DB.prepare(
          `UPDATE sessions
           SET expires_at_utc_ms=(
             SELECT v.expires_at_utc_ms FROM vouchers v
             WHERE v.tenant_id=?1 AND v.id=?2 AND v.bound_device_hash=?3 AND v.is_banned=0
           )
           WHERE session_hash=?4 AND tenant_id=?1 AND voucher_id=?2
             AND device_hash=?3 AND revoked=0 AND expires_at_utc_ms>?5 AND changes()=1`,
        ).bind(buyer.tenantId,buyer.voucherId,buyer.deviceHash,buyer.sessionHash,now),
        // Persist the receipt as the batch's commit guard. D1 batch is atomic on SQL
        // errors, but a zero-row UPDATE is not an error. If any preceding guarded
        // UPDATE did not affect exactly one row, changes() is not 1 here; the NULL
        // tenant_id violates NOT NULL and forces the entire batch to roll back.
        // The expiry subquery is also NOT NULL, so a missing active voucher aborts.
        env.DB.prepare(
          `INSERT INTO voucher_renewals
            (tenant_id,consumed_voucher_id,active_voucher_id,device_hash,extended_by_ms,expires_at_utc_ms,created_at_utc_ms)
           VALUES (
             CASE WHEN changes()=1 THEN ?1 ELSE NULL END,
             ?2,?3,?4,?5,
             (SELECT expires_at_utc_ms FROM vouchers
              WHERE tenant_id=?1 AND id=?3 AND bound_device_hash=?4 AND is_banned=0),
             ?6
           )`,
        ).bind(buyer.tenantId,additionalVoucher.id,buyer.voucherId,buyer.deviceHash,extensionMs,now),
      ]);
    } catch {
      return reply({error:"voucher_renewal_failed"},503,cors);
    }
    if ((renewalBatch[0]?.meta?.changes ?? 0) !== 1 ||
        (renewalBatch[1]?.meta?.changes ?? 0) !== 1 ||
        (renewalBatch[2]?.meta?.changes ?? 0) !== 1 ||
        (renewalBatch[3]?.meta?.changes ?? 0) !== 1) {
      return reply({error:"voucher_renewal_conflict"},409,cors);
    }

    await clearActivationRateLimit(env,rateLimit.keys);
    const updatedVoucher = await env.DB.prepare(
      "SELECT expires_at_utc_ms FROM vouchers WHERE tenant_id=?1 AND id=?2 AND bound_device_hash=?3",
    ).bind(buyer.tenantId,buyer.voucherId,buyer.deviceHash).first<{expires_at_utc_ms:number}>();
    if (!updatedVoucher) return reply({error:"voucher_renewal_state_unavailable"},503,cors);
    await auditTenant(env,buyer.tenantId,"VOUCHER_RENEWED","Additional voucher "+additionalVoucher.id+" added "+extensionMs+"ms to active voucher "+buyer.voucherId);
    return reply({
      renewed:true,
      replayed:false,
      tenant_id:buyer.tenantId,
      expires_at_utc_ms:updatedVoucher.expires_at_utc_ms,
      extended_by_ms:extensionMs,
      consumed_voucher_hint:voucherCode.slice(-4),
      server_utc_ms:now,
    },200,cors);
  }

  if (path === "/v2/vouchers/refresh" && req.method === "POST") {
    const buyer = await getBuyer(req,env);
    if (!buyer) return reply({error:"unauthorized"},401,cors);
    const voucher = await env.DB.prepare(
      "SELECT expires_at_utc_ms,is_banned FROM vouchers WHERE tenant_id=?1 AND id=?2",
    ).bind(buyer.tenantId,buyer.voucherId).first<{expires_at_utc_ms:number;is_banned:number}>();
    if (!voucher || voucher.is_banned !== 0 || voucher.expires_at_utc_ms <= now) return reply({error:"voucher_inactive"},401,cors);
    return reply({server_utc_ms:now,expires_at_utc_ms:voucher.expires_at_utc_ms,is_banned:false},200,cors);
  }

  if (path === "/v2/vouchers/migrate" && req.method === "POST") {
    const deviceHash = req.headers.get("X-Device-ID") ?? "";
    if (!/^[0-9a-f]{64}$/i.test(deviceHash)) return reply({error:"invalid_device_id"},400,cors);
    const b = await bodyJson<{username?:unknown;migration_code?:unknown;nonce?:unknown}>(req);
    if (typeof b?.username!=="string" || typeof b.migration_code!=="string" || typeof b.nonce!=="string") {
      return reply({error:"invalid_payload"},400,cors);
    }
    const username = b.username.trim();
    const migrationCode = b.migration_code.trim();
    const nonce = b.nonce.trim();
    if (!username || !migrationCode || nonce.length < 12) return reply({error:"invalid_payload"},400,cors);
    await env.DB.prepare("DELETE FROM used_nonces WHERE expires_at_utc_ms<=?1").bind(now).run();
    const nonceResult = await env.DB.prepare("INSERT OR IGNORE INTO used_nonces (nonce,expires_at_utc_ms) VALUES (?1,?2)")
      .bind(nonce,now+5*60*1000).run();
    if ((nonceResult.meta.changes ?? 0) !== 1) return reply({error:"nonce_replayed"},409,cors);
    const codeHash = await pepperedHash(migrationCode,env.VOUCHER_PEPPER);
    const migration = await env.DB.prepare(
      "SELECT m.voucher_id,m.tenant_id FROM migration_codes m JOIN tenants t ON t.tenant_id=m.tenant_id AND t.status='active' WHERE m.code_hash=?1 AND m.used=0 AND m.expires_at_utc_ms>?2",
    ).bind(codeHash,now).first<{voucher_id:string;tenant_id:string}>();
    if (!migration) return reply({error:"migration_code_invalid"},403,cors);
    const voucher = await env.DB.prepare(
      "SELECT id,username,expires_at_utc_ms,is_banned,bound_device_hash FROM vouchers WHERE tenant_id=?1 AND id=?2 AND username=?3",
    ).bind(migration.tenant_id,migration.voucher_id,username).first<{id:string;username:string;expires_at_utc_ms:number;is_banned:number;bound_device_hash:string|null}>();
    if (!voucher || voucher.is_banned !== 0 || voucher.expires_at_utc_ms <= now || !voucher.bound_device_hash) return reply({error:"voucher_not_eligible"},403,cors);
    const shortFingerprint = deviceHash.slice(0,4)+"…"+deviceHash.slice(-4);
    const sessionToken = randomHex(32);
    const sessionHash = await pepperedHash(sessionToken,env.SESSION_SIGNING_SECRET);
    let migrationBatch: D1Result[];
    try {
      // Consume the migration code only inside the same D1 batch as the device rebind.
      // The first UPDATE is conditional on an unused, unexpired code; the next statement
      // consumes that exact code only after the voucher row was successfully rebound.
      migrationBatch = await env.DB.batch([
        env.DB.prepare("UPDATE vouchers SET bound_device_hash=?1,device_fingerprint_short=?2 WHERE tenant_id=?3 AND id=?4 AND bound_device_hash IS NOT NULL AND bound_device_hash<>?1 AND is_banned=0 AND expires_at_utc_ms>?5 AND EXISTS (SELECT 1 FROM tenants WHERE tenant_id=?3 AND status='active') AND EXISTS (SELECT 1 FROM migration_codes WHERE tenant_id=?3 AND code_hash=?6 AND voucher_id=?4 AND used=0 AND expires_at_utc_ms>?5)")
          .bind(deviceHash,shortFingerprint,migration.tenant_id,voucher.id,now,codeHash),
        env.DB.prepare("UPDATE migration_codes SET used=1 WHERE tenant_id=?1 AND code_hash=?2 AND voucher_id=?3 AND used=0 AND expires_at_utc_ms>?4 AND changes()=1")
          .bind(migration.tenant_id,codeHash,voucher.id,now),
        env.DB.prepare("INSERT INTO sessions (session_hash,tenant_id,voucher_id,device_hash,expires_at_utc_ms,revoked,created_at_utc_ms) SELECT ?1,?2,?3,?4,?5,0,?6 WHERE changes()=1")
          .bind(sessionHash,migration.tenant_id,voucher.id,deviceHash,voucher.expires_at_utc_ms,now),
        env.DB.prepare("UPDATE sessions SET revoked=1 WHERE tenant_id=?1 AND voucher_id=?2 AND session_hash<>?3 AND revoked=0 AND EXISTS (SELECT 1 FROM sessions WHERE session_hash=?3 AND revoked=0)")
          .bind(migration.tenant_id,voucher.id,sessionHash),
      ]);
    } catch {
      return reply({error:"migration_session_issue_failed"},503,cors);
    }
    if ((migrationBatch[0]?.meta?.changes ?? 0) !== 1 ||
        (migrationBatch[1]?.meta?.changes ?? 0) !== 1 ||
        (migrationBatch[2]?.meta?.changes ?? 0) !== 1) {
      return reply({error:"voucher_rebind_failed"},409,cors);
    }
    await auditTenant(env,migration.tenant_id,"DEVICE_MIGRATE","Voucher device binding migrated for "+voucher.id);
    return reply({session_token:sessionToken,tenant_id:migration.tenant_id,username:voucher.username,voucher_hint:"MIGRATED",expires_at_utc_ms:voucher.expires_at_utc_ms,server_utc_ms:now,device_fingerprint_short:shortFingerprint},200,cors);
  }

  if ((path === "/v2/client/config" || path === "/v2/models") && req.method === "GET") {
    const buyer=await getBuyer(req,env);
    if(!buyer) return reply({error:"unauthorized"},401,cors);
    const tenant=await env.DB.prepare("SELECT slug,display_name FROM tenants WHERE tenant_id=?1 AND status='active'").bind(buyer.tenantId).first<TenantSummaryRow>();
    const rows=await env.DB.prepare("SELECT m.public_model_id,m.display_name,m.is_default,m.is_fallback,m.sort_order FROM tenant_models m JOIN tenant_providers p ON p.tenant_id=m.tenant_id AND p.provider_id=m.provider_id WHERE m.tenant_id=?1 AND m.is_active=1 AND p.status='active' ORDER BY m.sort_order")
      .bind(buyer.tenantId).all<TenantPublicModelRow>();
    const models=rows.results??[];
    const defaultModel=models.find(item=>item.is_default===1)?.public_model_id??null;
    const fallbackModel=models.find(item=>item.is_fallback===1)?.public_model_id??null;
    return reply(path==="/v2/client/config"?{tenant,models,default_model:defaultModel,fallback_model:fallbackModel}:{models,default_model:defaultModel,fallback_model:fallbackModel},200,cors);
  }

  if (path === "/v2/client/packages" && req.method === "GET") {
    const buyer=await getBuyer(req,env);
    if(!buyer) return reply({error:"unauthorized"},401,cors);
    const rows=await env.DB.prepare("SELECT id,name,duration_days,price_idr,currency,quota_note,is_active,sort_order,updated_at_utc_ms FROM voucher_packages WHERE tenant_id=?1 AND is_active=1 ORDER BY sort_order")
      .bind(buyer.tenantId).all();
    return reply({packages:rows.results ?? [],server_utc_ms:now},200,cors);
  }

  if (path === "/v2/chat/completions" && req.method === "POST") {
    const buyer=await getBuyer(req,env);
    if(!buyer) return reply({error:"unauthorized"},401,cors);
    if(!env.PROVIDER_ENCRYPTION_ROOT) return reply({error:"provider_encryption_key_missing"},503,cors);
    const b=await bodyJson<{model?:unknown;messages?:unknown;max_tokens?:unknown}>(req,9*1024*1024);
    const requestedModelId=typeof b?.model==="string"?b.model.trim():"";
    if ((b?.model!==undefined && (typeof b.model!=="string" || b.model.length>80)) ||
        !Array.isArray(b?.messages) || b.messages.length===0 || b.messages.length>100 ||
        (b.max_tokens!==undefined && (typeof b.max_tokens!=="number" || !Number.isInteger(b.max_tokens) || b.max_tokens<1))) {
      return reply({error:"invalid_chat_payload"},400,cors);
    }
    const messages=b.messages as unknown[];
    let imageCount=0, textBytes=0;
    for (const rawMessage of messages) {
      if (!isRecord(rawMessage)) return reply({error:"invalid_message"},400,cors);
      const message=rawMessage;
      if (typeof message.role!=="string" || !["system","user","assistant"].includes(message.role)) return reply({error:"invalid_message_role"},400,cors);
      if (typeof message.content !== "string" && !Array.isArray(message.content)) return reply({error:"invalid_message_content"},400,cors);
      if (typeof message.content === "string") {
        textBytes += new TextEncoder().encode(message.content).length;
      } else if (Array.isArray(message.content)) {
        for (const part of message.content) {
          if (!part || typeof part !== "object") return reply({error:"invalid_content_part"},400,cors);
          if (part.type === "text" && typeof part.text === "string") {
            textBytes += new TextEncoder().encode(part.text).length;
          } else if (part.type === "image_url" && part.image_url && typeof part.image_url === "object") {
            imageCount++;
            const imageUrl = part.image_url.url;
            if (typeof imageUrl !== "string" || !/^data:image\/(jpeg|png|webp);base64,[A-Za-z0-9+/=]+$/.test(imageUrl) || imageUrl.length > 7*1024*1024) return reply({error:"invalid_image_attachment"},413,cors);
          } else return reply({error:"unsupported_content_part"},400,cors);
        }
      } else return reply({error:"invalid_message_content"},400,cors);
    }
    if (imageCount > 4 || textBytes > 1024*1024 || new TextEncoder().encode(JSON.stringify(b)).length > 9*1024*1024) return reply({error:"chat_payload_too_large"},413,cors);

    const modelSql=`SELECT m.public_model_id,m.upstream_model_id,m.is_default,m.is_fallback,p.provider_id,p.base_url,p.token_ciphertext,p.token_nonce,p.token_tag,p.key_version
       FROM tenant_models m JOIN tenant_providers p ON p.tenant_id=m.tenant_id AND p.provider_id=m.provider_id
       WHERE m.tenant_id=?1 AND m.public_model_id=?2 AND m.is_active=1 AND p.status='active'`;
    const model=requestedModelId
      ? await env.DB.prepare(modelSql).bind(buyer.tenantId,requestedModelId).first<ChatProviderModelRow>()
      : await env.DB.prepare(`SELECT m.public_model_id,m.upstream_model_id,m.is_default,m.is_fallback,p.provider_id,p.base_url,p.token_ciphertext,p.token_nonce,p.token_tag,p.key_version
          FROM tenant_models m JOIN tenant_providers p ON p.tenant_id=m.tenant_id AND p.provider_id=m.provider_id
          WHERE m.tenant_id=?1 AND m.is_default=1 AND m.is_active=1 AND p.status='active' LIMIT 1`).bind(buyer.tenantId).first<ChatProviderModelRow>();
    if(!model) return reply({error:requestedModelId?"model_not_allowed":"default_model_not_configured"},requestedModelId?403:409,cors);

    const maxTokens=Math.max(1,Math.min(Number.isInteger(b.max_tokens)?Number(b.max_tokens):2048,4096));
    const providerRequest=async(candidate:ChatProviderModelRow):Promise<{response:Response|null;networkError:boolean}>=>{
      const base=validateProviderBaseUrl(candidate.base_url);
      if(!base) return {response:null,networkError:false};
      let token:string;
      try {
        token=await decryptTenantSecret({ciphertext:candidate.token_ciphertext,nonce:candidate.token_nonce,tag:candidate.token_tag},env.PROVIDER_ENCRYPTION_ROOT!,buyer.tenantId,candidate.provider_id,candidate.key_version);
      } catch {
        return {response:null,networkError:false};
      }
      try {
        const response=await fetch(base+"/chat/completions",{
          method:"POST",
          headers:{"Content-Type":"application/json",Authorization:"Bearer "+token},
          body:JSON.stringify({model:candidate.upstream_model_id,messages,stream:true,max_tokens:maxTokens}),
          redirect:"manual",
          signal:AbortSignal.timeout(30000),
        });
        return {response,networkError:false};
      } catch {
        return {response:null,networkError:true};
      }
    };

    const primary=await providerRequest(model);
    const primaryResponse=primary.response;
    const retryable=primary.networkError || !!primaryResponse && (primaryResponse.status===429 || primaryResponse.status>=500);
    let activeResponse=primaryResponse;
    let activeModelId=model.public_model_id;
    let fallbackFrom:string|null=null;
    let failureStatus=primaryResponse?.status??502;
    if(retryable){
      const fallback=await env.DB.prepare(
        `SELECT m.public_model_id,m.upstream_model_id,m.is_default,m.is_fallback,p.provider_id,p.base_url,p.token_ciphertext,p.token_nonce,p.token_tag,p.key_version
         FROM tenant_models m JOIN tenant_providers p ON p.tenant_id=m.tenant_id AND p.provider_id=m.provider_id
         WHERE m.tenant_id=?1 AND m.is_fallback=1 AND m.is_active=1 AND p.status='active' AND m.public_model_id<>?2 LIMIT 1`,
      ).bind(buyer.tenantId,model.public_model_id).first<ChatProviderModelRow>();
      if(fallback){
        const fallbackResult=await providerRequest(fallback);
        if(fallbackResult.response?.ok&&fallbackResult.response.body){
          activeResponse=fallbackResult.response;
          activeModelId=fallback.public_model_id;
          fallbackFrom=model.public_model_id;
        }else if(fallbackResult.response){
          failureStatus=fallbackResult.response.status;
        }
      }
    }
    if(!activeResponse?.ok||!activeResponse.body) return reply({error:retryable?"provider_unavailable":"provider_error",status:failureStatus},502,cors);
    const responseHeaders:Record<string,string>={
      "Content-Type":"text/event-stream; charset=utf-8",
      "Cache-Control":"no-store, no-cache, must-revalidate",
      "X-Xiao-Active-Model":activeModelId,
      ...cors,
    };
    if(fallbackFrom) responseHeaders["X-Xiao-Fallback-From"]=fallbackFrom;
    return new Response(activeResponse.body,{status:200,headers:responseHeaders});
  }

  return null;
}
