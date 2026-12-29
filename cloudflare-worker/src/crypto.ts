const enc = new TextEncoder();

// Copy views into an owned ArrayBuffer to satisfy WebCrypto BufferSource typing
// across TypeScript DOM library versions and avoid SharedArrayBuffer ambiguity.
function toOwnedArrayBuffer(bytes: Uint8Array): ArrayBuffer {
  const copy = new Uint8Array(bytes.byteLength);
  copy.set(bytes);
  return copy.buffer;
}

export function toHex(bytes: ArrayBuffer | Uint8Array): string {
  const view = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  return Array.from(view)
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

export async function sha256Hex(input: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", enc.encode(input));
  return toHex(digest);
}

export async function pepperedHash(value: string, pepper: string): Promise<string> {
  return sha256Hex(`${pepper}:${value.trim()}`);
}

export function randomHex(byteLength: number): string {
  const arr = new Uint8Array(byteLength);
  crypto.getRandomValues(arr);
  return toHex(arr);
}

export function shortFingerprint(hashHex: string): string {
  const clean = hashHex.trim();
  if (clean.length <= 10) return "••••";
  return `${clean.slice(0, 4)}…${clean.slice(-4)}`;
}

export async function hmacSha256Hex(secret: string, message: string): Promise<string> {
  const key = await crypto.subtle.importKey(
    "raw",
    enc.encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const sig = await crypto.subtle.sign("HMAC", key, enc.encode(message));
  return toHex(sig);
}

export function timingSafeEqualHex(a: string, b: string): boolean {
  const cleanA = a.trim().toLowerCase();
  const cleanB = b.trim().toLowerCase();
  if (cleanA.length !== cleanB.length) return false;
  let diff = 0;
  for (let i = 0; i < cleanA.length; i++) {
    diff |= cleanA.charCodeAt(i) ^ cleanB.charCodeAt(i);
  }
  return diff === 0;
}


const recoveryEncoder = new TextEncoder();
const recoveryDecoder = new TextDecoder();

function hexToBytes(hex: string): Uint8Array {
  if (!/^[0-9a-fA-F]{64}$/.test(hex)) {
    throw new Error("VOUCHER_RECOVERY_KEY must be exactly 64 hexadecimal characters.");
  }
  const bytes = new Uint8Array(32);
  for (let i = 0; i < bytes.length; i++) {
    bytes[i] = Number.parseInt(hex.slice(i * 2, i * 2 + 2), 16);
  }
  return bytes;
}

function bytesToBase64(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
  return btoa(binary);
}

function base64ToBytes(value: string): Uint8Array {
  const binary = atob(value);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

/** AES-256-GCM recovery envelope. The idempotency key and request hash are authenticated as AAD. */
export async function encryptRecoveryPayload(
  plaintext: string,
  keyHex: string,
  aad: string,
): Promise<string> {
  const key = await crypto.subtle.importKey(
    "raw",
    toOwnedArrayBuffer(hexToBytes(keyHex)),
    { name: "AES-GCM" },
    false,
    ["encrypt"],
  );
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ciphertext = await crypto.subtle.encrypt(
    { name: "AES-GCM", iv: toOwnedArrayBuffer(iv), additionalData: toOwnedArrayBuffer(recoveryEncoder.encode(aad)), tagLength: 128 },
    key,
    toOwnedArrayBuffer(recoveryEncoder.encode(plaintext)),
  );
  return `v1:${bytesToBase64(iv)}:${bytesToBase64(new Uint8Array(ciphertext))}`;
}

export async function decryptRecoveryPayload(
  envelope: string,
  keyHex: string,
  aad: string,
): Promise<string> {
  const parts = envelope.split(":");
  if (parts.length !== 3 || parts[0] !== "v1") throw new Error("Unsupported recovery envelope.");
  const key = await crypto.subtle.importKey(
    "raw",
    toOwnedArrayBuffer(hexToBytes(keyHex)),
    { name: "AES-GCM" },
    false,
    ["decrypt"],
  );
  const plaintext = await crypto.subtle.decrypt(
    {
      name: "AES-GCM",
      iv: toOwnedArrayBuffer(base64ToBytes(parts[1])),
      additionalData: toOwnedArrayBuffer(recoveryEncoder.encode(aad)),
      tagLength: 128,
    },
    key,
    toOwnedArrayBuffer(base64ToBytes(parts[2])),
  );
  return recoveryDecoder.decode(plaintext);
}


function decodeBase64(value: string): Uint8Array {
  const binary = atob(value);
  return Uint8Array.from(binary, (char) => char.charCodeAt(0));
}

async function deriveProviderKey(rootHex: string, tenantId: string, providerId: string): Promise<CryptoKey> {
  const root = await crypto.subtle.importKey("raw", toOwnedArrayBuffer(hexToBytes(rootHex)), "HKDF", false, ["deriveKey"]);
  const salt = toOwnedArrayBuffer(enc.encode("xiao-provider-salt:v1:" + tenantId));
  const info = toOwnedArrayBuffer(enc.encode("xiao/provider-api-token/v1/" + tenantId + "/" + providerId));
  return crypto.subtle.deriveKey(
    { name: "HKDF", hash: "SHA-256", salt, info },
    root,
    { name: "AES-GCM", length: 256 },
    false,
    ["encrypt", "decrypt"],
  );
}

export interface AesGcmEnvelope {
  ciphertext: string;
  nonce: string;
  tag: string;
}

/** Encrypts a provider API token with a tenant/provider scoped HKDF-derived AES-256-GCM key. */
export async function encryptTenantSecret(
  plaintext: string,
  rootHex: string,
  tenantId: string,
  providerId: string,
  keyVersion = 1,
): Promise<AesGcmEnvelope> {
  if (!tenantId || !providerId || !plaintext) throw new Error("Missing provider encryption input.");
  const key = await deriveProviderKey(rootHex, tenantId, providerId);
  const nonce = crypto.getRandomValues(new Uint8Array(12));
  const aad = enc.encode("xiao-provider-token:v1:" + tenantId + ":" + providerId + ":" + keyVersion);
  const sealed = new Uint8Array(await crypto.subtle.encrypt(
    { name: "AES-GCM", iv: toOwnedArrayBuffer(nonce), additionalData: toOwnedArrayBuffer(aad), tagLength: 128 },
    key,
    toOwnedArrayBuffer(enc.encode(plaintext)),
  ));
  const split = sealed.length - 16;
  return {
    ciphertext: bytesToBase64(sealed.slice(0, split)),
    nonce: bytesToBase64(nonce),
    tag: bytesToBase64(sealed.slice(split)),
  };
}

export async function decryptTenantSecret(
  envelope: AesGcmEnvelope,
  rootHex: string,
  tenantId: string,
  providerId: string,
  keyVersion = 1,
): Promise<string> {
  const key = await deriveProviderKey(rootHex, tenantId, providerId);
  const aad = enc.encode("xiao-provider-token:v1:" + tenantId + ":" + providerId + ":" + keyVersion);
  const sealed = new Uint8Array([
    ...decodeBase64(envelope.ciphertext),
    ...decodeBase64(envelope.tag),
  ]);
  const plain = await crypto.subtle.decrypt(
    { name: "AES-GCM", iv: toOwnedArrayBuffer(decodeBase64(envelope.nonce)), additionalData: toOwnedArrayBuffer(aad), tagLength: 128 },
    key,
    toOwnedArrayBuffer(sealed),
  );
  return new TextDecoder().decode(plain);
}

/** Dedicated-key AES-256-GCM envelope for per-tenant Admin HMAC credentials. */
export async function encryptAdminCredential(
  plaintext: string,
  keyHex: string,
  tenantId: string,
  adminId: string,
): Promise<AesGcmEnvelope> {
  const key = await crypto.subtle.importKey("raw", toOwnedArrayBuffer(hexToBytes(keyHex)), { name: "AES-GCM"}, false, ["encrypt"]);
  const nonce = crypto.getRandomValues(new Uint8Array(12));
  const aad = enc.encode("xiao-admin-credential:v1:" + tenantId + ":" + adminId);
  const sealed = new Uint8Array(await crypto.subtle.encrypt(
    { name: "AES-GCM", iv: toOwnedArrayBuffer(nonce), additionalData: toOwnedArrayBuffer(aad), tagLength: 128 },
    key,
    toOwnedArrayBuffer(enc.encode(plaintext)),
  ));
  return {
    ciphertext: bytesToBase64(sealed.slice(0, -16)),
    nonce: bytesToBase64(nonce),
    tag: bytesToBase64(sealed.slice(-16)),
  };
}

export async function decryptAdminCredential(
  envelope: AesGcmEnvelope,
  keyHex: string,
  tenantId: string,
  adminId: string,
): Promise<string> {
  const key = await crypto.subtle.importKey("raw", toOwnedArrayBuffer(hexToBytes(keyHex)), { name: "AES-GCM"}, false, ["decrypt"]);
  const aad = enc.encode("xiao-admin-credential:v1:" + tenantId + ":" + adminId);
  const sealed = new Uint8Array([...decodeBase64(envelope.ciphertext), ...decodeBase64(envelope.tag)]);
  const plain = await crypto.subtle.decrypt(
    { name: "AES-GCM", iv: toOwnedArrayBuffer(decodeBase64(envelope.nonce)), additionalData: toOwnedArrayBuffer(aad), tagLength: 128 },
    key,
    toOwnedArrayBuffer(sealed),
  );
  return new TextDecoder().decode(plain);
}
