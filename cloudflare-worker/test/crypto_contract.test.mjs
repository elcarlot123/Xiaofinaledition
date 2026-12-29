import test from "node:test";
import assert from "node:assert/strict";
import { webcrypto } from "node:crypto";

const encoder = new TextEncoder();
const decoder = new TextDecoder();
const cryptoApi = webcrypto;

function hexBytes(hex) {
  return Uint8Array.from(hex.match(/.{2}/g), (part) => Number.parseInt(part, 16));
}
async function derive(rootHex, tenantId, providerId) {
  const root = await cryptoApi.subtle.importKey("raw", hexBytes(rootHex), "HKDF", false, ["deriveKey"]);
  return cryptoApi.subtle.deriveKey(
    {name:"HKDF",hash:"SHA-256",salt:encoder.encode("xiao-provider-salt:v1:"+tenantId),info:encoder.encode("xiao/provider-api-token/v1/"+tenantId+"/"+providerId)},
    root,{name:"AES-GCM",length:256},false,["encrypt","decrypt"]
  );
}
async function seal(plain, root, tenant, provider, version=1) {
  const key=await derive(root,tenant,provider), nonce=cryptoApi.getRandomValues(new Uint8Array(12));
  const aad=encoder.encode("xiao-provider-token:v1:"+tenant+":"+provider+":"+version);
  const sealed=new Uint8Array(await cryptoApi.subtle.encrypt({name:"AES-GCM",iv:nonce,additionalData:aad,tagLength:128},key,encoder.encode(plain)));
  return {ciphertext:sealed.slice(0,-16),nonce,tag:sealed.slice(-16),version};
}
async function open(envelope, root, tenant, provider) {
  const key=await derive(root,tenant,provider);
  const aad=encoder.encode("xiao-provider-token:v1:"+tenant+":"+provider+":"+envelope.version);
  const data=new Uint8Array([...envelope.ciphertext,...envelope.tag]);
  return decoder.decode(await cryptoApi.subtle.decrypt({name:"AES-GCM",iv:envelope.nonce,additionalData:aad,tagLength:128},key,data));
}

test("AES-256-GCM provider token round-trip", async () => {
  const root="11".repeat(32), envelope=await seal("provider-secret-value",root,"seller_001","provider-a");
  assert.equal(await open(envelope,root,"seller_001","provider-a"),"provider-secret-value");
});
test("tenant/provider AAD prevents cross-tenant decryption", async () => {
  const root="22".repeat(32), envelope=await seal("provider-secret-value",root,"seller_001","provider-a");
  await assert.rejects(open(envelope,root,"seller_002","provider-a"));
  await assert.rejects(open(envelope,root,"seller_001","provider-b"));
});
test("AES-GCM authentication rejects ciphertext tampering", async () => {
  const root="33".repeat(32), envelope=await seal("provider-secret-value",root,"seller_001","provider-a");
  envelope.ciphertext[0]^=1;
  await assert.rejects(open(envelope,root,"seller_001","provider-a"));
});
