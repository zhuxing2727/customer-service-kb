import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { ChatSession, Citation, CitationDetail, DocumentItem, Job, KnowledgeBase, Message, Workspace } from './models';
import { DemoWorkspace } from './data/demo';
import { LiveWorkspace } from './data/live';
import { ApiError } from './shared/api/client';

type Page = 'overview' | 'documents' | 'chat';
const labelStatus: Record<string, string> = { ACTIVE: '运行中', PUBLISHED: '已发布', DRAFT: '草稿', QUEUED: '排队中', RUNNING: '处理中', SUCCEEDED: '已完成', FAILED: '失败', CANCELLED: '已取消', PENDING: '待处理' };

function errorText(error: unknown): string {
  if (error instanceof ApiError) return `${error.message}${error.requestId ? `（请求号 ${error.requestId}）` : ''}`;
  return error instanceof Error ? error.message : '发生未知错误';
}

export default function App() {
  const [workspace, setWorkspace] = useState<Workspace | null>(null);
  const [restoring, setRestoring] = useState(true);
  const [page, setPage] = useState<Page>('overview');
  const [bases, setBases] = useState<KnowledgeBase[]>([]);
  const [selectedKb, setSelectedKb] = useState('');
  const [documents, setDocuments] = useState<DocumentItem[]>([]);
  const [sessions, setSessions] = useState<ChatSession[]>([]);
  const [sessionId, setSessionId] = useState('');
  const [messages, setMessages] = useState<Message[]>([]);
  const [jobs, setJobs] = useState<Job[]>([]);
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false);
  const [question, setQuestion] = useState('');
  const [citation, setCitation] = useState<CitationDetail | null>(null);
  const [knowledgeBaseDialogOpen, setKnowledgeBaseDialogOpen] = useState(false);
  const [knowledgeBaseName, setKnowledgeBaseName] = useState('');
  const abortRef = useRef<AbortController | null>(null);

  useEffect(() => {
    let active = true;
    void LiveWorkspace.restore()
      .then(restored => { if (active) setWorkspace(restored); })
      .catch(error => { if (active) setNotice(errorText(error)); })
      .finally(() => { if (active) setRestoring(false); });
    return () => { active = false; };
  }, []);

  const reloadBases = useCallback(async (ws: Workspace) => {
    const items = await ws.knowledgeBases();
    setBases(items);
    setSelectedKb(current => items.some(item => item.kbId === current) ? current : items[0]?.kbId ?? '');
  }, []);

  useEffect(() => { if (workspace) void reloadBases(workspace).catch(error => setNotice(errorText(error))); }, [workspace, reloadBases]);
  useEffect(() => {
    if (!workspace || !selectedKb) return;
    let active = true;
    setDocuments([]); setSessions([]); setSessionId(''); setCitation(null);
    void Promise.all([workspace.documents(selectedKb), workspace.sessions()]).then(([docs, chats]) => {
      if (!active) return;
      const scopedChats = chats.filter(item => item.kbIds.includes(selectedKb));
      setDocuments(docs); setSessions(scopedChats);
      setSessionId(current => scopedChats.some(item => item.sessionId === current) ? current : scopedChats[0]?.sessionId ?? '');
    }).catch(error => { if (active) setNotice(errorText(error)); });
    return () => { active = false; };
  }, [workspace, selectedKb]);
  useEffect(() => {
    if (!workspace || !sessionId) { setMessages([]); return; }
    let active = true;
    setMessages([]);
    void workspace.messages(sessionId)
      .then(items => { if (active) setMessages(items); })
      .catch(error => { if (active) setNotice(errorText(error)); });
    return () => { active = false; };
  }, [workspace, sessionId]);
  useEffect(() => {
    const pending = jobs.filter(job => !['SUCCEEDED', 'FAILED', 'CANCELLED'].includes(job.status));
    if (!workspace || pending.length === 0) return;
    let active = true;
    let polling = false;
    const timer = window.setInterval(() => {
      if (polling) return;
      polling = true;
      void Promise.all(pending.map(job => workspace.job(job.jobId).catch(() => job))).then(async updated => {
        const docs = workspace.mode === 'live' ? await workspace.documents(selectedKb) : null;
        if (!active) return;
        setJobs(current => current.map(old => updated.find(job => job.jobId === old.jobId) ?? old));
        if (docs) setDocuments(docs);
      }).catch(error => { if (active) setNotice(errorText(error)); }).finally(() => { polling = false; });
    }, workspace.mode === 'demo' ? 500 : 2500);
    return () => { active = false; window.clearInterval(timer); };
  }, [workspace, jobs, selectedKb]);
  useEffect(() => () => abortRef.current?.abort(), []);

  const selected = useMemo(() => bases.find(item => item.kbId === selectedKb), [bases, selectedKb]);
  const activeJobs = jobs.filter(job => !['SUCCEEDED', 'FAILED', 'CANCELLED'].includes(job.status));
  const answerCount = messages.filter(item => item.role === 'ASSISTANT').length;

  async function login(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault(); setBusy(true); setNotice('');
    const values = new FormData(event.currentTarget);
    try { setWorkspace(await LiveWorkspace.login(String(values.get('loginName')), String(values.get('password')))); }
    catch (error) { setNotice(errorText(error)); }
    finally { setBusy(false); }
  }

  async function logout() {
    if (!workspace) return;
    setBusy(true);
    try { await workspace.logout(); setWorkspace(null); setBases([]); setSelectedKb(''); setDocuments([]); setSessions([]); setSessionId(''); setMessages([]); setJobs([]); setCitation(null); setNotice('已退出当前会话'); }
    catch (error) { setNotice(errorText(error)); }
    finally { setBusy(false); }
  }

  function openKnowledgeBaseDialog() {
    setKnowledgeBaseName('');
    setKnowledgeBaseDialogOpen(true);
  }

  async function createKnowledgeBase(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!workspace) return;
    const name = knowledgeBaseName.trim();
    if (!name) return;
    setBusy(true);
    try {
      const item = await workspace.createKnowledgeBase(name, '客服团队知识资料');
      await reloadBases(workspace);
      setSelectedKb(item.kbId);
      setKnowledgeBaseDialogOpen(false);
      setNotice('知识库已创建');
    }
    catch (error) { setNotice(errorText(error)); }
    finally { setBusy(false); }
  }

  async function upload(file?: File) {
    if (!workspace || !file || !selectedKb) return;
    setBusy(true); setNotice('');
    try { const job = await workspace.upload(selectedKb, file); setJobs(current => [job, ...current]); setDocuments(await workspace.documents(selectedKb)); setNotice(workspace.mode === 'demo' ? '本地演示任务已创建；处理状态为模拟数据。' : '上传已接收；可以在任务栏查看服务端处理状态。'); }
    catch (error) { setNotice(errorText(error)); }
    finally { setBusy(false); }
  }

  async function publish(document: DocumentItem) {
    if (!workspace) return;
    try { await workspace.publish(document); setDocuments(await workspace.documents(selectedKb)); setNotice(workspace.mode === 'demo' ? '演示文档已标记为已发布。' : '发布请求已提交。'); }
    catch (error) { setNotice(errorText(error)); }
  }

  async function createChat() {
    if (!workspace || !selectedKb) return;
    try { const chat = await workspace.createSession(selectedKb, '新对话'); setSessions(current => [chat, ...current]); setSessionId(chat.sessionId); setPage('chat'); }
    catch (error) { setNotice(errorText(error)); }
  }

  async function send(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!workspace || !sessionId || !question.trim() || busy) return;
    const text = question.trim(); setQuestion(''); setBusy(true); setNotice('');
    const controller = new AbortController(); abortRef.current = controller;
    const turnId = String(Date.now());
    setMessages(current => [...current, { messageId: `pending-${turnId}`, turnId, role: 'USER', content: text, contentStatus: 'FINAL', citationCount: 0 }, { messageId: `stream-${turnId}`, turnId, role: 'ASSISTANT', content: '', contentStatus: 'PARTIAL', citationCount: 0, citations: [] }]);
    let answerId = `stream-${turnId}`;
    try {
      await workspace.stream(sessionId, text, event => {
        setMessages(current => {
          const result = [...current];
          const index = result.findIndex(item => item.messageId === answerId);
          if (index < 0) return result;
          const answer = { ...result[index] };
          if (event.event === 'answer_delta') answer.content = (answer.content ?? '') + String(event.data.text ?? '');
          if (event.event === 'citation') answer.citations = [...(answer.citations ?? []), { citationNo: Number(event.data.citationNo), title: String(event.data.title), location: event.data.location as Citation['location'], citationEndpoint: String(event.data.citationEndpoint) }];
          if (event.event === 'refusal') answer.content = String(event.data.text ?? '未找到可用依据。');
          if (event.event === 'done') { answer.contentStatus = 'FINAL'; answer.messageId = String(event.data.messageId); }
          if (event.event === 'error') { answer.contentStatus = 'PARTIAL'; setNotice(String(event.data.safeMessage ?? '流式请求失败')); }
          result[index] = answer; return result;
        });
      }, controller.signal);
      setMessages(await workspace.messages(sessionId));
    } catch (error) {
      if (!(error instanceof DOMException && error.name === 'AbortError')) {
        setNotice(errorText(error));
        try { setMessages(await workspace.messages(sessionId)); } catch { /* Keep the partial answer visible. */ }
      }
    } finally { setBusy(false); abortRef.current = null; }
  }

  async function openCitation(item: Citation) {
    if (!workspace) return;
    try { setCitation(await workspace.citation(item)); }
    catch (error) { setCitation({ status: 'RESTRICTED', title: item.title, excerpt: errorText(error), reasonCode: 'CITATION_UNAVAILABLE' }); }
  }

  if (!workspace) return <Login busy={busy || restoring} notice={notice} onLogin={login} onDemo={() => { setNotice(''); setWorkspace(new DemoWorkspace()); }} />;

  return <div className="shell">
    <aside className="sidebar">
      <a className="brand" href="#home" onClick={event => { event.preventDefault(); setPage('overview'); }}><span className="brand-icon">知</span><span>知序<span className="brand-sub">SERVICE DESK</span></span></a>
      <div className="side-caption">工作空间</div>
      <button aria-label="总览" title="总览" className={`nav-item ${page === 'overview' ? 'active' : ''}`} onClick={() => setPage('overview')}><span>▦</span><span className="nav-label">总览</span></button>
      <button aria-label="知识库与文档" title="知识库与文档" className={`nav-item ${page === 'documents' ? 'active' : ''}`} onClick={() => setPage('documents')}><span>▤</span><span className="nav-label">知识库与文档</span></button>
      <button aria-label="智能问答" title="智能问答" className={`nav-item ${page === 'chat' ? 'active' : ''}`} onClick={() => setPage('chat')}><span>✳</span><span className="nav-label">智能问答</span></button>
      <div className="side-bottom"><div className="workspace-chip"><span className="online-dot"/><span>{workspace.user.tenants[0]?.name ?? '当前企业'}</span><span className="chevron">⌄</span></div><div className="profile"><div className="avatar">{workspace.user.user.displayName.slice(0, 1)}</div><div className="profile-meta"><strong>{workspace.user.user.displayName}</strong><span>{workspace.user.user.loginName}</span></div><button className="icon-button" title="退出登录" disabled={busy} onClick={() => void logout()}>↗</button></div></div>
    </aside>
    <main className="main">
      <header className="topbar"><div className="breadcrumbs">客服工作台 <span>/</span> <strong>{page === 'overview' ? '工作概览' : page === 'documents' ? '知识库管理' : '智能问答'}</strong></div><div className="top-actions"><span className={`mode-pill ${workspace.mode}`}>{workspace.mode === 'demo' ? '演示数据' : '已连接后端'}</span><button className="icon-button notification" title="通知">♧<i/></button><div className="avatar small">{workspace.user.user.displayName.slice(0, 1)}</div></div></header>
      {notice && <div className="notice" role="status"><span>{notice}</span><button onClick={() => setNotice('')} aria-label="关闭">×</button></div>}
      {workspace.mode === 'demo' && <div className="demo-banner"><span>✦</span><div><strong>本地演示模式</strong><span>以下知识库、任务、回答和引用均为浏览器内的合成示例，不会写入服务器。</span></div></div>}
      {page === 'overview' && <section className="page-content"><div className="welcome-row"><div><div className="eyebrow">{new Intl.DateTimeFormat('zh-CN', { dateStyle: 'full' }).format(new Date())}</div><h1>工作概览<span>，{workspace.user.user.displayName}</span></h1><p>管理团队知识，让每一次服务都有据可依。</p></div><button className="button primary" onClick={() => setPage('chat')}>✳ <span>开始问答</span></button></div>
        <div className="metric-grid"><Metric icon="▤" tone="blue" title="知识库" value={String(bases.length).padStart(2, '0')} foot="个可访问的知识空间"/><Metric icon="▧" tone="violet" title="文档总量" value={String(documents.length).padStart(2, '0')} foot="当前所选知识库"/><Metric icon="◷" tone="amber" title="处理中" value={String(activeJobs.length).padStart(2, '0')} foot="异步入库任务"/><Metric icon="✳" tone="green" title="本次会话回答" value={String(answerCount).padStart(2, '0')} foot="当前对话消息"/></div>
        <div className="section-heading"><div><h2>快捷入口</h2><p>从常用工作开始</p></div></div><div className="quick-grid"><Quick icon="＋" tone="blue" title="新建知识库" text="为团队资料创建独立知识空间" onClick={openKnowledgeBaseDialog}/><Quick icon="⇧" tone="violet" title="导入文档" text="上传资料并查看解析任务进度" onClick={() => setPage('documents')}/><Quick icon="✳" tone="green" title="知识问答" text="围绕已发布内容获取可溯源答案" onClick={() => setPage('chat')}/></div>
        <div className="lower-grid"><section className="panel"><div className="panel-heading"><div><h2>知识库</h2><p>你有权限访问的知识空间</p></div><button className="text-button" onClick={() => setPage('documents')}>查看全部 →</button></div>{bases.slice(0, 4).map(item => <button className="kb-row" key={item.kbId} onClick={() => { setSelectedKb(item.kbId); setPage('documents'); }}><div className="file-icon">▤</div><div className="row-main"><strong>{item.name}</strong><span>{item.description || '暂无描述'}</span></div><span className="status-tag success">{labelStatus[item.status] ?? item.status}</span></button>)}</section><section className="panel"><div className="panel-heading"><div><h2>最近任务</h2><p>异步文档入库状态</p></div><span className="tiny-count">{jobs.length}</span></div>{jobs.length === 0 ? <Empty text="还没有文档任务"/> : jobs.slice(0, 4).map(job => <JobRow job={job} key={job.jobId}/>)}</section></div>
      </section>}
      {page === 'documents' && <section className="page-content"><div className="page-title-row"><div><div className="eyebrow">内容中心</div><h1>知识库与文档</h1><p>上传资料、查看解析进度，并管理已发布知识。</p></div><button className="button primary" onClick={openKnowledgeBaseDialog}>＋ 新建知识库</button></div><div className="kb-selector panel"><div className="selector-label"><div className="file-icon large">▤</div><div><span>当前知识库</span><strong>{selected?.name ?? '选择知识库'}</strong></div></div><select aria-label="选择知识库" disabled={busy} value={selectedKb} onChange={event => setSelectedKb(event.target.value)}>{bases.map(item => <option value={item.kbId} key={item.kbId}>{item.name}</option>)}</select><label className="button secondary upload-button">⇧ 上传文档<input type="file" accept=".txt,.md,.pdf,.docx" disabled={!selectedKb || busy} onChange={event => { void upload(event.currentTarget.files?.[0]); event.currentTarget.value = ''; }}/></label></div><div className="panel document-panel"><div className="panel-heading"><div><h2>文档列表</h2><p>支持 TXT、Markdown、PDF、DOCX，单文件最大 20 MB</p></div><span className="tiny-count">{documents.length} 份</span></div>{documents.length === 0 ? <Empty text="此知识库还没有文档"/> : <div className="table-wrap"><table><thead><tr><th>文档名称</th><th>状态</th><th>文档 ID</th><th>操作</th></tr></thead><tbody>{documents.map(doc => <tr key={doc.documentId}><td><div className="table-file"><span className="file-icon">▧</span><strong>{doc.title}</strong></div></td><td><span className={`status-tag ${doc.state === 'PUBLISHED' ? 'success' : 'muted'}`}>{labelStatus[doc.state] ?? doc.state}</span></td><td className="muted-cell">{doc.documentId}</td><td>{doc.state !== 'PUBLISHED' && <button className="text-button" onClick={() => void publish(doc)}>发布</button>}</td></tr>)}</tbody></table></div>}</div><div className="panel task-panel"><div className="panel-heading"><div><h2>入库任务</h2><p>状态由后台 Worker 异步更新</p></div><span className="tiny-count">{jobs.length}</span></div>{jobs.length === 0 ? <Empty text="上传文档后，任务会显示在这里"/> : jobs.map(job => <JobRow job={job} key={job.jobId}/>)}</div></section>}
      {page === 'chat' && <section className="chat-layout"><aside className="chat-list panel"><div className="chat-list-head"><div><h2>对话</h2><span>{sessions.length} 个会话</span></div><button className="square-button" title="新建会话" disabled={busy || !selectedKb} onClick={() => void createChat()}>＋</button></div><div className="chat-scope"><span>回答范围</span><select aria-label="问答知识库" disabled={busy} value={selectedKb} onChange={event => setSelectedKb(event.target.value)}>{bases.map(item => <option value={item.kbId} key={item.kbId}>{item.name}</option>)}</select></div><div className="chat-list-items">{sessions.map(session => <button className={`chat-list-item ${sessionId === session.sessionId ? 'selected' : ''}`} key={session.sessionId} disabled={busy} onClick={() => setSessionId(session.sessionId)}><span>▱</span><span className="chat-item-title">{session.title}</span><span className="chat-arrow">›</span></button>)}</div><div className="chat-safe"><span>◈</span><span>回答仅基于当前有权访问的已发布知识。</span></div></aside><section className="conversation panel"><div className="conversation-head"><div className="conversation-icon">✳</div><div><strong>{sessions.find(item => item.sessionId === sessionId)?.title ?? '新对话'}</strong><span>{selected?.name ?? '尚未选择知识库'}</span></div><span className="secure-label">⌑ 权限校验开启</span></div><div className="message-scroll">{messages.length === 0 ? <div className="chat-empty"><div className="hero-sparkle">✳</div><div className="eyebrow">KNOWLEDGE ASSISTANT</div><h2>你好，有什么可以帮你？</h2><p>向知识库提问，答案将随流式内容逐步呈现。</p><div className="prompt-chips">{['退货申请有什么条件？', '物流异常应该如何处理？', '账号无法登录怎么排查？'].map(item => <button key={item} onClick={() => setQuestion(item)}>{item} <span>↗</span></button>)}</div></div> : messages.map(message => <MessageBubble message={message} streaming={busy && message.messageId.startsWith('stream-')} key={message.messageId} onCitation={openCitation}/>)}{busy && <div className="typing-indicator"><i/><i/><i/> 正在生成回答…</div>}</div><form className="composer" onSubmit={event => void send(event)}><textarea aria-label="输入问题" value={question} maxLength={2000} onChange={event => setQuestion(event.target.value)} onKeyDown={event => { if (event.key === 'Enter' && !event.shiftKey) { event.preventDefault(); event.currentTarget.form?.requestSubmit(); } }} placeholder="输入你的问题…（Enter 发送，Shift + Enter 换行）"/><div className="composer-foot"><span>基于已发布的知识库内容回答</span><div><span className="char-count">{question.length}/2000</span><button className="send-button" aria-label="发送" disabled={busy || !question.trim() || !sessionId}>↑</button></div></div></form></section></section>}
    </main>
    {knowledgeBaseDialogOpen && <div className="modal-backdrop" onClick={() => { if (!busy) setKnowledgeBaseDialogOpen(false); }}><section className="kb-modal panel" role="dialog" aria-modal="true" aria-labelledby="kb-dialog-title" onClick={event => event.stopPropagation()}><form className="kb-form" onSubmit={event => void createKnowledgeBase(event)}><div className="panel-heading"><div><div className="eyebrow">CONTENT SPACE</div><h2 id="kb-dialog-title">新建知识库</h2></div><button className="icon-button" type="button" aria-label="关闭" disabled={busy} onClick={() => setKnowledgeBaseDialogOpen(false)}>×</button></div><label htmlFor="kb-name">知识库名称</label><input id="kb-name" autoFocus required maxLength={80} value={knowledgeBaseName} onChange={event => setKnowledgeBaseName(event.target.value)} placeholder="例如：售后服务知识库"/><div className="kb-form-actions"><button className="button secondary" type="button" disabled={busy} onClick={() => setKnowledgeBaseDialogOpen(false)}>取消</button><button className="button primary" type="submit" disabled={busy || !knowledgeBaseName.trim()}>{busy ? '创建中…' : '创建知识库'}</button></div></form></section></div>}
    {citation && <div className="modal-backdrop" onClick={() => setCitation(null)}><section className="citation-modal panel" onClick={event => event.stopPropagation()}><div className="panel-heading"><div><div className="eyebrow">SOURCE REFERENCE</div><h2>{citation.title ?? '引用来源'}</h2></div><button className="icon-button" onClick={() => setCitation(null)}>×</button></div><div className={`status-tag ${citation.status === 'AVAILABLE' ? 'success' : 'muted'}`}>{citation.status === 'AVAILABLE' ? '当前可访问' : '来源受限'}</div><p>{citation.excerpt ?? (citation.reasonCode ? `来源当前不可用（${citation.reasonCode}）` : '暂无原文摘录')}</p><div className="source-note">引用内容会根据你当前的知识库访问权限重新校验。</div></section></div>}
  </div>;
}

