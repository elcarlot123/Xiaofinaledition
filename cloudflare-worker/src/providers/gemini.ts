/** Native Gemini adapter (generateContent API). Base URL example: .../v1beta */
import { asRecord, collectModels, parseDataUrl, parseJsonRecord } from "./shared";
import type { ChatMessage, FinishReason, ProviderAdapter, ProviderEvent } from "./types";

function toParts(content: ChatMessage["content"]): Array<Record<string, unknown>> {
  if (typeof content === "string") return content ? [{ text: content }] : [];
  const parts: Array<Record<string, unknown>> = [];
  for (const part of content) {
    if (part.type === "text" && typeof part.text === "string" && part.text) {
      parts.push({ text: part.text });
    } else if (part.type === "image_url") {
      const image = parseDataUrl(asRecord(part.image_url)?.url);
      if (image) parts.push({ inlineData: image });
    }
  }
  return parts;
}

function finishReason(value: unknown): FinishReason | undefined {
  if (typeof value !== "string" || !value || value === "FINISH_REASON_UNSPECIFIED") return undefined;
  if (value === "STOP") return "stop";
  if (value === "MAX_TOKENS") return "length";
  return "content_filter";
}

export const geminiAdapter: ProviderAdapter = {
  modelsRequest(baseUrl, apiKey) {
    return { url: `${baseUrl}/models?pageSize=100`, headers: { "x-goog-api-key": apiKey, Accept: "application/json" } };
  },

  parseModels(payload) {
    const record = asRecord(payload);
    if (!Array.isArray(record?.models)) return null;
    return collectModels(
      record.models,
      (model) => {
        const methods = model.supportedGenerationMethods;
        if (Array.isArray(methods) && !methods.includes("generateContent")) return null;
        const name = typeof model.name === "string" ? model.name.replace(/^models\//, "") : "";
        return { id: name, name: model.displayName };
      },
      typeof record.nextPageToken === "string" && record.nextPageToken !== "",
    );
  },

  chatRequest({ baseUrl, apiKey, upstreamModel, messages, maxTokens }) {
    const system: Array<Record<string, unknown>> = [];
    const contents: Array<{ role: string; parts: Array<Record<string, unknown>> }> = [];
    for (const message of messages) {
      const parts = toParts(message.content);
      if (parts.length === 0) continue;
      if (message.role === "system") {
        system.push(...parts);
        continue;
      }
      const role = message.role === "assistant" ? "model" : "user";
      const previous = contents[contents.length - 1];
      if (previous?.role === role) previous.parts.push(...parts);
      else contents.push({ role, parts });
    }
    const model = encodeURIComponent(upstreamModel.replace(/^models\//, ""));
    return {
      url: `${baseUrl}/models/${model}:streamGenerateContent?alt=sse`,
      headers: { "Content-Type": "application/json", "x-goog-api-key": apiKey },
      body: {
        contents,
        ...(system.length ? { systemInstruction: { parts: system } } : {}),
        generationConfig: { maxOutputTokens: maxTokens },
      },
    };
  },

  parseEvent(data): ProviderEvent {
    const record = parseJsonRecord(data);
    if (!record || record.error) return { error: true };
    if (asRecord(record.promptFeedback)?.blockReason) return { finish: "content_filter" };
    const candidate = asRecord(Array.isArray(record.candidates) ? record.candidates[0] : null);
    const parts = asRecord(candidate?.content)?.parts;
    let text = "";
    for (const item of Array.isArray(parts) ? parts : []) {
      const part = asRecord(item);
      // Thought summaries are internal reasoning, not the answer.
      if (part && part.thought !== true && typeof part.text === "string") text += part.text;
    }
    return { text: text || undefined, finish: finishReason(candidate?.finishReason) };
  },
};
