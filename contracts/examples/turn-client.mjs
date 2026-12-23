/** Contract example: a replay is JSON; stream disconnects never initiate a second turn. */
export async function* parseSse(body, { maxEventChars = 262144 } = {}) {
  const reader = body.getReader();
  const decoder = new TextDecoder('utf-8', { fatal: true });
  let line = '', event = 'message', data = [], id = '', previousCr = false, eventChars = 0;
  function acceptLine(value) {
    if (value === '') {
      const result = data.length ? { event, data: JSON.parse(data.join('\n')), id } : null;
      event = 'message'; data = []; eventChars = 0;
      return result;
    }
    if (value.startsWith(':')) return null;
    const colon = value.indexOf(':');
    const field = colon < 0 ? value : value.slice(0, colon);
    let text = colon < 0 ? '' : value.slice(colon + 1);
    if (text.startsWith(' ')) text = text.slice(1);
    if (field === 'event') event = text;
    if (field === 'id' && !text.includes('\0')) id = text;
    if (field === 'data') data.push(text);
    return null;
  }
  try {
    while (true) {
      const { done, value } = await reader.read();
      const text = decoder.decode(value, { stream: !done });
      for (const char of text) {
        if (char === '\n' && previousCr) { previousCr = false; continue; }
        previousCr = char === '\r';
        if (char === '\n' || char === '\r') {
          const result = acceptLine(line); line = '';
          if (result) yield result;
        } else {
          line += char;
          if (++eventChars > maxEventChars) throw new Error('SSE_EVENT_TOO_LARGE');
        }
      }
      if (done) break; // A partial last event is discarded, per SSE framing.
    }
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}

export async function createTurn({ sessionId, tenantId, csrfToken, idempotencyKey, question,
                                   signal, fetchImpl = fetch }) {
  const response = await fetchImpl(`/api/v1/chat/sessions/${encodeURIComponent(sessionId)}/turns`, {
    method: 'POST', credentials: 'same-origin', signal,
    headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream, application/json',
      'X-Tenant-Id': tenantId, 'X-CSRF-Token': csrfToken, 'Idempotency-Key': idempotencyKey },
    body: JSON.stringify({ question })
  });
  if (!response.ok) throw new Error(`HTTP_${response.status}`);
  const type = response.headers.get('content-type')?.split(';')[0].trim();
  if (type === 'application/json') return { kind: 'replay', snapshot: await response.json() };
  if (type === 'text/event-stream' && response.body) return { kind: 'stream', events: parseSse(response.body) };
  throw new Error('UNEXPECTED_CONTENT_TYPE');
}
