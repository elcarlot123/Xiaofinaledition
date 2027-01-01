/** OpenAI-compatible Chat Completions adapter. */
import { asRecord, collectModels, parseJsonRecord } from "./shared";
import type { FinishReason, ProviderAdapter, ProviderEvent } from "./types";

function finishReason(value: unknown): FinishReason | undefined {
  if (typeof value !== "string" || !value) return undefined;
  if (value === "length") return "length";
  if (value === "content_filter") return "content_filter";
  return "stop";
}

export const openAiAdapter: ProviderAdapter = {
  modelsRequest(baseUrl, apiKey) {
    return { url: `${baseUrl}/models`, headers: { Authorization: `Bearer ${apiKey}`, Accept: "application/json" } };
  },

  parseModels(payload) {
    const record = asRecord(payload);
    const raw = Array.isArray(record?.data) ? record.data : Array.isArray(record?.models) ? record.models : null;
    if (!raw) return null;
    return collectModels(raw, (model) => ({ id: model.id, name: model.name ?? model.display_name }), false);
  },

  chatRequest({ baseUrl, apiKey, upstreamModel, messages, maxTokens }) {
    return {
      url: `${baseUrl}/chat/completions`,
      headers: { "Content-Type": "application/json", Authorization: `Bearer ${apiKey}` },
      body: { model: upstreamModel, messages, stream: true, max_tokens: maxTokens },
    };
  },

  parseEvent(data): ProviderEvent {
    if (data === "[DONE]") return { finish: "stop" };
    const record = parseJsonRecord(data);
    if (!record || record.error) return { error: true };
    const choice = asRecord(Array.isArray(record.choices) ? record.choices[0] : null);
    const content = asRecord(choice?.delta)?.content;
    return {
      text: typeof content === "string" && content ? content : undefined,
      finish: finishReason(choice?.finish_reason),
    };
  },
};
