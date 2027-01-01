/** Native Claude adapter (Messages API). Base URL example: .../v1 */
import { asRecord, collectModels, parseDataUrl, parseJsonRecord } from "./shared";
import type { ChatMessage, FinishReason, ProviderAdapter, ProviderEvent } from "./types";

const ANTHROPIC_VERSION = "2023-06-01";

function toBlocks(content: ChatMessage["content"]): Array<Record<string, unknown>> {
  if (typeof content === "string") return content ? [{ type: "text", text: content }] : [];
  const blocks: Array<Record<string, unknown>> = [];
  for (const part of content) {
    if (part.type === "text" && typeof part.text === "string" && part.text) {
      blocks.push({ type: "text", text: part.text });
    } else if (part.type === "image_url") {
      const image = parseDataUrl(asRecord(part.image_url)?.url);
      if (image) blocks.push({ type: "image", source: { type: "base64", media_type: image.mimeType, data: image.data } });
    }
  }
  return blocks;
}

function finishReason(value: unknown): FinishReason | undefined {
  if (typeof value !== "string" || !value) return undefined;
  if (value === "max_tokens") return "length";
  if (value === "refusal") return "content_filter";
  return "stop";
}

function headers(apiKey: string): Record<string, string> {
  return { "x-api-key": apiKey, "anthropic-version": ANTHROPIC_VERSION };
}

export const claudeAdapter: ProviderAdapter = {
  modelsRequest(baseUrl, apiKey) {
    return { url: `${baseUrl}/models?limit=100`, headers: { ...headers(apiKey), Accept: "application/json" } };
  },

  parseModels(payload) {
    const record = asRecord(payload);
    if (!Array.isArray(record?.data)) return null;
    return collectModels(record.data, (model) => ({ id: model.id, name: model.display_name }), record.has_more === true);
  },

  chatRequest({ baseUrl, apiKey, upstreamModel, messages, maxTokens }) {
    const system: string[] = [];
    const turns: Array<{ role: string; content: Array<Record<string, unknown>> }> = [];
    for (const message of messages) {
      const blocks = toBlocks(message.content);
      if (blocks.length === 0) continue;
      if (message.role === "system") {
        for (const block of blocks) if (typeof block.text === "string") system.push(block.text);
        continue;
      }
      const role = message.role === "assistant" ? "assistant" : "user";
      const previous = turns[turns.length - 1];
      if (previous?.role === role) previous.content.push(...blocks);
      else turns.push({ role, content: blocks });
    }
    return {
      url: `${baseUrl}/messages`,
      headers: { "Content-Type": "application/json", ...headers(apiKey) },
      body: {
        model: upstreamModel,
        max_tokens: maxTokens,
        stream: true,
        messages: turns,
        ...(system.length ? { system: system.join("\n\n") } : {}),
      },
    };
  },

  parseEvent(data): ProviderEvent {
    const record = parseJsonRecord(data);
    if (!record || record.type === "error") return { error: true };
    const delta = asRecord(record.delta);
    if (record.type === "content_block_delta" && delta?.type === "text_delta") {
      return { text: typeof delta.text === "string" && delta.text ? delta.text : undefined };
    }
    if (record.type === "message_delta") return { finish: finishReason(delta?.stop_reason) };
    if (record.type === "message_stop") return { finish: "stop" };
    return {};
  },
};
