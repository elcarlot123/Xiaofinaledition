/** Maps the stored adapter_type to its adapter. */
import { claudeAdapter } from "./claude";
import { geminiAdapter } from "./gemini";
import { openAiAdapter } from "./openai";
import { ADAPTER_TYPES, type AdapterType, type ProviderAdapter } from "./types";

const ADAPTERS: Record<AdapterType, ProviderAdapter> = {
  openai_compatible: openAiAdapter,
  gemini_native: geminiAdapter,
  claude_native: claudeAdapter,
};

export function isAdapterType(value: unknown): value is AdapterType {
  return typeof value === "string" && (ADAPTER_TYPES as readonly string[]).includes(value);
}

/** Rows that predate migration 0012 have no adapter_type and stay OpenAI-compatible. */
export function adapterFor(value: unknown): ProviderAdapter {
  return ADAPTERS[isAdapterType(value) ? value : "openai_compatible"];
}
