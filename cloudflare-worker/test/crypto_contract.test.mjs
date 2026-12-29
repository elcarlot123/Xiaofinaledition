import test from "node:test";
import assert from "node:assert/strict";
import {
  encryptTenantSecret,
  decryptTenantSecret,
  encryptAdminCredential,
  decryptAdminCredential,
  encryptRecoveryPayload,
  decryptRecoveryPayload,
} from "../src/crypto.ts";

const root = "11".repeat(32);
const adminKey = "22".repeat(32);
const recoveryKey = "33".repeat(32);

test("provider token AES-256-GCM round-trip uses production implementation", async () => {
  const envelope = await encryptTenantSecret("provider-secret-value", root, "seller_001", "provider-a");
  assert.equal(await decryptTenantSecret(envelope, root, "seller_001", "provider-a"), "provider-secret-value");
  assert.equal(envelope.nonce.length > 0, true);
  assert.equal(envelope.tag.length > 0, true);
});

test("provider token AAD prevents cross-tenant and cross-provider decryption", async () => {
  const envelope = await encryptTenantSecret("provider-secret-value", root, "seller_001", "provider-a");
  await assert.rejects(decryptTenantSecret(envelope, root, "seller_002", "provider-a"));
  await assert.rejects(decryptTenantSecret(envelope, root, "seller_001", "provider-b"));
});

test("provider ciphertext tampering is rejected", async () => {
  const envelope = await encryptTenantSecret("provider-secret-value", root, "seller_001", "provider-a");
  const bytes = Uint8Array.from(atob(envelope.ciphertext), c => c.charCodeAt(0));
  bytes[0] ^= 1;
  const tampered = {...envelope, ciphertext:btoa(String.fromCharCode(...bytes))};
  await assert.rejects(decryptTenantSecret(tampered, root, "seller_001", "provider-a"));
});

test("Seller Admin credential uses separate-key AES-GCM and admin-bound AAD", async () => {
  const envelope = await encryptAdminCredential("seller-admin-hmac", adminKey, "seller_001", "admin-1");
  assert.equal(await decryptAdminCredential(envelope, adminKey, "seller_001", "admin-1"), "seller-admin-hmac");
  await assert.rejects(decryptAdminCredential(envelope, adminKey, "seller_002", "admin-1"));
  await assert.rejects(decryptAdminCredential(envelope, adminKey, "seller_001", "admin-2"));
});

test("voucher recovery encryption authenticates its idempotency AAD", async () => {
  const envelope = await encryptRecoveryPayload("voucher-recovery-payload", recoveryKey, "idem-1:request-hash");
  assert.equal(await decryptRecoveryPayload(envelope, recoveryKey, "idem-1:request-hash"), "voucher-recovery-payload");
  await assert.rejects(decryptRecoveryPayload(envelope, recoveryKey, "idem-2:request-hash"));
});
