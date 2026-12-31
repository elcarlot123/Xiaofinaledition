/**
 * Runtime validation primitives shared by Worker route modules.
 *
 * TypeScript request generics do not validate JSON at runtime. Keep these
 * guards centralized so malformed or oversized client payloads fail closed with 4xx.
 */
export const DEFAULT_MAX_JSON_BYTES = 1_048_576;

export type JsonParseResult<T> =
  | { ok: true; data: T }
  | { ok: false; reason: "too_large" | "invalid" };

export function isRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

export async function parseJsonObjectLimited<T>(
  request: Request,
  maxBytes = DEFAULT_MAX_JSON_BYTES,
): Promise<JsonParseResult<T>> {
  const limit =
    Number.isSafeInteger(maxBytes) && maxBytes > 0
      ? maxBytes
      : DEFAULT_MAX_JSON_BYTES;

  if (request.bodyUsed) {
    return { ok: false, reason: "invalid" };
  }

  const declaredRaw = request.headers.get("Content-Length");
  if (declaredRaw !== null) {
    const trimmed = declaredRaw.trim();
    if (/^\d+$/.test(trimmed)) {
      const declaredLength = Number(trimmed);
      if (!Number.isSafeInteger(declaredLength) || declaredLength > limit) {
        try {
          await request.body?.cancel();
        } catch {
          // Stream may already be closed or locked.
        }
        return { ok: false, reason: "too_large" };
      }
    }
  }

  const reader = request.body?.getReader();
  if (!reader) {
    return { ok: false, reason: "invalid" };
  }

  const chunks: Uint8Array[] = [];
  let totalBytes = 0;
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      if (!value || value.byteLength === 0) continue;
      if (value.byteLength > limit - totalBytes) {
        try {
          await reader.cancel();
        } catch {
          // Stream may already be cancelled.
        }
        return { ok: false, reason: "too_large" };
      }
      totalBytes += value.byteLength;
      chunks.push(value);
    }
  } catch {
    return { ok: false, reason: "invalid" };
  } finally {
    try {
      reader.releaseLock();
    } catch {
      // Lock may already be released after cancel.
    }
  }

  if (totalBytes === 0) {
    return { ok: false, reason: "invalid" };
  }

  const bytes = new Uint8Array(totalBytes);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.byteLength;
  }

  try {
    const decoded = new TextDecoder("utf-8", { fatal: true }).decode(bytes);
    const parsed: unknown = JSON.parse(decoded);
    return isRecord(parsed)
      ? { ok: true, data: parsed as T }
      : { ok: false, reason: "invalid" };
  } catch {
    return { ok: false, reason: "invalid" };
  }
}

export async function parseJsonObject<T>(
  request: Request,
  maxBytes = DEFAULT_MAX_JSON_BYTES,
): Promise<T | null> {
  const result = await parseJsonObjectLimited<T>(request, maxBytes);
  return result.ok ? result.data : null;
}

export function isBoundedString(
  value: unknown,
  minLength: number,
  maxLength: number,
): value is string {
  if (
    !Number.isSafeInteger(minLength) ||
    !Number.isSafeInteger(maxLength) ||
    minLength < 0 ||
    maxLength < minLength
  ) {
    return false;
  }
  return typeof value === "string" &&
    value.trim().length >= minLength &&
    value.length <= maxLength;
}

export function isBooleanFlag(value: unknown): value is boolean {
  return typeof value === "boolean";
}

export function isPositiveInteger(
  value: unknown,
  maximum = Number.MAX_SAFE_INTEGER,
): value is number {
  if (!Number.isSafeInteger(maximum) || maximum <= 0) {
    return false;
  }
  return typeof value === "number" &&
    Number.isSafeInteger(value) &&
    value > 0 &&
    value <= maximum;
}
