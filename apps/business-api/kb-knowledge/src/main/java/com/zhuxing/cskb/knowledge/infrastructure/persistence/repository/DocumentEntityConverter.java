package com.zhuxing.cskb.knowledge.infrastructure.persistence.repository;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.domain.model.DocumentData.*;
import com.zhuxing.cskb.knowledge.infrastructure.persistence.entity.*;

final class DocumentEntityConverter {
    private DocumentEntityConverter() {}

    static ResourceId id(String value) {
        return value == null ? null : new ResourceId(value);
    }

    static String value(ResourceId id) {
        return id == null ? null : id.value();
    }

    static Document document(DocumentEntity e) {
        return e == null
                ? null
                : new Document(
                        id(e.getId()),
                        id(e.getKbId()),
                        e.getTitle(),
                        e.getState(),
                        id(e.getPublishedVersionId()),
                        e.getRowVersion(),
                        e.getNextVersionNo(),
                        e.getCreatedAt());
    }

    static Version version(DocumentVersionEntity e) {
        return e == null
                ? null
                : new Version(
                        id(e.getId()),
                        id(e.getDocumentId()),
                        id(e.getFileObjectId()),
                        e.getVersionNo(),
                        e.getProcessingStatus(),
                        id(e.getActiveManifestId()),
                        id(e.getCurrentJobId()),
                        e.getParserProfile(),
                        e.getChunkProfile(),
                        e.getSourceSha256(),
                        e.getPageCount(),
                        e.getChunkCount(),
                        e.getFailureCode(),
                        e.getCreatedAt());
    }

    static Chunk chunk(DocumentChunkEntity e) {
        return e == null
                ? null
                : new Chunk(
                        id(e.getId()),
                        id(e.getKbId()),
                        id(e.getDocumentId()),
                        id(e.getVersionId()),
                        id(e.getManifestId()),
                        e.getChunkOrdinal(),
                        e.getContent(),
                        e.getContentSha256(),
                        e.getTokenCount(),
                        e.getCharStart(),
                        e.getCharEnd(),
                        e.getPageStart(),
                        e.getPageEnd(),
                        e.getHeadingPath(),
                        e.getBlockType(),
                        e.getAnchorJson(),
                        e.getSourceQuality(),
                        e.getCreatedAt());
    }

    static Manifest manifest(DocumentManifestEntity e) {
        return e == null
                ? null
                : new Manifest(
                        id(e.getId()),
                        id(e.getVersionId()),
                        id(e.getJobId()),
                        e.getAttempt(),
                        e.getFencingToken(),
                        e.getStatus(),
                        e.getManifestObjectKey(),
                        e.getManifestSha256(),
                        e.getContentSignature(),
                        e.getParserSignature(),
                        e.getChunkSignature(),
                        e.getChunkCount(),
                        e.getImportedChunkCount(),
                        e.getIndexTargetsJson());
    }

    static Build build(IndexBuildEntity e) {
        return e == null
                ? null
                : new Build(
                        id(e.getId()),
                        id(e.getManifestId()),
                        id(e.getJobId()),
                        e.getGeneration(),
                        e.getAttempt(),
                        e.getFencingToken(),
                        e.getEmbeddingSignature(),
                        e.getDimension(),
                        e.getPhysicalIndexRef(),
                        e.getStatus(),
                        e.getExpectedChunks(),
                        e.getIndexedChunks(),
                        e.getChecksum());
    }

    static DocumentEntity entity(Document d) {
        var e = new DocumentEntity();
        e.setId(value(d.id()));
        e.setKbId(value(d.kbId()));
        e.setTitle(d.title());
        return e;
    }

    static DocumentVersionEntity entity(Version d) {
        var e = new DocumentVersionEntity();
        e.setId(value(d.id()));
        e.setDocumentId(value(d.documentId()));
        e.setFileObjectId(value(d.fileObjectId()));
        e.setVersionNo(d.versionNo());
        e.setParserProfile(d.parserProfile());
        e.setChunkProfile(d.chunkProfile());
        e.setSourceSha256(d.sourceSha256());
        return e;
    }

    static DocumentChunkEntity entity(Chunk d) {
        var e = new DocumentChunkEntity();
        e.setId(value(d.id()));
        e.setKbId(value(d.kbId()));
        e.setDocumentId(value(d.documentId()));
        e.setVersionId(value(d.versionId()));
        e.setManifestId(value(d.manifestId()));
        e.setChunkOrdinal(d.chunkOrdinal());
        e.setContent(d.content());
        e.setContentSha256(d.contentSha256());
        e.setTokenCount(d.tokenCount());
        e.setCharStart(d.charStart());
        e.setCharEnd(d.charEnd());
        e.setPageStart(d.pageStart());
        e.setPageEnd(d.pageEnd());
        e.setHeadingPath(d.headingPath());
        e.setBlockType(d.blockType());
        e.setAnchorJson(d.anchorJson());
        e.setSourceQuality(d.sourceQuality());
        return e;
    }

    static DocumentManifestEntity entity(Manifest d) {
        var e = new DocumentManifestEntity();
        e.setId(value(d.id()));
        e.setVersionId(value(d.versionId()));
        e.setJobId(value(d.jobId()));
        e.setAttempt(d.attempt());
        e.setFencingToken(d.fencingToken());
        e.setManifestObjectKey(d.objectKey());
        e.setManifestSha256(d.sha256());
        e.setContentSignature(d.contentSignature());
        e.setParserSignature(d.parserSignature());
        e.setChunkSignature(d.chunkSignature());
        e.setChunkCount(d.chunkCount());
        e.setIndexTargetsJson(d.indexTargetsJson());
        return e;
    }

    static IndexBuildEntity entity(Build d) {
        var e = new IndexBuildEntity();
        e.setId(value(d.id()));
        e.setManifestId(value(d.manifestId()));
        e.setJobId(value(d.jobId()));
        e.setGeneration(d.generation());
        e.setAttempt(d.attempt());
        e.setFencingToken(d.fencingToken());
        e.setEmbeddingSignature(d.embeddingSignature());
        e.setDimension(d.dimension());
        e.setPhysicalIndexRef(d.physicalIndexRef());
        e.setExpectedChunks(d.expectedChunks());
        e.setIndexedChunks(d.indexedChunks());
        e.setChecksum(d.checksum());
        return e;
    }
}
