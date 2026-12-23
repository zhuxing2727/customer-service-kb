package com.zhuxing.cskb.boot.bootstrap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.*;
import com.zhuxing.cskb.common.error.*;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.api.*;
import com.zhuxing.cskb.governance.application.gateway.ModelCallOwnership;
import com.zhuxing.cskb.ingestion.api.IngestionFacade;
import com.zhuxing.cskb.ingestion.application.gateway.*;
import com.zhuxing.cskb.knowledge.api.*;
import com.zhuxing.cskb.platform.infrastructure.context.ExecutionContexts;
import com.zhuxing.cskb.platform.infrastructure.storage.S3Signer;
import java.net.URI;
import java.time.Clock;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration
@ConditionalOnProperty(
        name = {"CSKB_AUTH_ENABLED", "CSKB_BACKEND_ENABLED"},
        havingValue = "true")
public class BackendDomainConnections {
    @Bean
    ModelCallOwnership modelCallOwnership(
            ObjectProvider<IngestionFacade> ingestion,
            ObjectProvider<ConversationModelCalls> conversations) {
        return new ModelCallOwnership() {
            public ResourceId requireOwner(
                    TenantContext context, ResourceId turnId, ResourceId jobId) {
                if ((turnId == null) == (jobId == null))
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                if (!ExecutionContexts.requireTenant().tenantId().equals(context.tenantId()))
                    throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
                return jobId != null
                        ? ingestion.getObject().requireModelCallOwner(context, jobId)
                        : conversations.getObject().requireModelCallOwner(context, turnId);
            }

            public boolean assignedEmbeddingProfile(
                    TenantContext context,
                    ResourceId turnId,
                    ResourceId jobId,
                    ResourceId profileId,
                    int revision,
                    String signature) {
                if (turnId != null || jobId == null) return false;
                requireOwner(context, null, jobId);
                return ingestion
                        .getObject()
                        .assignedEmbeddingProfile(context, jobId, profileId, revision, signature);
            }
        };
    }

    @Bean
    DeletionStorageSigning deletionStorageSigning(Environment env, Clock clock) {
        URI endpoint = URI.create(env.getRequiredProperty("S3_ENDPOINT_URL"));
        if (List.of("staging", "production").contains(env.getProperty("APP_ENV", "local"))
                && !"https".equals(endpoint.getScheme()))
            throw new IllegalArgumentException("DELETION_STORAGE_TLS_REQUIRED");
        var signer =
                new S3Signer(
                        endpoint,
                        env.getRequiredProperty("S3_BUCKET"),
                        env.getProperty("S3_REGION", "us-east-1"),
                        env.getRequiredProperty("S3_DELETION_ACCESS_KEY_ID"),
                        env.getRequiredProperty("S3_DELETION_SECRET_ACCESS_KEY"),
                        clock);
        return (method, key, query) ->
                new DeletionStorageSigning.Request(
                        signer.uri(key, query),
                        signer.sign(method, key, query, Map.of(), S3Signer.sha256(new byte[0])));
    }

