package com.zhuxing.cskb.conversation.domain.policy;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.conversation.domain.model.ConversationModels.Source;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

public final class EvidencePolicy {
    private static final Pattern CITATION = Pattern.compile("\\[([0-9]+)\\]");

    private EvidencePolicy() {}

    public static List<Source> select(List<Source> candidates) {
        var selected = new ArrayList<Source>();
        var seen = new HashSet<String>();
        var counts = new HashMap<String, Integer>();
        int tokens = 0;
        for (var source : candidates) {
            String doc = source.documentId().value();
            String key = source.chunkId() + ":" + source.indexBuildId();
            int cost =
                    Math.max(
                            source.tokenCount(),
                            source.content().codePointCount(0, source.content().length()));
            if (source.content().isBlank()
                    || source.content().getBytes(StandardCharsets.UTF_8).length > 16384
                    || !source.contentHash().equals(hash(source.content()))
                    || !"AVAILABLE".equals(source.state())) {
                throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
            }
            boolean overlaps =
                    selected.stream()
                            .anyMatch(
                                    prior ->
                                            prior.documentId().equals(source.documentId())
                                                    && prior.versionId().equals(source.versionId())
                                                    && prior.location().charStart()
                                                            < source.location().charEnd()
                                                    && source.location().charStart()
                                                            < prior.location().charEnd());
            if (!seen.add(key)
                    || overlaps
                    || counts.getOrDefault(doc, 0) >= 3
                    || tokens + cost > 6000) continue;
            selected.add(source);
            counts.merge(doc, 1, Integer::sum);
            tokens += cost;
            if (selected.size() == 8) break;
        }
        return List.copyOf(selected);
    }

    public static Set<Integer> citations(String text, int count, boolean requireCitation) {
        var matcher = CITATION.matcher(text);
        var result = new TreeSet<Integer>();
        while (matcher.find()) {
            try {
                int n = Integer.parseInt(matcher.group(1));
                if (n < 1 || n > count) throw new NumberFormatException();
                result.add(n);
            } catch (NumberFormatException invalid) {
                throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
            }
        }
        if (requireCitation && result.isEmpty())
            throw new BusinessException(ErrorCode.EVIDENCE_INVALID);
        return result;
    }

    public static String hash(String text) {
        try {
            return HexFormat.of()
                    .formatHex(
                            java.security.MessageDigest.getInstance("SHA-256")
                                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
