export interface KnowledgeBase {
  kbId: string;
  name: string;
  description: string | null;
  status: string;
  rowVersion: number;
  permissions: string[];
}

export interface DocumentItem {
  documentId: string;
  kbId: string;
  title: string;
  state: string;
  publishedVersionId: string | null;
  rowVersion: number;
}

export interface DocumentVersion {
  versionId: string;
  processingStatus: string;
}

export interface Job {
  jobId: string;
  documentId: string;
  status: string;
  stage: string;
  progress: number;
  retryable: boolean;
  errorCode: string | null;
  rowVersion: number;
}

export interface ChatSession {
  sessionId: string;
  title: string;
  kbIds: string[];
  rowVersion: number;
}

export interface Citation {
  citationNo: number;
  title: string;
  location: string | { pageStart?: number | null; pageEnd?: number | null; headingPath?: string | null };
  citationEndpoint?: string;
  excerpt?: string;
}

export interface Message {
  messageId: string;
  turnId: string;
  role: 'USER' | 'ASSISTANT';
  content: string | null;
  contentStatus: string;
  citationCount: number;
  citations?: Citation[];
}

export interface CurrentUser {
  user: { userId: string; loginName: string; displayName: string };
  tenants: { tenantId: string; name: string; permissions: string[] }[];
}

export interface CitationDetail {
  status: string;
  title: string | null;
  excerpt: string | null;
  reasonCode: string | null;
}

export interface StreamEvent {
  event: string;
  data: Record<string, unknown>;
}

export interface Workspace {
  readonly mode: 'demo' | 'live';
  user: CurrentUser;
  knowledgeBases(): Promise<KnowledgeBase[]>;
  createKnowledgeBase(name: string, description: string): Promise<KnowledgeBase>;
  documents(kbId: string): Promise<DocumentItem[]>;
  upload(kbId: string, file: File): Promise<Job>;
  job(jobId: string): Promise<Job>;
  publish(document: DocumentItem): Promise<void>;
  sessions(): Promise<ChatSession[]>;
  createSession(kbId: string, title: string): Promise<ChatSession>;
  messages(sessionId: string): Promise<Message[]>;
  stream(sessionId: string, question: string, onEvent: (event: StreamEvent) => void, signal: AbortSignal): Promise<void>;
  cancel(turnId: string): Promise<void>;
  citation(citation: Citation): Promise<CitationDetail>;
  logout(): Promise<void>;
}
