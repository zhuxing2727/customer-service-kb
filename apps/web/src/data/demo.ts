import type { ChatSession, Citation, CitationDetail, CurrentUser, DocumentItem, Job, KnowledgeBase, Message, StreamEvent, Workspace } from '../models';

const kbId = '1001';
const demoUser: CurrentUser = {
  user: { userId: '101', loginName: 'demo', displayName: '演示顾问' },
  tenants: [{ tenantId: '100', name: '示例企业', permissions: ['kb:read', 'kb:edit', 'kb:publish'] }],
};

/** Explicitly synthetic data; the demo workspace never makes business API calls. */
export class DemoWorkspace implements Workspace {
  readonly mode = 'demo';
  user = demoUser;
  private bases: KnowledgeBase[] = [{ kbId, name: '客服服务知识库', description: '退换货、物流与账户服务指南', status: 'ACTIVE', rowVersion: 1, permissions: ['kb:read', 'kb:edit', 'kb:publish'] }];
  private docs: DocumentItem[] = [
    { documentId: '2001', kbId, title: '退换货服务政策.md', state: 'PUBLISHED', publishedVersionId: '3001', rowVersion: 2 },
    { documentId: '2002', kbId, title: '物流异常处理指南.pdf', state: 'PUBLISHED', publishedVersionId: '3002', rowVersion: 2 },
  ];
  private jobs: Job[] = [];
  private chats: ChatSession[] = [{ sessionId: '4001', title: '退换货政策咨询', kbIds: [kbId], rowVersion: 1 }];
  private history: Record<string, Message[]> = {
    '4001': [
      { messageId: '5001', turnId: '6001', role: 'USER', content: '商品签收后多久可以申请退货？', contentStatus: 'FINAL', citationCount: 0 },
      { messageId: '5002', turnId: '6001', role: 'ASSISTANT', content: '符合商品状态要求的订单，可在签收后 30 天内提交退货申请。此回答来自本地演示样例，并非真实检索结果。', contentStatus: 'FINAL', citationCount: 1, citations: [{ citationNo: 1, title: '退换货服务政策.md', location: '第 2 节 · 退货时限', excerpt: '签收后 30 天内可以申请退货。', citationEndpoint: '/api/v1/chat/messages/5002/citations/1' }] },
    ],
  };

  async knowledgeBases() { return structuredClone(this.bases); }
  async createKnowledgeBase(name: string, description: string) {
    const item = { kbId: String(1000 + this.bases.length + 1), name, description, status: 'ACTIVE', rowVersion: 1, permissions: ['kb:read', 'kb:edit', 'kb:publish'] };
    this.bases.push(item);
    return structuredClone(item);
  }
  async documents(id: string) { return structuredClone(this.docs.filter(item => item.kbId === id)); }
  async upload(id: string, file: File) {
    const documentId = String(2000 + this.docs.length + 1);
    const job: Job = { jobId: String(7000 + this.jobs.length + 1), documentId, status: 'RUNNING', stage: 'PARSE', progress: 12, retryable: false, errorCode: null, rowVersion: 1 };
    this.docs.push({ documentId, kbId: id, title: file.name, state: 'DRAFT', publishedVersionId: null, rowVersion: 1 });
    this.jobs.push(job);
    window.setTimeout(() => { job.progress = 52; job.stage = 'INDEX'; }, 900);
    window.setTimeout(() => { job.progress = 100; job.status = 'SUCCEEDED'; job.stage = 'INDEX_READY'; }, 2200);
    return structuredClone(job);
  }
  async job(id: string) { const item = this.jobs.find(job => job.jobId === id); if (!item) throw new Error('找不到演示任务'); return structuredClone(item); }
  async publish(document: DocumentItem) { const item = this.docs.find(doc => doc.documentId === document.documentId); if (item) { item.state = 'PUBLISHED'; item.publishedVersionId = 'demo-version'; item.rowVersion++; } }
  async sessions() { return structuredClone(this.chats); }
  async createSession(id: string, title: string) { const item = { sessionId: String(4000 + this.chats.length + 1), title, kbIds: [id], rowVersion: 1 }; this.chats.unshift(item); this.history[item.sessionId] = []; return structuredClone(item); }
  async messages(id: string) { return structuredClone(this.history[id] ?? []); }
  async stream(id: string, question: string, onEvent: (event: StreamEvent) => void, signal: AbortSignal) {
    const emit = (event: string, data: Record<string, unknown>) => { if (signal.aborted) throw new DOMException('Aborted', 'AbortError'); onEvent({ event, data }); };
    const turnId = String(Date.now());
    const user: Message = { messageId: `${turnId}1`, turnId, role: 'USER', content: question, contentStatus: 'FINAL', citationCount: 0 };
    const answerText = '这是一条本地演示回答。真实模式会通过你的 Java 后端检索已发布的知识库内容，并由 SSE 返回回答和引用。';
    const assistant: Message = { messageId: `${turnId}2`, turnId, role: 'ASSISTANT', content: '', contentStatus: 'FINAL', citationCount: 1, citations: [{ citationNo: 1, title: '退换货服务政策.md（演示样例）', location: '第 2 节', excerpt: '示例引用：签收后 30 天内可以申请退货。', citationEndpoint: '/api/v1/chat/messages/5002/citations/1' }] };
    emit('meta', { turnId, sessionId: id, requestId: 'demo', startedAt: new Date().toISOString() });
    emit('status', { stage: 'RETRIEVING', message: '演示模式：正在模拟检索' });
    await new Promise(resolve => window.setTimeout(resolve, 220));
    emit('citation', { citationNo: 1, title: assistant.citations![0].title, location: '第 2 节', citationEndpoint: assistant.citations![0].citationEndpoint });
    emit('status', { stage: 'GENERATING', message: '正在生成演示回答' });
    for (let i = 0; i < answerText.length; i += 12) {
      await new Promise(resolve => window.setTimeout(resolve, 24));
      const text = answerText.slice(i, i + 12);
      assistant.content = (assistant.content ?? '') + text;
      emit('answer_delta', { seq: Math.floor(i / 12) + 1, text });
    }
    this.history[id] = [...(this.history[id] ?? []), user, assistant];
    emit('done', { turnId, status: 'COMPLETED', messageId: assistant.messageId, citationCount: 1, persisted: true });
  }
  async cancel() { /* The local synthetic answer is short and deliberately not cancellable. */ }
  async citation(citation: Citation): Promise<CitationDetail> { return { status: 'AVAILABLE', title: citation.title, excerpt: citation.excerpt ?? '本地演示来源；切换到真实模式后由后端按当前权限重新读取。', reasonCode: null }; }
  async logout() {}
}
