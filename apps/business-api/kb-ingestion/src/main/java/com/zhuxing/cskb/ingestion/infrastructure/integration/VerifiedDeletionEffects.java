package com.zhuxing.cskb.ingestion.infrastructure.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.ingestion.application.gateway.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

public final class VerifiedDeletionEffects implements DeletionEffects {
    private final DeletionBusinessData business;
    private final DeletionCopyStore copies;
    private final DeletionLedger ledger;
    private final ObjectMapper mapper;
    private final Clock clock;

    public VerifiedDeletionEffects(
            DeletionBusinessData business,
            DeletionCopyStore copies,
            DeletionLedger ledger,
            ObjectMapper mapper,
            Clock clock) {
        this.business = business;
        this.copies = copies;
        this.ledger = ledger;
        this.mapper = mapper;
        this.clock = clock;
    }

    public Scope blockAndSnapshot(
            ExecutionContext c,
            String type,
            ResourceId id,
            long expectedRowVersion,
            String confirmName,
            ResourceId requestId) {
        String snapshot =
                business.blockAndSnapshot(c, type, id, expectedRowVersion, confirmName, requestId);
        var s = scope(c, snapshot);
        if (!type.equals(s.path("resourceType").asText())
                || !id.value().equals(s.path("resourceId").asText())) fail();
        return new Scope(snapshot, ids(s, "documentIds"));
    }

    public void authorizeStatus(ExecutionContext c, String snapshot) {
        scope(c, snapshot);
        business.authorize(c, snapshot);
    }

    public Receipt exportImmutableLedger(
            ExecutionContext c, ResourceId requestId, String snapshot) {
        scope(c, snapshot);
        var r = ledger.appendAndVerify(c.tenant().tenantId().value(), requestId.value(), snapshot);
        if (r == null
                || !sha(snapshot).equals(r.sha256())
                || r.highWatermark() < 1
                || r.confirmedAt() == null) fail();
        return new Receipt(r.key(), r.confirmedAt(), r.highWatermark());
    }

    public void cancelInflight(ExecutionContext c, String snapshot) {
        scope(c, snapshot);
        business.cancel(c, snapshot);
    }

    public void sweepSearchAllBuilds(ExecutionContext c, String snapshot) {
        var s = scope(c, snapshot);
        copies.deleteSearchScope(
                c.tenant().tenantId().value(), ids(s, "documentIds"), searchKbIds(s));
    }

    public void sweepObjectAllVersions(ExecutionContext c, String snapshot) {
        var s = scope(c, snapshot);
        copies.deleteObjectPrefixes(c.tenant().tenantId().value(), strings(s, "objectPrefixes"));
    }

    public void maskDatabaseTextAndDerived(ExecutionContext c, String snapshot) {
        scope(c, snapshot);
        business.mask(c, snapshot);
    }

    public Verification finalSweepAndVerify(ExecutionContext c, String snapshot) {
        var s = scope(c, snapshot);
        Instant writersExpireAt;
        try {
            writersExpireAt = Instant.parse(s.path("writersExpireAt").asText());
        } catch (RuntimeException e) {
            throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        }
        if (writersExpireAt.isAfter(clock.instant())) return new Verification(null, false, false);
        // Repeat EVERY branch after the last valid writer can no longer submit output.
        sweepSearchAllBuilds(c, snapshot);
        sweepObjectAllVersions(c, snapshot);
        business.mask(c, snapshot);
        boolean absent =
                copies.searchScopeAbsent(
                                c.tenant().tenantId().value(),
                                ids(s, "documentIds"),
                                searchKbIds(s))
                        && copies.objectPrefixesAbsent(
                                c.tenant().tenantId().value(), strings(s, "objectPrefixes"))
                        && business.absent(c, snapshot);
        return new Verification(sha(snapshot + ":" + absent + ":" + writersExpireAt), absent, true);
    }

    public void markDeleted(ExecutionContext c, String snapshot) {
        scope(c, snapshot);
        business.markDeleted(c, snapshot);
    }

    public void replayLatestLedger(ExecutionContext c, Instant cutoff) {
        var replay = ledger.latestVerified(c.tenant().tenantId().value(), cutoff);
        if (replay == null
                || replay.highWatermark() < 0
                || replay.coveredThrough() == null
                || replay.coveredThrough().isBefore(cutoff)
                || !replay.pendingIntentsIncluded()) fail();
        for (String snapshot : replay.snapshots()) {
            scope(c, snapshot);
            business.replayBlock(c, snapshot);
            business.cancel(c, snapshot);
            var verified = finalSweepAndVerify(c, snapshot);
            if (!verified.allOnlineCopiesAbsent() || !verified.oldWritersExpired()) fail();
            business.markDeleted(c, snapshot);
        }
    }

    public void purgeUnconfirmedUpload(ExecutionContext c, String bucket, String key) {
        if (key == null || !key.startsWith("quarantine/" + c.tenant().tenantId().value() + "/"))
            fail();
        copies.deleteObjectPrefixes(c.tenant().tenantId().value(), List.of(key));
        if (!copies.objectPrefixesAbsent(c.tenant().tenantId().value(), List.of(key))) fail();
    }

    private JsonNode scope(ExecutionContext c, String json) {
        try {
            if (json == null || json.getBytes(StandardCharsets.UTF_8).length > 262144) fail();
            var s = mapper.readTree(json);
            if (!s.isObject()
                    || s.path("schemaVersion").asInt() != 1
                    || !c.tenant().tenantId().value().equals(s.path("tenantId").asText())) fail();
            ids(s, "documentIds");
            ids(s, "kbIds");
            for (String p : strings(s, "objectPrefixes")) {
                String tenant = c.tenant().tenantId().value();
                if (!(p.startsWith("quarantine/" + tenant + "/")
                                || p.startsWith("originals/" + tenant + "/")
                                || p.startsWith("artifacts/" + tenant + "/"))
                        || p.contains("..")
                        || p.contains("//")
                        || p.length() > 512) fail();
            }
            return s;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        }
    }

    private List<String> searchKbIds(JsonNode s) {
        return "KB".equals(s.path("resourceType").asText()) ? ids(s, "kbIds") : List.of();
    }

    private List<String> ids(JsonNode s, String field) {
        var values = strings(s, field);
        values.forEach(ResourceId::new);
        return values;
    }

    private List<String> strings(JsonNode s, String field) {
        var n = s.path(field);
        if (!n.isArray() || n.size() > 10000) fail();
        var result = new ArrayList<String>();
        n.forEach(
                item -> {
                    if (!item.isTextual()) fail();
                    result.add(item.asText());
                });
        return List.copyOf(result);
    }

    private static void fail() {
        throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
    }

    private static String sha(String s) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