function Login({ busy, notice, onLogin, onDemo }: { busy: boolean; notice: string; onLogin: (event: React.FormEvent<HTMLFormElement>) => void; onDemo: () => void }) {
  return <main className="login-page"><div className="login-decoration decoration-one"/><div className="login-decoration decoration-two"/><section className="login-card"><a className="brand login-brand" href="#login"><span className="brand-icon">知</span><span>知序<span className="brand-sub">SERVICE DESK</span></span></a><div className="login-intro"><div className="eyebrow">AI KNOWLEDGE WORKSPACE</div><h1>让专业知识，<br/><span>成为每一次服务的底气。</span></h1><p>安全管理团队知识，快速找到可靠答案。</p></div>{notice && <div className="notice login-notice" role="alert">{notice}</div>}<form className="login-form" onSubmit={onLogin}><label>账号<input name="loginName" autoComplete="username" required maxLength={128} placeholder="请输入账号"/></label><label>密码<input name="password" type="password" autoComplete="current-password" required maxLength={256} placeholder="请输入密码"/></label><button className="button primary login-submit" disabled={busy}>{busy ? '正在登录…' : '登 录'} <span>→</span></button></form><div className="login-divider"><span>或者先体验界面</span></div><button className="button secondary demo-button" onClick={onDemo}>✦ 进入本地演示模式</button><div className="login-foot">Cookie 会话 · CSRF 校验 · 多租户知识隔离</div></section><aside className="login-visual"><div className="visual-orbit orbit-a"/><div className="visual-orbit orbit-b"/><div className="visual-window"><div className="visual-window-bar"><i/><i/><i/><span>知识问答</span></div><div className="visual-question">退货申请的时限是多久？</div><div className="visual-answer"><div className="visual-ai">✳</div><div><div className="visual-lines"><i/><i/><i/></div><div className="visual-source">▤　退换货服务政策 <span>第 2 节</span></div></div></div><div className="visual-progress"><i/></div></div><div className="visual-note">GROUND ANSWERS IN TEAM KNOWLEDGE <span>✦</span></div></aside></main>;
}

