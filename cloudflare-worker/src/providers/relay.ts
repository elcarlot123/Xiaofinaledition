/** Sends one chat request to one provider. The API key never leaves this call. */
import { adapterFor } from "./registry";
import { normalizeStream } from "./stream";
import type { ChatInput } from "./types";

// Only covers the wait for response headers, so long answers are not truncated.
const HEADER_TIMEOUT_MS = 30_000;
const FAILOVER_STATUSES = new Set([401, 402, 403, 404, 408, 429]);

export type RelayResult =
  | { ok: true; stream: ReadableStream<Uint8Array> }
  | { ok: false; status: number; retryable: boolean; redirectBlocked: boolean };

export function relayFailure(status: number, retryable: boolean, redirectBlocked = false): RelayResult {
  return { ok: false, status, retryable, redirectBlocked };
}

async function discard(response: Response): Promise<void> {
  try {
    await response.body?.cancel();
  } catch {
    /* ignore */
  }
}

export async function openProviderStream(
  adapterType: unknown,
  input: ChatInput,
  publicModel: string,
): Promise<RelayResult> {
  const adapter = adapterFor(adapterType);
  const request = adapter.chatRequest(input);
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), HEADER_TIMEOUT_MS);
  let response: Response;
  try {
    response = await fetch(request.url, {
      method: "POST",
      headers: request.headers,
      body: JSON.stringify(request.body),
      redirect: "manual",
      signal: controller.signal,
    });
  } catch {
    return relayFailure(502, true);
  } finally {
    clearTimeout(timer);
  }

  if (response.status >= 300 && response.status < 400) {
    await discard(response);
    return relayFailure(502, false, true);
  }
  if (!response.ok || !response.body) {
    await discard(response);
    const status = response.ok ? 502 : response.status;
    return relayFailure(status, status >= 500 || FAILOVER_STATUSES.has(status));
  }
  const stream = await normalizeStream(response.body, adapter, publicModel);
  return stream ? { ok: true, stream } : relayFailure(502, true);
}
