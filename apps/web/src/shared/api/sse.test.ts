import { describe, expect, it } from 'vitest';
import { readEventStream } from './sse';

function stream(parts: string[]): ReadableStream<Uint8Array> {
  const encoder = new TextEncoder();
  return new ReadableStream({ start(controller) { for (const part of parts) controller.enqueue(encoder.encode(part)); controller.close(); } });
}

describe('business SSE reader', () => {
  it('handles split UTF-8 bytes, BOM, CRLF, comments and multiple data fields', async () => {
    const bytes = new TextEncoder().encode('\uFEFF: keepalive\r\nevent: answer_delta\r\ndata: {"seq":1,\r\ndata: "text":"中🚀"}\r\n\r\nevent: done\ndata: {"turnId":"1","status":"COMPLETED","messageId":"2","citationCount":0,"persisted":true}\n\n');
    const body = new ReadableStream<Uint8Array>({ start(controller) { controller.enqueue(bytes.slice(0, 82)); controller.enqueue(bytes.slice(82, 91)); controller.enqueue(bytes.slice(91)); controller.close(); } });
    const events: { event: string; data: Record<string, unknown> }[] = [];
    await readEventStream(body, event => events.push(event));
    expect(events[0]).toEqual({ event: 'answer_delta', data: { seq: 1, text: '中🚀' } });
    expect(events[1].event).toBe('done');
  });

  it('rejects an unpersisted done event', async () => {
    const body = stream(['event: done\ndata: {"turnId":"1","status":"COMPLETED","messageId":"2","citationCount":0,"persisted":false}\n\n']);
    await expect(readEventStream(body, () => {})).rejects.toThrow('SSE_INVALID_DONE');
  });

  it('treats EOF without a persisted terminal event as interrupted', async () => {
    const body = stream(['event: answer_delta\ndata: {"seq":1,"text":"partial"}\n\n']);
    await expect(readEventStream(body, () => {})).rejects.toThrow('SSE_INTERRUPTED');
  });

  it('rejects malformed JSON', async () => {
    const body = stream(['event: meta\ndata: {nope}\n\n']);
    await expect(readEventStream(body, () => {})).rejects.toThrow();
  });

  it('stops on a server error even when the connection remains open', async () => {
    let cancelled = false;
    const body = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(new TextEncoder().encode('event: error\ndata: {"code":"VERSION_CONFLICT","safeMessage":"资源已变更"}\n\n'));
      },
      cancel() { cancelled = true; },
    });
    const events: string[] = [];
    await expect(readEventStream(body, event => events.push(event.event))).rejects.toThrow('资源已变更');
    expect(events).toEqual(['error']);
    expect(cancelled).toBe(true);
  });
});
