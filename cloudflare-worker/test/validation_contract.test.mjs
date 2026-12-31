import test from "node:test";
import assert from "node:assert/strict";
import {
  isBooleanFlag,
  isBoundedString,
  isPositiveInteger,
  isRecord,
  parseJsonObject,
} from "../src/validation.ts";

test("isRecord accepts only non-null non-array objects", () => {
  assert.equal(isRecord({ value: 1 }), true);
  assert.equal(isRecord(null), false);
  assert.equal(isRecord([]), false);
  assert.equal(isRecord("object"), false);
});

test("parseJsonObject rejects malformed JSON and non-object JSON roots", async () => {
  assert.deepEqual(await parseJsonObject(new Request("https://worker.test", {
    method: "POST", body: JSON.stringify({ ok: true }),
  })), { ok: true });
  assert.equal(await parseJsonObject(new Request("https://worker.test", {
    method: "POST", body: JSON.stringify([1, 2]),
  })), null);
  assert.equal(await parseJsonObject(new Request("https://worker.test", {
    method: "POST", body: "{",
  })), null);
});

test("scalar validators enforce exact runtime types and bounds", () => {
  assert.equal(isBoundedString("abc", 2, 3), true);
  assert.equal(isBoundedString(" ", 1, 3), false);
  assert.equal(isBoundedString(12, 1, 3), false);
  assert.equal(isBooleanFlag(false), true);
  assert.equal(isBooleanFlag("false"), false);
  assert.equal(isPositiveInteger(3, 5), true);
  assert.equal(isPositiveInteger(0), false);
  assert.equal(isPositiveInteger(6, 5), false);
  assert.equal(isPositiveInteger("3"), false);
});

test("parseJsonObject rejects payloads exceeding the configured byte limit", async () => {
  const request = new Request("https://worker.test", {
    method: "POST",
    body: JSON.stringify({ payload: "x".repeat(128) }),
  });
  assert.equal(await parseJsonObject(request, 32), null);
});
