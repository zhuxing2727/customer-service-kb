export class ApiError extends Error {
  constructor(public code: string, message: string, public status = 0, public requestId = '') {
    super(message);
  }
}

export class ApiClient {
  private csrf = '';
  tenantId = '';

  async refreshCsrf(): Promise<void> {
    const data = await this.json<{ token: string }>('/auth/csrf');
    this.csrf = data.token;
  }

  async request(path: string, init: RequestInit = {}): Promise<Response> {
    if (!path.startsWith('/') || path.startsWith('//')) throw new Error('INVALID_API_PATH');
    const method = init.method ?? 'GET';
    const writes = !['GET', 'HEAD', 'OPTIONS'].includes(method);
    if (writes && !this.csrf) await this.refreshCsrf();
    const headers = new Headers(init.headers);
    if (init.body) headers.set('Content-Type', 'application/json');
    if (writes) headers.set('X-CSRF-Token', this.csrf);
    if (this.tenantId) headers.set('X-Tenant-Id', this.tenantId);
    const response = await fetch(`/api/v1${path}`, { ...init, headers, credentials: 'include' });
    if (!response.ok) {
      const error = await response.json().catch(() => ({}));
      if (response.status === 401) this.csrf = '';
      throw new ApiError(error.code ?? `HTTP_${response.status}`, error.message ?? '服务请求失败', response.status, error.requestId ?? '');
    }
    return response;
  }

  async json<T>(path: string, init: RequestInit = {}): Promise<T> {
    const response = await this.request(path, init);
    if (response.status === 204) return undefined as T;
    const envelope = await response.json();
    if (envelope.code !== 'OK') throw new ApiError(envelope.code ?? 'INVALID_RESPONSE', envelope.message ?? '接口响应格式不匹配');
    return envelope.data as T;
  }

  async pages<T>(path: string): Promise<T[]> {
    const items: T[] = [];
    let cursor: string | null = null;
    const seen = new Set<string>();
    for (let page = 0; page < 100; page++) {
      const data: { items: T[]; nextCursor: string | null } = await this.json(
        `${path}${cursor ? `${path.includes('?') ? '&' : '?'}cursor=${encodeURIComponent(cursor)}` : ''}`,
      );
      items.push(...data.items);
      cursor = data.nextCursor;
      if (!cursor) return items;
      if (seen.has(cursor)) throw new Error('PAGINATION_REPEATED_CURSOR');
      seen.add(cursor);
    }
    throw new Error('PAGINATION_LIMIT: 请缩小查询范围');
  }

  write<T>(path: string, data?: unknown, method = 'POST', key?: string): Promise<T> {
    return this.json(path, {
      method,
      body: data === undefined ? undefined : JSON.stringify(data),
      headers: key ? { 'Idempotency-Key': key } : undefined,
    });
  }
}