function Metric({ icon, tone, title, value, foot }: { icon: string; tone: string; title: string; value: string; foot: string }) { return <article className="metric-card"><div className={`metric-icon ${tone}`}>{icon}</div><span className="metric-title">{title}</span><strong>{value}</strong><span className="metric-foot">{foot}</span></article>; }
function Quick({ icon, tone, title, text, onClick }: { icon: string; tone: string; title: string; text: string; onClick: () => void }) { return <button className="quick-card" onClick={onClick}><div className={`quick-icon ${tone}`}>{icon}</div><strong>{title}</strong><span>{text}</span><i>→</i></button>; }
function JobRow({ job }: { job: Job }) { return <div className="job-row"><div className="job-glyph">⇧</div><div className="job-main"><div><strong>文档入库任务</strong><span>{labelStatus[job.status] ?? job.status}</span></div><small>{job.stage} · {job.progress}%</small><div className="progress-track"><i style={{ width: `${job.progress}%` }}/></div></div><span className="job-percent">{job.progress}%</span></div>; }
function Empty({ text }: { text: string }) { return <div className="empty-state"><span>▤</span><p>{text}</p></div>; }
function MessageBubble({ message, streaming, onCitation }: { message: Message; streaming?: boolean; onCitation: (citation: Citation) => void }) { const assistant = message.role === 'ASSISTANT'; const renderLocation = (value: Citation['location']) => typeof value === 'string' ? value : value?.headingPath ?? (value?.pageStart ? `第 ${value.pageStart}${value.pageEnd && value.pageEnd !== value.pageStart ? `–${value.pageEnd}` : ''} 页` : '来源定位'); return <article className={`message-row ${assistant ? 'assistant' : 'human'}`}>{assistant && <div className="message-avatar">✳</div>}<div className="message-content"><div className="message-author">{assistant ? '知序助手' : '我'}{assistant && message.contentStatus === 'PARTIAL' && <span className="live-label">{streaming ? '正在回答' : '未完整生成'}</span>}</div><div className="message-text">{message.content || (assistant ? streaming ? <span className="typing-cursor">▍</span> : '本轮未生成完整回答，可重新提问。' : '')}</div>{assistant && (message.citations?.length ?? 0) > 0 && <div className="citation-list">{message.citations?.map(item => <button key={item.citationNo} onClick={() => onCitation(item)}><span>▤</span> [{item.citationNo}] {item.title} · {renderLocation(item.location)} <i>↗</i></button>)}</div>}</div></article>; }
