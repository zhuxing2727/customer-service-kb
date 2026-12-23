import type { ChatSession, Citation, CitationDetail, CurrentUser, DocumentItem, DocumentVersion, Job, KnowledgeBase, Message, StreamEvent, Workspace } from '../models';
import { ApiClient, ApiError } from '../shared/api/client';
import { readEventStream } from '../shared/api/sse';

export function fileMime(file: File): string {
  const extension = file.name.split('.').pop()?.toLowerCase();
  const types: Record<string, string> = { txt: 'text/plain', md: 'text/markdown', pdf: 'application/pdf', docx: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document' };
  if (!extension || !types[extension]) throw new Error('请选择 TXT、Markdown、PDF 或 DOCX 文档');
  if (file.size < 1 || file.size > 20 * 1024 * 1024) throw new Error('文件大小需要在 1 B 到 20 MB 之间');
  if (file.name.length > 255) throw new Error('文件名需要少于 256 个字符');
  return types[extension];
}

export class LiveWorkspace implements Workspace {
  readonly mode = 'live';
  constructor(public user: CurrentUser, readonly api: ApiClient) {}

  static async restore(): Promise<LiveWorkspace | null> {
    const api = new ApiClient();
    try {
      const user = await api.json<CurrentUser>('/auth/me');
      api.tenantId = user.tenants[0]?.tenantId ?? '';
      await api.refreshCsrf();
      return new LiveWorkspace(user, api);
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) return null;
      throw error;
    }
  }

  static async login(loginName: string, password: string): Promise<LiveWorkspace> {
    const api = new ApiClient();
    await api.write('/auth/login', { loginName, password });
    // Login rotates the session; fetch the token for the newly authenticated session.
    await api.refreshCsrf();
    const user = await api.json<CurrentUser>('/auth/me');
    api.tenantId = user.tenants[0]?.tenantId ?? '';
    return new LiveWorkspace(user, api);
  }

  knowledgeBases() { return this.api.pages<KnowledgeBase>('/knowledge-bases'); }
  createKnowledgeBase(name: string, description: string) { return this.api.write<KnowledgeBase>('/knowledge-bases', { name, description }); }
  documents(kbId: string) { return this.api.pages<DocumentItem>(`/knowledge-bases/${kbId}/documents`); }
  async upload(kbId: string, file: File): Promise<Job> {
    const mime = fileMime(file);
    const created = await this.api.write<{ fileObjectId: string; uploadUrl: string; requiredHeaders: Record<string, string> }>('/uploads', { kbId, fileName: file.name, size: file.size, mime }, 'POST', crypto.randomUUID());
    const url = new URL(created.uploadUrl);
    if (!['https:', 'http:'].includes(url.protocol) || url.username || url.password) throw new Error('INVALID_UPLOAD_URL');
    // S3 is a separate trust boundary: never forward the session, tenant or CSRF headers.
    const response = await fetch(url, { method: 'PUT', body: file, credentials: 'omit', headers: created.requiredHeaders });
    if (!response.ok) throw new Error(`对象存储上传失败（HTTP ${response.status}），尚未提交解析任务`);
    const accepted = await this.api.write<{ jobId: string }>(`/uploads/${created.fileObjectId}/complete`, { title: file.name }, 'POST', crypto.randomUUID());
    return this.job(accepted.jobId);
  }
  job(id: string) { return this.api.json<Job>(`/jobs/${id}`); }
  async publish(document: DocumentItem) {
    const versions = await this.api.pages<DocumentVersion>(`/documents/${document.documentId}/versions`);
    const version = versions.find(v => v.processingStatus === 'INDEX_READY');
    if (!version) throw new Error('尚无索引就绪的版本，请等待任务完成');
    await this.api.write(`/documents/${document.documentId}/publish`, { versionId: version.versionId, expectedRowVersion: document.rowVersion }, 'POST', crypto.randomUUID());
  }
  sessions() { return this.api.pages<ChatSession>('/chat/sessions'); }
  createSession(kbId: string, title: string) { return this.api.write<ChatSession>('/chat/sessions', { kbIds: [kbId], title }); }
  async messages(id: string) {
    type CitationRecord = { citationNo: number; title: string; status: string; excerpt: string | null; location: { pageStart: number | null; pageEnd: number | null; headingPath: string | null } | null };
    const rows = await this.api.pages<Omit<Message, 'citations'> & { citations?: CitationRecord[] }>(`/chat/sessions/${id}/messages`);
    return rows.map((message): Message => ({
      ...message,
      citations: message.citations?.map(item => ({
        ...item,
        excerpt: item.excerpt ?? undefined,
        location: item.location?.headingPath
          ?? (item.location?.pageStart ? `第 ${item.location.pageStart}${item.location.pageEnd && item.location.pageEnd !== item.location.pageStart ? `–${item.location.pageEnd}` : ''} 页` : '来源定位'),
        citationEndpoint: `/api/v1/chat/messages/${message.messageId}/citations/${item.citationNo}`,
      })),
    }));
  }
  async stream(id: string, question: string, onEvent: (event: StreamEvent) => void, signal: AbortSignal) {
    const response = await this.api.request(`/chat/sessions/${id}/turns`, {
      method: 'POST', body: JSON.stringify({ question }), signal,
      headers: { Accept: 'text/event-stream', 'Idempotency-Key': crypto.randomUUID() },
    });
    if (!response.headers.get('content-type')?.includes('text/event-stream')) {
      throw new Error('本次请求返回了非流式快照，请刷新历史确认状态；未自动重试，避免重复计费。');
    }
    if (!response.body) throw new Error('EMPTY_STREAM');
    await readEventStream(response.body, onEvent, signal);
  }
  async cancel(turnId: string) { await this.api.write(`/chat/turns/${turnId}/cancel`); }
  citation(citation: Citation): Promise<CitationDetail> {
    const path = citation.citationEndpoint;
    if (!path || !/^\/api\/v1\/chat\/messages\/[1-9][0-9]*\/citations\/[1-9][0-9]*$/.test(path)) throw new Error('INVALID_CITATION_ENDPOINT');
    return this.api.json(path.slice('/api/v1'.length));
  }
  async logout() { await this.api.write('/auth/logout'); }
}