    @Bean
    DeletionBusinessData deletionBusinessData(
            KnowledgeDeletion knowledge,
            KnowledgeBaseFacade bases,
            ObjectProvider<ConversationApi> conversationProvider,
            ObjectProvider<ConversationRetention> retentionProvider,
            ObjectMapper json,
            Clock clock) {
        return new DeletionBusinessData() {
            private ConversationRetention retention() {
                return retentionProvider.getObject();
            }

            private KnowledgeDeletion.Scope kind(String type) {
                return switch (type) {
                    case "DOCUMENT" -> KnowledgeDeletion.Scope.DOCUMENT;
                    case "KB" -> KnowledgeDeletion.Scope.KNOWLEDGE_BASE;
                    default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                };
            }

            private com.fasterxml.jackson.databind.JsonNode snapshot(
                    ExecutionContext c, String value) {
                try {
                    var node = json.readTree(value);
                    if (!c.tenant().tenantId().value().equals(node.path("tenantId").asText()))
                        throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
                    new ResourceId(node.path("resourceId").asText());
                    return node;
                } catch (java.io.IOException error) {
                    throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
                }
            }

            public String blockAndSnapshot(
                    ExecutionContext c,
                    String type,
                    ResourceId id,
                    long version,
                    String confirmName,
                    ResourceId requestId) {
                var tenant = c.tenant().tenantId();
                var member = c.tenant().memberId();
                if (member == null) throw new BusinessException(ErrorCode.AUTH_REQUIRED);
                var node =
                        json.createObjectNode()
                                .put("schemaVersion", 1)
                                .put("tenantId", tenant.value())
                                .put("resourceType", type)
                                .put("resourceId", id.value())
                                .put("requestId", requestId.value())
                                .put("requestedBy", member.value())
                                .put(
                                        "writersExpireAt",
                                        clock.instant().plusSeconds(360).toString());
                var docs = node.putArray("documentIds");
                var kbs = node.putArray("kbIds");
                var prefixes = node.putArray("objectPrefixes");
                if ("CHAT".equals(type)) {
                    conversationProvider.getObject().session(c, id);
                    retention().blockChat(c, id);
                } else {
                    if ("KB".equals(type)) {
                        var kb = bases.get(tenant, member, id);
                        if (!Objects.equals(kb.name(), confirmName))
                            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                        version = kb.rowVersion();
                    }
                    var scope = knowledge.block(tenant, member, kind(type), id, version, requestId);
                    kbs.add(scope.kbId().value());
                    var allPrefixes = new LinkedHashSet<String>();
                    for (var doc : scope.documentIds()) {
                        docs.add(doc.value());
                        allPrefixes.add("originals/" + tenant.value() + "/" + doc.value() + "/");
                    }
                    for (var file : scope.fileObjectIds()) {
                        allPrefixes.add("quarantine/" + tenant.value() + "/" + file.value() + "/");
                        allPrefixes.add("originals/" + tenant.value() + "/" + file.value() + "/");
                    }
                    for (var v : scope.versionIds())
                        allPrefixes.add("artifacts/" + tenant.value() + "/" + v.value() + "/");
                    allPrefixes.forEach(prefixes::add);
                }
                return node.toString();
            }

            public void authorize(ExecutionContext c, String value) {
                var s = snapshot(c, value);
                if (c.tenant().memberId() == null
                        || !c.tenant().memberId().value().equals(s.path("requestedBy").asText()))
                    throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
            }

            public void cancel(ExecutionContext c, String value) {
                var s = snapshot(c, value);
                var id = new ResourceId(s.path("resourceId").asText());
                switch (s.path("resourceType").asText()) {
                    case "DOCUMENT" -> retention().restrictDocument(c, id);
                    case "KB" -> retention().restrictKnowledgeBase(c, id);
                    case "CHAT" -> retention().blockChat(c, id);
                    default -> throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
                }
            }

            public void mask(ExecutionContext c, String value) {
                var s = snapshot(c, value);
                String type = s.path("resourceType").asText();
                var id = new ResourceId(s.path("resourceId").asText());
                if ("CHAT".equals(type)) {
                    retention().deleteChatContent(c, id);
                    return;
                }
                knowledge.maskOwnedContent(c.tenant().tenantId(), kind(type), id);
                if ("DOCUMENT".equals(type)) retention().deleteDocumentContent(c, id);
                else retention().deleteKnowledgeBaseContent(c, id);
            }

            public boolean absent(ExecutionContext c, String value) {
                var s = snapshot(c, value);
                String type = s.path("resourceType").asText();
                var id = new ResourceId(s.path("resourceId").asText());
                if ("CHAT".equals(type)) return retention().chatContentAbsent(c, id);
                return knowledge.verifyMasked(c.tenant().tenantId(), kind(type), id)
                        && ("DOCUMENT".equals(type)
                                ? retention().documentContentAbsent(c, id)
                                : retention().knowledgeBaseContentAbsent(c, id));
            }

            public void markDeleted(ExecutionContext c, String value) {
                var s = snapshot(c, value);
                String type = s.path("resourceType").asText();
                var id = new ResourceId(s.path("resourceId").asText());
                if ("CHAT".equals(type)) retention().deleteChatContent(c, id);
                else knowledge.tombstone(c.tenant().tenantId(), kind(type), id);
            }

            public void replayBlock(ExecutionContext c, String value) {
                var s = snapshot(c, value);
                String type = s.path("resourceType").asText();
                var id = new ResourceId(s.path("resourceId").asText());
                if ("CHAT".equals(type)) retention().blockChat(c, id);
                else
                    knowledge.replayBlock(
                            c.tenant().tenantId(),
                            kind(type),
                            id,
                            new ResourceId(s.path("requestId").asText()));
                cancel(c, value);
            }
        };
    }
}
