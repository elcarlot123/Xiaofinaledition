/**
 * Turns any provider SSE stream into the one format the Android client reads
 * (OpenAI-style chunks followed by "data: [DONE]").
 *
 * The stream is committed only after the provider has produced a usable event,
 * so a provider that fails before its first token can still be replaced by the
 * fallback provider.
 */
import type { FinishReason, ProviderAdapter, ProviderEvent } from "./types";

const IDLE_TIMEOUT_MS = 60_000;
const COMMIT_AFTER_MS = 20_000;
const MAX_LINE_CHARS = 1_048_576;

const encoder = new TextEncoder();

function frame(model: string, content: string | null, finish: FinishReason | null): Uint8Array {
  const delta = content === null ? {} : { content };
  return encoder.encode(`data: ${JSON.stringify({ model, choices: [{ index: 0, delta, finish_reason: finish }] })}\n\n`);
}

function errorFrame(model: string): Uint8Array {
  const error = { message: "Aliran provider terputus.", code: "provider_stream_error" };
  return encoder.encode(`data: ${JSON.stringify({ model, choices: [], error })}\n\n`);
}

/** Returns null at end of stream and an error event when the upstream breaks or stalls. */
function eventReader(body: ReadableStream<Uint8Array>, adapter: ProviderAdapter) {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  let ended = false;

  const readWithTimeout = async () => {
    let timer: ReturnType<typeof setTimeout> | undefined;
    try {
      return await Promise.race([
        reader.read(),
        new Promise<never>((_, reject) => {
          timer = setTimeout(() => reject(new Error("idle_timeout")), IDLE_TIMEOUT_MS);
        }),
      ]);
    } finally {
      clearTimeout(timer);
    }
  };

  return {
    async next(): Promise<ProviderEvent | null> {
      for (;;) {
        const newline = buffer.indexOf("\n");
        if (newline >= 0 || (ended && buffer)) {
          const line = (newline >= 0 ? buffer.slice(0, newline) : buffer).trim();
          buffer = newline >= 0 ? buffer.slice(newline + 1) : "";
          if (!line.startsWith("data:")) continue;
          const data = line.slice(5).trim();
          if (data) return adapter.parseEvent(data);
          continue;
        }
        if (ended) return null;
        try {
          const chunk = await readWithTimeout();
          if (chunk.done) {
            ended = true;
            buffer += decoder.decode();
          } else {
            buffer += decoder.decode(chunk.value, { stream: true });
            if (buffer.length > MAX_LINE_CHARS) return { error: true };
          }
        } catch {
          return { error: true };
        }
      }
    },
    async cancel(): Promise<void> {
      try {
        await reader.cancel();
      } catch {
        /* already closed */
      }
    },
  };
}

/** Resolves to null when the provider fails before producing anything usable. */
export async function normalizeStream(
  body: ReadableStream<Uint8Array>,
  adapter: ProviderAdapter,
  publicModel: string,
): Promise<ReadableStream<Uint8Array> | null> {
  const events = eventReader(body, adapter);
  const startedAt = Date.now();
  let first: ProviderEvent | null = null;
  for (;;) {
    const event = await events.next();
    if (!event || event.error) {
      await events.cancel();
      return null;
    }
    if (event.text || event.finish || Date.now() - startedAt >= COMMIT_AFTER_MS) {
      first = event;
      break;
    }
  }

  return new ReadableStream<Uint8Array>({
    async pull(controller) {
      const event = first ?? (await events.next());
      first = null;
      if (!event || event.error) {
        controller.enqueue(errorFrame(publicModel));
        controller.close();
        await events.cancel();
        return;
      }
      if (event.text) controller.enqueue(frame(publicModel, event.text, null));
      if (event.finish) {
        controller.enqueue(frame(publicModel, null, event.finish));
        controller.enqueue(encoder.encode("data: [DONE]\n\n"));
        controller.close();
        await events.cancel();
        return;
      }
      // SSE comment: ignored by the client, keeps its read timeout from expiring.
      if (!event.text) controller.enqueue(encoder.encode(": keepalive\n\n"));
    },
    async cancel() {
      await events.cancel();
    },
  });
}
