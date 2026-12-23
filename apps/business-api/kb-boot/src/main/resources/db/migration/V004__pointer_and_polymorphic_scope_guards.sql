-- Forward-only completion of referential guards found during T05 review.
-- V001-V003 are left unchanged. No data is deleted and no FK cascades.
SET time_zone = '+00:00';

ALTER TABLE document_chunks ADD UNIQUE KEY uq_chunks_manifest_identity (tenant_id,manifest_id,id);
ALTER TABLE ingest_jobs ADD UNIQUE KEY uq_jobs_version_identity (tenant_id,version_id,id);

ALTER TABLE message_citations
  ADD CONSTRAINT fk_citations_chunk_identity FOREIGN KEY (tenant_id,manifest_id,chunk_id)
    REFERENCES document_chunks (tenant_id,manifest_id,id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  ADD CONSTRAINT ck_citations_source_chain CHECK
    ((manifest_id IS NULL OR version_id IS NOT NULL) AND (chunk_id IS NULL OR manifest_id IS NOT NULL));

ALTER TABLE documents ADD CONSTRAINT fk_document_published_version
  FOREIGN KEY (tenant_id,id,published_version_id)
  REFERENCES document_versions (tenant_id,document_id,id) ON DELETE RESTRICT ON UPDATE RESTRICT;
ALTER TABLE document_versions
  ADD CONSTRAINT fk_version_active_manifest FOREIGN KEY (tenant_id,id,active_manifest_id)
    REFERENCES document_manifests (tenant_id,version_id,id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  ADD CONSTRAINT fk_version_current_job FOREIGN KEY (tenant_id,id,current_job_id)
    REFERENCES ingest_jobs (tenant_id,version_id,id) ON DELETE RESTRICT ON UPDATE RESTRICT;
ALTER TABLE document_manifests ADD CONSTRAINT fk_manifest_job_version
  FOREIGN KEY (tenant_id,version_id,job_id)
  REFERENCES ingest_jobs (tenant_id,version_id,id) ON DELETE RESTRICT ON UPDATE RESTRICT;
ALTER TABLE ingest_jobs ADD CONSTRAINT ck_job_manifest_requires_version
  CHECK (manifest_id IS NULL OR version_id IS NOT NULL);
ALTER TABLE chat_sessions
  ADD CONSTRAINT fk_session_active_turn FOREIGN KEY (tenant_id,id,active_turn_id)
    REFERENCES chat_turns (tenant_id,session_id,id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  ADD CONSTRAINT ck_session_scope CHECK
    (JSON_CONTAINS_PATH(kb_scope_json,'one','$.kbIds') AND JSON_TYPE(JSON_EXTRACT(kb_scope_json,'$.kbIds'))='ARRAY'
      AND JSON_LENGTH(JSON_EXTRACT(kb_scope_json,'$.kbIds')) BETWEEN 1 AND 5);

ALTER TABLE tenants
  ADD CONSTRAINT fk_tenant_embedding_profile FOREIGN KEY (id,active_embedding_profile_id)
    REFERENCES model_profiles (tenant_id,id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  ADD CONSTRAINT fk_tenant_chat_profile FOREIGN KEY (id,default_chat_profile_id)
    REFERENCES model_profiles (tenant_id,id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  ADD CONSTRAINT fk_tenant_rerank_profile FOREIGN KEY (id,default_rerank_profile_id)
    REFERENCES model_profiles (tenant_id,id) ON DELETE RESTRICT ON UPDATE RESTRICT;

ALTER TABLE quota_policies
  ADD COLUMN member_scope_id BIGINT UNSIGNED
    GENERATED ALWAYS AS (CASE WHEN scope_type='MEMBER' THEN scope_id ELSE NULL END) STORED
    COMMENT 'Derived member scope for tenant-safe composite foreign key',
  ADD CONSTRAINT ck_quota_tenant_scope CHECK (scope_type <> 'TENANT' OR scope_id=tenant_id),
  ADD CONSTRAINT fk_quota_member_scope FOREIGN KEY (tenant_id,member_scope_id)
    REFERENCES tenant_members (tenant_id,id) ON DELETE RESTRICT ON UPDATE RESTRICT;
