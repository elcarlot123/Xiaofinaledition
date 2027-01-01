/** Helpers used by more than one adapter. */
import type { DiscoveredModel, ModelCatalog } from "./types";

const MAX_MODELS = 100;
const MODEL_ID_PATTERN = /^[\x21-\x7e]{1,160}$/;
const DATA_URL_PATTERN = /^data:(image\/(?:jpeg|png|webp));base64,([A-Za-z0-9+/=]+)$/;

export function asRecord(value: unknown): Record<string, unknown> | null {
  return value && typeof value === "object" && !Array.isArray(value) ? (value as Record<string, unknown>) : null;
}

export function parseJsonRecord(data: string): Record<string, unknown> | null {
  try {
    return asRecord(JSON.parse(data));
  } catch {
    return null;
  }
}

export function parseDataUrl(url: unknown): { mimeType: string; data: string } | null {
  const match = typeof url === "string" ? DATA_URL_PATTERN.exec(url) : null;
  return match ? { mimeType: match[1], data: match[2] } : null;
}

export function collectModels(
  rawModels: unknown[],
  read: (model: Record<string, unknown>) => { id: unknown; name: unknown } | null,
  hasMorePages: boolean,
): ModelCatalog {
  const unique = new Map<string, DiscoveredModel>();
  let inspected = 0;
  for (const item of rawModels) {
    if (inspected >= MAX_MODELS) break;
    inspected += 1;
    const record = asRecord(item);
    const entry = record ? read(record) : null;
    if (!entry) continue;
    const id = typeof entry.id === "string" ? entry.id.trim() : "";
    if (!MODEL_ID_PATTERN.test(id) || unique.has(id)) continue;
    const name = typeof entry.name === "string" ? entry.name : id;
    unique.set(id, { upstream_model_id: id, display_name: name.trim().slice(0, 80) || id });
  }
  return {
    models: [...unique.values()],
    totalAvailable: rawModels.length,
    truncated: hasMorePages || rawModels.length > inspected,
  };
}
