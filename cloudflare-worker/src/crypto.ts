const enc = new TextEncoder();
const dec = new TextDecoder();

const HEX_64_PATTERN = /^[0-9a-fA-F]{64}$/;
const HEX_ANY_LOWER_PATTERN = /^[0-9a-f]+$/;
const AES_GCM_NONCE_BYTES = 12;
const AES_GCM_TAG_BYTES = 16;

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
  const digest = await crypto.subtle.digest("SHA-256", toOwnedArrayBuffer(enc.encode(input)));
  return toHex(digest);
}

export async function pepperedHash(value: string, pepper: string): Promise<string> {
  if (typeof pepper !== "string" || pepper.trim().length === 0) {
    throw new Error("Pepper secret must not be empty.");
  }
  if (typeof value !== "string") {
    throw new Error("Hash input value must be a string.");
  }
  return sha256Hex(`${pepper}:${value.trim()}`);
}

export function randomHex(byteLength: number): string {
  if (!Number.isInteger(byteLength) || byteLength < 1 || byteLength > 1024) {
    throw new Error("byteLength must be an integer between 1 and 1024.");
  }
  const arr = new Uint8Array(byteLength);
  crypto.getRandomValues(arr);
  return toHex(arr);
}

export function shortFingerprint(hashHex: string): string {
  const clean = typeof hashHex === "string" ? hashHex.trim() : "";
  if (clean.length <= 10) return "••••";
  return `${clean.slice(0, 4)}…${clean.slice(-4)}`;
}

