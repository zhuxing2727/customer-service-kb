import type { StreamEvent } from '../../models';

/** Incremental UTF-8 SSE reader. EOF is not a successful business terminal state. */
export async function readEventStream(
  body: ReadableStream<Uint8Array>,
  onEvent: (event: StreamEvent) => void,
  signal?: AbortSignal,
): Promise<void> {
  const reader = body.getReader();
  const decoder = new TextDecoder('utf-8', { fatal: true });
  let line = '';
  let event = 'message';
  let data: string[] = [];
  let afterCR = false;
  let size = 0;
  let first = true;
  let done = false;
  const consumeLine = () => {
    if (!line) {
      if (data.length) {
        const payload: unknown = JSON.parse(data.join('\n'));
        if (!payload || typeof payload !== 'object' || Array.isArray(payload)) throw new Error('SSE_INVALID_PAYLOAD');
        const value = { event, data: payload as Record<string, unknown> };
        if (event === 'done') {
          if (value.data.persisted !== true || !['COMPLETED', 'REFUSED', 'CANCELLED'].includes(String(value.data.status))) {
            throw new Error('SSE_INVALID_DONE');
          }
          done = true;
        }
        onEvent(value);
        if (event === 'error') throw new Error(String(value.data.safeMessage ?? '流式请求失败'));
      }
      event = 'message';
      data = [];
      size = 0;
    } else if (!line.startsWith(':')) {
      const colon = line.indexOf(':');
      const field = colon < 0 ? line : line.slice(0, colon);
      let value = colon < 0 ? '' : line.slice(colon + 1);
      if (value.startsWith(' ')) value = value.slice(1);
      if (field === 'event') event = value;
      if (field === 'data') data.push(value);
    }
    line = '';
  };
  const feed = (text: string) => {
    for (const ch of text) {
      if (first) { first = false; if (ch === '\uFEFF') continue; }
      if (afterCR && ch === '\n') { afterCR = false; continue; }
      afterCR = false;
      if (ch === '\r' || ch === '\n') { consumeLine(); afterCR = ch === '\r'; }
      else { line += ch; if (++size > 262144) throw new Error('SSE_EVENT_TOO_LARGE'); }
    }
  };
  const abort = () => { void reader.cancel().catch(() => {}); };
  signal?.addEventListener('abort', abort, { once: true });
  try {
    signal?.throwIfAborted();
    while (!done) {
      const chunk = await reader.read();
      signal?.throwIfAborted();
      if (chunk.done) { feed(decoder.decode()); break; }
      feed(decoder.decode(chunk.value, { stream: true }));
    }
    if (!done) throw new Error('SSE_INTERRUPTED: 连接结束，但未收到已持久化的 done，请刷新历史确认结果。');
  } finally {
    signal?.removeEventListener('abort', abort);
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}
