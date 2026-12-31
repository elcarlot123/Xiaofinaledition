/**
 * Runtime validation primitives shared by Worker route modules.
 *
 * TypeScript request generics do not validate JSON at runtime. Keep these
 * guards centralized so malformed client payloads fail closed with 4xx.
 */
export function isRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

export async function parseJsonObject<T>(request: Request): Promise<T | null> {
  try {
    const value: unknown = await request.json();
    return isRecord(value) ? value as T : null;
  } catch {
    return null;
  }
}

export function isBoundedString(
  value: unknown,
  minLength: number,
  maxLength: number,
): value is string {
  return typeof value === "string" &&
    value.trim().length >= minLength &&
    value.length <= maxLength;
}

export function isBooleanFlag(value: unknown): value is boolean {
  return typeof value === "boolean";
}

export function isPositiveInteger(value: unknown, maximum = Number.MAX_SAFE_INTEGER): value is number {
  return typeof value === "number" &&
    Number.isSafeInteger(value) &&
    value > 0 &&
    value <= maximum;
}
