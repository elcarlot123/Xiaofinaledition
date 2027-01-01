/** Shared contract between the provider adapters, the relay and the admin routes. */
export const ADAPTER_TYPES = ["openai_compatible", "gemini_native", "claude_native"] as const;

export type AdapterType = (typeof ADAPTER_TYPES)[number];

export type ContentPart = Record<string, unknown>;

export interface ChatMessage {
  role: string;
  content: string | ContentPart[];
}

export interface ChatInput {
  baseUrl: string;
  apiKey: string;
  upstreamModel: string;
  messages: ChatMessage[];
  maxTokens: number;
}

export interface UpstreamRequest {
  url: string;
  headers: Record<string, string>;
  body?: unknown;
}

export interface DiscoveredModel {
  upstream_model_id: string;
  display_name: string;
}

export interface ModelCatalog {
  models: DiscoveredModel[];
  totalAvailable: number;
  truncated: boolean;
}

export type FinishReason = "stop" | "length" | "content_filter";

/** One upstream SSE data line, reduced to what the Android client needs. */
export interface ProviderEvent {
  text?: string;
  finish?: FinishReason;
  error?: boolean;
}

export interface ProviderAdapter {
  modelsRequest(baseUrl: string, apiKey: string): UpstreamRequest;
  /** Returns null when the payload is not a model catalog. */
  parseModels(payload: unknown): ModelCatalog | null;
  chatRequest(input: ChatInput): UpstreamRequest;
  parseEvent(data: string): ProviderEvent;
}
