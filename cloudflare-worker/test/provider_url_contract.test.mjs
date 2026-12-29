import test from "node:test";
import assert from "node:assert/strict";
import { validateProviderBaseUrl } from "../src/tenant.ts";

const allowlist = "api.zephrouter.com,relay.example.net";

test("accepts HTTPS provider URLs on an exact allowlisted hostname", () => {
  assert.equal(validateProviderBaseUrl("https://api.zephrouter.com/v1", allowlist), "https://api.zephrouter.com/v1");
});

test("rejects hosts not present in the exact allowlist", () => {
  assert.equal(validateProviderBaseUrl("https://evil.example/v1", allowlist), null);
  assert.equal(validateProviderBaseUrl("https://api.zephrouter.com.evil.example/v1", allowlist), null);
});

test("rejects insecure schemes, URL credentials, and nonstandard ports", () => {
  assert.equal(validateProviderBaseUrl("http://api.zephrouter.com/v1", allowlist), null);
  assert.equal(validateProviderBaseUrl("https://user:pass@api.zephrouter.com/v1", allowlist), null);
  assert.equal(validateProviderBaseUrl("https://api.zephrouter.com:8443/v1", allowlist), null);
});

test("rejects local, private, link-local, and metadata targets", () => {
  const localAllowlist = "localhost,127.0.0.1,10.0.0.2,192.168.1.2,169.254.169.254,metadata.google.internal";
  for (const host of ["localhost", "127.0.0.1", "10.0.0.2", "192.168.1.2", "169.254.169.254", "metadata.google.internal"]) {
    assert.equal(validateProviderBaseUrl("https://" + host + "/v1", localAllowlist), null, host);
  }
});

test("rejects wildcard allowlist entries and malformed URLs", () => {
  assert.equal(validateProviderBaseUrl("https://sub.relay.example.net/v1", "*.relay.example.net"), null);
  assert.equal(validateProviderBaseUrl("not a URL", allowlist), null);
  assert.equal(validateProviderBaseUrl("https://api.zephrouter.com/v1", undefined), null);
});

test("strips query and fragment components before returning the outbound base URL", () => {
  assert.equal(
    validateProviderBaseUrl("https://api.zephrouter.com/v1?token=should-not-leak#fragment", allowlist),
    "https://api.zephrouter.com/v1",
  );
});
