import test from "node:test";
import assert from "node:assert/strict";
import { validateProviderBaseUrl } from "../src/tenant.ts";

test("accepts administrator-configured public HTTPS provider hosts without a platform allowlist", () => {
  assert.equal(
    validateProviderBaseUrl("https://gateway.vendor.net/v1"),
    "https://gateway.vendor.net/v1",
  );
});

test("legacy allowlist input does not force a single provider hostname", () => {
  assert.equal(
    validateProviderBaseUrl("https://custom-provider.example.org/v1", "api.zephrouter.com"),
    "https://custom-provider.example.org/v1",
  );
});

test("accepts and normalizes a trailing DNS dot while removing query and fragment data", () => {
  assert.equal(
    validateProviderBaseUrl("https://gateway.vendor.net./v1?token=must-not-leak#fragment"),
    "https://gateway.vendor.net/v1",
  );
});

test("rejects insecure schemes, URL credentials, and nonstandard ports", () => {
  assert.equal(validateProviderBaseUrl("http://gateway.vendor.net/v1"), null);
  assert.equal(validateProviderBaseUrl("https://user:pass@gateway.vendor.net/v1"), null);
  assert.equal(validateProviderBaseUrl("https://gateway.vendor.net:8443/v1"), null);
});

test("rejects literal IP addresses and non-public/local DNS suffixes", () => {
  for (const host of [
    "127.0.0.1", "10.0.0.2", "192.168.1.2", "169.254.169.254",
    "[::1]", "localhost", "db.internal", "service.local", "host.test",
    "service.invalid", "private.home", "server.lan", "metadata.google.internal",
  ]) {
    assert.equal(validateProviderBaseUrl("https://" + host + "/v1"), null, host);
  }
});

test("rejects malformed, single-label, and wildcard-style hostnames", () => {
  assert.equal(validateProviderBaseUrl("not a URL"), null);
  assert.equal(validateProviderBaseUrl("https://database/v1"), null);
  assert.equal(validateProviderBaseUrl("https://*.vendor.net/v1"), null);
  assert.equal(validateProviderBaseUrl("https://gateway..vendor.net/v1"), null);
});