export async function hmacSha256Hex(secret: string, message: string): Promise<string> {
  if (typeof secret !== "string" || secret.trim().length === 0) {
    throw new Error("HMAC secret must not be empty.");
  }
  if (typeof message !== "string") {
    throw new Error("HMAC message must be a string.");
  }
  const key = await crypto.subtle.importKey(
    "raw",
    toOwnedArrayBuffer(enc.encode(secret)),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const sig = await crypto.subtle.sign("HMAC", key, toOwnedArrayBuffer(enc.encode(message)));
  return toHex(sig);
}

export function timingSafeEqualHex(a: string, b: string): boolean {
  if (typeof a !== "string" || typeof b !== "string") return false;
  const cleanA = a.trim().toLowerCase();
  const cleanB = b.trim().toLowerCase();
  if (cleanA.length === 0 || cleanA.length !== cleanB.length) return false;
  if (!HEX_ANY_LOWER_PATTERN.test(cleanA) || !HEX_ANY_LOWER_PATTERN.test(cleanB)) return false;
  let diff = 0;
  for (let i = 0; i < cleanA.length; i++) {
    diff |= cleanA.charCodeAt(i) ^ cleanB.charCodeAt(i);
  }
  return diff === 0;
}

function hexToBytes(hex: string, keyName = "Encryption key"): Uint8Array {
  if (typeof hex !== "string" || !HEX_64_PATTERN.test(hex)) {
    throw new Error(`${keyName} must be exactly 64 hexadecimal characters.`);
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
  if (typeof value !== "string") {
    throw new Error("Base64 input must be a string.");
  }
  const binary = atob(value);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

function concatBytes(first: Uint8Array, second: Uint8Array): Uint8Array {
  const combined = new Uint8Array(first.byteLength + second.byteLength);
  combined.set(first, 0);
  combined.set(second, first.byteLength);
  return combined;
}

/** AES-256-GCM recovery envelope. The idempotency key and request hash are authenticated as AAD. */
export async function encryptRecoveryPayload(
  plaintext: string,
  keyHex: string,
  aad: string,
): Promise<string> {
  if (typeof plaintext !== "string" || typeof aad !== "string" || aad.length === 0) {
    throw new Error("Missing recovery encryption input.");
  }
  const key = await crypto.subtle.importKey(
    "raw",
    toOwnedArrayBuffer(hexToBytes(keyHex, "VOUCHER_RECOVERY_KEY")),
    { name: "AES-GCM" },
    false,
    ["encrypt"],
  );
  const iv = crypto.getRandomValues(new Uint8Array(AES_GCM_NONCE_BYTES));
  const ciphertext = await crypto.subtle.encrypt(
    {
      name: "AES-GCM",
      iv: toOwnedArrayBuffer(iv),
      additionalData: toOwnedArrayBuffer(enc.encode(aad)),
      tagLength: AES_GCM_TAG_BYTES * 8,
    },
    key,
    toOwnedArrayBuffer(enc.encode(plaintext)),
  );
  return `v1:${bytesToBase64(iv)}:${bytesToBase64(new Uint8Array(ciphertext))}`;
}

export async function decryptRecoveryPayload(
  envelope: string,
  keyHex: string,
  aad: string,
): Promise<string> {
  if (typeof envelope !== "string" || typeof aad !== "string" || aad.length === 0) {
    throw new Error("Missing recovery decryption input.");
  }
  const parts = envelope.split(":");
  if (parts.length !== 3 || parts[0] !== "v1") {
    throw new Error("Unsupported recovery envelope.");
  }
  const iv = base64ToBytes(parts[1]);
  const ciphertext = base64ToBytes(parts[2]);
  if (iv.byteLength !== AES_GCM_NONCE_BYTES) {
    throw new Error("Invalid recovery nonce length.");
  }
  if (ciphertext.byteLength < AES_GCM_TAG_BYTES) {
    throw new Error("Invalid recovery ciphertext length.");
  }
  const key = await crypto.subtle.importKey(
    "raw",
    toOwnedArrayBuffer(hexToBytes(keyHex, "VOUCHER_RECOVERY_KEY")),
    { name: "AES-GCM" },
    false,
    ["decrypt"],
  );
  const plaintext = await crypto.subtle.decrypt(
    {
      name: "AES-GCM",
      iv: toOwnedArrayBuffer(iv),
      additionalData: toOwnedArrayBuffer(enc.encode(aad)),
      tagLength: AES_GCM_TAG_BYTES * 8,
    },
    key,
    toOwnedArrayBuffer(ciphertext),
  );
  return dec.decode(plaintext);
}

async function deriveProviderKey(
  rootHex: string,
  tenantId: string,
  providerId: string,
): Promise<CryptoKey> {
  const root = await crypto.subtle.importKey(
    "raw",
    toOwnedArrayBuffer(hexToBytes(rootHex, "PROVIDER_ENCRYPTION_ROOT")),
    "HKDF",
    false,
    ["deriveKey"],
  );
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
  if (!tenantId || !providerId || !plaintext) {
    throw new Error("Missing provider encryption input.");
  }
  if (!Number.isInteger(keyVersion) || keyVersion < 1) {
    throw new Error("Invalid provider key version.");
  }
  const key = await deriveProviderKey(rootHex, tenantId, providerId);
  const nonce = crypto.getRandomValues(new Uint8Array(AES_GCM_NONCE_BYTES));
  const aad = enc.encode("xiao-provider-token:v1:" + tenantId + ":" + providerId + ":" + keyVersion);
  const sealed = new Uint8Array(await crypto.subtle.encrypt(
    {
      name: "AES-GCM",
      iv: toOwnedArrayBuffer(nonce),
      additionalData: toOwnedArrayBuffer(aad),
      tagLength: AES_GCM_TAG_BYTES * 8,
    },
    key,
    toOwnedArrayBuffer(enc.encode(plaintext)),
  ));
  const split = sealed.length - AES_GCM_TAG_BYTES;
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
  if (!envelope || !tenantId || !providerId) {
    throw new Error("Missing provider decryption input.");
  }
  if (!Number.isInteger(keyVersion) || keyVersion < 1) {
    throw new Error("Invalid provider key version.");
  }
  const nonce = base64ToBytes(envelope.nonce);
  const ciphertext = base64ToBytes(envelope.ciphertext);
  const tag = base64ToBytes(envelope.tag);
  if (nonce.byteLength !== AES_GCM_NONCE_BYTES) {
    throw new Error("Invalid provider nonce length.");
  }
  if (tag.byteLength !== AES_GCM_TAG_BYTES) {
    throw new Error("Invalid provider tag length.");
  }
  const key = await deriveProviderKey(rootHex, tenantId, providerId);
  const aad = enc.encode("xiao-provider-token:v1:" + tenantId + ":" + providerId + ":" + keyVersion);
  const sealed = concatBytes(ciphertext, tag);
  const plain = await crypto.subtle.decrypt(
    {
      name: "AES-GCM",
      iv: toOwnedArrayBuffer(nonce),
      additionalData: toOwnedArrayBuffer(aad),
      tagLength: AES_GCM_TAG_BYTES * 8,
    },
    key,
    toOwnedArrayBuffer(sealed),
  );
  return dec.decode(plain);
}

/** Dedicated-key AES-256-GCM envelope for per-tenant Admin HMAC credentials. */
export async function encryptAdminCredential(
  plaintext: string,
  keyHex: string,
  tenantId: string,
  adminId: string,
): Promise<AesGcmEnvelope> {
  if (!tenantId || !adminId || !plaintext) {
    throw new Error("Missing admin credential encryption input.");
  }
  const key = await crypto.subtle.importKey(
    "raw",
    toOwnedArrayBuffer(hexToBytes(keyHex, "ADMIN_CREDENTIAL_ENCRYPTION_KEY")),
    { name: "AES-GCM" },
    false,
    ["encrypt"],
  );
  const nonce = crypto.getRandomValues(new Uint8Array(AES_GCM_NONCE_BYTES));
  const aad = enc.encode("xiao-admin-credential:v1:" + tenantId + ":" + adminId);
  const sealed = new Uint8Array(await crypto.subtle.encrypt(
    {
      name: "AES-GCM",
      iv: toOwnedArrayBuffer(nonce),
      additionalData: toOwnedArrayBuffer(aad),
      tagLength: AES_GCM_TAG_BYTES * 8,
    },
    key,
    toOwnedArrayBuffer(enc.encode(plaintext)),
  ));
  const split = sealed.length - AES_GCM_TAG_BYTES;
  return {
    ciphertext: bytesToBase64(sealed.slice(0, split)),
    nonce: bytesToBase64(nonce),
    tag: bytesToBase64(sealed.slice(split)),
  };
}

export async function decryptAdminCredential(
  envelope: AesGcmEnvelope,
  keyHex: string,
  tenantId: string,
  adminId: string,
): Promise<string> {
  if (!envelope || !tenantId || !adminId) {
    throw new Error("Missing admin credential decryption input.");
  }
  const nonce = base64ToBytes(envelope.nonce);
  const ciphertext = base64ToBytes(envelope.ciphertext);
  const tag = base64ToBytes(envelope.tag);
  if (nonce.byteLength !== AES_GCM_NONCE_BYTES) {
    throw new Error("Invalid admin credential nonce length.");
  }
  if (tag.byteLength !== AES_GCM_TAG_BYTES) {
    throw new Error("Invalid admin credential tag length.");
  }
  const key = await crypto.subtle.importKey(
    "raw",
    toOwnedArrayBuffer(hexToBytes(keyHex, "ADMIN_CREDENTIAL_ENCRYPTION_KEY")),
    { name: "AES-GCM" },
    false,
    ["decrypt"],
  );
  const aad = enc.encode("xiao-admin-credential:v1:" + tenantId + ":" + adminId);
  const sealed = concatBytes(ciphertext, tag);
  const plain = await crypto.subtle.decrypt(
    {
      name: "AES-GCM",
      iv: toOwnedArrayBuffer(nonce),
      additionalData: toOwnedArrayBuffer(aad),
      tagLength: AES_GCM_TAG_BYTES * 8,
    },
    key,
    toOwnedArrayBuffer(sealed),
  );
  return dec.decode(plain);
}
