import test from "node:test";
import assert from "node:assert/strict";
import { adapterFor } from "../src/providers/registry.ts";
import { normalizeStream } from "../src/providers/stream.ts";

const input = {
  baseUrl: "https://api.vendor.net/v1",
  apiKey: "key-under-test",
  upstreamModel: "m-1",
  maxTokens: 64,
  messages: [
    { role: "system", content: "be brief" },
    { role: "user", content: [
      { type: "text", text: "what is this" },
      { type: "image_url", image_url: { url: "data:image/png;base64,AAAA" } },
    ] },
  ],
};

const sse = (...events) => events.map((e) => `data: ${typeof e === "string" ? e : JSON.stringify(e)}\n\n`).join("");

/** Delivers the text a few bytes at a time to exercise line reassembly. */
function chunked(text) {
  const bytes = new TextEncoder().encode(text);
  let offset = 0;
  return new ReadableStream({
    pull(controller) {
      if (offset >= bytes.length) return controller.close();
      controller.enqueue(bytes.slice(offset, offset + 7));
      offset += 7;
    },
  });
}

async function collect(stream) {
  const text = await new Response(stream).text();
  const payloads = text.split("\n").filter((l) => l.startsWith("data:")).map((l) => l.slice(5).trim());
  const chunks = payloads.filter((p) => p !== "[DONE]").map((p) => JSON.parse(p));
  return {
    answer: chunks.map((c) => c.choices[0]?.delta.content ?? "").join(""),
    finish: chunks.map((c) => c.choices[0]?.finish_reason).find(Boolean) ?? null,
    error: chunks.find((c) => c.error)?.error.code ?? null,
    models: [...new Set(chunks.map((c) => c.model))],
    done: payloads.at(-1) === "[DONE]",
    raw: text,
  };
}

const streams = {
  openai_compatible: sse(
    { choices: [{ delta: { role: "assistant" } }] },
    { choices: [{ delta: { content: "Halo " } }] },
    { choices: [{ delta: { content: "dunia" }, finish_reason: "stop" }] },
    "[DONE]",
  ),
  gemini_native: sse(
    { candidates: [{ content: { parts: [{ text: "secret thought", thought: true }, { text: "Halo " }] } }] },
    { candidates: [{ content: { parts: [{ text: "dunia" }] }, finishReason: "STOP" }] },
  ),
  claude_native: "event: message_start\n" + sse(
    { type: "message_start", message: {} },
    { type: "ping" },
    { type: "content_block_delta", delta: { type: "thinking_delta", thinking: "secret thought" } },
    { type: "content_block_delta", delta: { type: "text_delta", text: "Halo " } },
    { type: "content_block_delta", delta: { type: "text_delta", text: "dunia" } },
    { type: "message_delta", delta: { stop_reason: "end_turn" } },
    { type: "message_stop" },
  ),
};

for (const [type, upstream] of Object.entries(streams)) {
  test(`${type} stream is normalized to the Android format`, async () => {
    const result = await collect(await normalizeStream(chunked(upstream), adapterFor(type), "public-model"));
    assert.equal(result.answer, "Halo dunia");
    assert.equal(result.finish, "stop");
    assert.equal(result.done, true);
    assert.equal(result.error, null);
    assert.deepEqual(result.models, ["public-model"]);
    assert.equal(result.raw.includes("secret thought"), false);
  });
}

test("each adapter builds its native chat request with the key only in headers", () => {
  const openai = adapterFor("openai_compatible").chatRequest(input);
  assert.equal(openai.url, "https://api.vendor.net/v1/chat/completions");
  assert.equal(openai.headers.Authorization, "Bearer key-under-test");
  assert.equal(openai.body.stream, true);

  const gemini = adapterFor("gemini_native").chatRequest(input);
  assert.equal(gemini.url, "https://api.vendor.net/v1/models/m-1:streamGenerateContent?alt=sse");
  assert.equal(gemini.headers["x-goog-api-key"], "key-under-test");
  assert.deepEqual(gemini.body.systemInstruction, { parts: [{ text: "be brief" }] });
  assert.deepEqual(gemini.body.contents[0].parts[1], { inlineData: { mimeType: "image/png", data: "AAAA" } });

  const claude = adapterFor("claude_native").chatRequest(input);
  assert.equal(claude.url, "https://api.vendor.net/v1/messages");
  assert.equal(claude.headers["x-api-key"], "key-under-test");
  assert.equal(claude.headers["anthropic-version"], "2023-06-01");
  assert.equal(claude.body.system, "be brief");
  assert.equal(claude.body.max_tokens, 64);
  assert.equal(claude.body.messages[0].content[1].source.media_type, "image/png");

  for (const request of [openai, gemini, claude]) {
    assert.equal(request.url.includes("key-under-test"), false);
    assert.equal(JSON.stringify(request.body).includes("key-under-test"), false);
  }
});

test("each adapter reads its own model catalog", () => {
  assert.deepEqual(adapterFor("openai_compatible").parseModels({ data: [{ id: "a" }, { id: "a" }] }).models,
    [{ upstream_model_id: "a", display_name: "a" }]);
  const gemini = adapterFor("gemini_native").parseModels({
    models: [
      { name: "models/g-1", displayName: "G One", supportedGenerationMethods: ["generateContent"] },
      { name: "models/embed", supportedGenerationMethods: ["embedContent"] },
    ],
    nextPageToken: "next",
  });
  assert.deepEqual(gemini.models, [{ upstream_model_id: "g-1", display_name: "G One" }]);
  assert.equal(gemini.truncated, true);
  assert.deepEqual(adapterFor("claude_native").parseModels({ data: [{ id: "c-1", display_name: "C One" }] }).models,
    [{ upstream_model_id: "c-1", display_name: "C One" }]);
  assert.equal(adapterFor("claude_native").parseModels({ nope: true }), null);
});

test("a failure before the first token is reported so fallback can run", async () => {
  const claude = adapterFor("claude_native");
  const overloaded = sse({ type: "message_start" }, { type: "error", error: { type: "overloaded_error" } });
  assert.equal(await normalizeStream(chunked(overloaded), claude, "m"), null);
  assert.equal(await normalizeStream(chunked(""), claude, "m"), null);
});

test("a stream cut after the first token ends with a generic error, not upstream text", async () => {
  const upstream = sse({ choices: [{ delta: { content: "Ha" } }] }, { error: { message: "leaked sk-internal" } });
  const result = await collect(await normalizeStream(chunked(upstream), adapterFor("openai_compatible"), "m"));
  assert.equal(result.answer, "Ha");
  assert.equal(result.error, "provider_stream_error");
  assert.equal(result.done, false);
  assert.equal(result.raw.includes("sk-internal"), false);
});
