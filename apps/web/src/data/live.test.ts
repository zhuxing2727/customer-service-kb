import { afterEach, describe, expect, it, vi } from 'vitest';
import { fileMime, LiveWorkspace } from './live';

afterEach(() => vi.unstubAllGlobals());

describe('cookie session restoration', () => {
  const currentUser = {
    user: { userId: '1', loginName: 'tester', displayName: '测试用户' },
    tenants: [{ tenantId: '2', name: '测试团队', permissions: [] }],
  };
  const ok = (data: unknown) => Response.json({ code: 'OK', data });

  it('restores the tenant and refreshes CSRF before a write', async () => {
    const request = vi.fn()
      .mockResolvedValueOnce(ok(currentUser))
      .mockResolvedValueOnce(ok({ token: 'new-session-csrf' }))
      .mockResolvedValueOnce(ok({ kbId: '3', name: '资料库' }));
    vi.stubGlobal('fetch', request);
    const workspace = await LiveWorkspace.restore();
    expect(workspace?.user).toEqual(currentUser);
    await workspace!.createKnowledgeBase('资料库', '说明');
    expect(request.mock.calls.map(call => call[0])).toEqual([
      '/api/v1/auth/me', '/api/v1/auth/csrf', '/api/v1/knowledge-bases',
    ]);
    const options = request.mock.calls[2][1];
    expect(options.credentials).toBe('include');
    expect(options.headers.get('X-Tenant-Id')).toBe('2');
    expect(options.headers.get('X-CSRF-Token')).toBe('new-session-csrf');
  });

  it('returns to login for an expired session without writing', async () => {
    const request = vi.fn().mockResolvedValue(Response.json({ code: 'UNAUTHENTICATED', message: '登录已过期' }, { status: 401 }));
    vi.stubGlobal('fetch', request);
    expect(await LiveWorkspace.restore()).toBeNull();
    expect(request).toHaveBeenCalledExactlyOnceWith('/api/v1/auth/me', expect.objectContaining({ credentials: 'include' }));
  });

  it('surfaces server failures instead of pretending the session expired', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(Response.json({ code: 'UNAVAILABLE', message: '暂时不可用' }, { status: 503 })));
    await expect(LiveWorkspace.restore()).rejects.toMatchObject({ code: 'UNAVAILABLE', status: 503 });
  });
});

describe('document upload validation', () => {
  it('maps the supported document types to explicit MIME values', () => {
    expect(fileMime(new File(['hello'], 'readme.MD'))).toBe('text/markdown');
    expect(fileMime(new File(['hello'], 'policy.txt'))).toBe('text/plain');
    expect(fileMime(new File(['pdf'], 'policy.pdf'))).toBe('application/pdf');
  });

  it('rejects unsupported, empty, oversized and overlong files', () => {
    expect(() => fileMime(new File(['x'], 'image.png'))).toThrow('TXT、Markdown、PDF 或 DOCX');
    expect(() => fileMime(new File([], 'empty.md'))).toThrow('1 B 到 20 MB');
    expect(() => fileMime(new File([new Uint8Array(20 * 1024 * 1024 + 1)], 'large.pdf'))).toThrow('1 B 到 20 MB');
    expect(() => fileMime(new File(['x'], `${'a'.repeat(252)}.txt`))).toThrow('文件名需要少于');
  });
});
