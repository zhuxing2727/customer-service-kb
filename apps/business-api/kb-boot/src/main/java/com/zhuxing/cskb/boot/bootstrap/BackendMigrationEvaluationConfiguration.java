package com.zhuxing.cskb.boot.bootstrap;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhuxing.cskb.common.context.ExecutionContext;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.knowledge.application.gateway.KnowledgeMigrationEvaluation;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Server-controlled approval files are the sole source of migration evaluation decisions. */
@Configuration
public class BackendMigrationEvaluationConfiguration {
    @Bean
    KnowledgeMigrationEvaluation knowledgeMigrationEvaluation(Environment environment) {
        return new ApprovedFiles(
                environment.getProperty("CSKB_MIGRATION_EVALUATION_APPROVALS_FILE"),
                environment.getProperty("CSKB_MIGRATION_EVALUATION_APPROVALS_SHA256"));
    }

    public static final class ApprovedFiles implements KnowledgeMigrationEvaluation {
        private static final Result DENIED = new Result(null, false);
        private static final int MAX_BYTES = 2 * 1024 * 1024;
        private final String approvalFile;
        private final String approvalHash;
        private final ObjectMapper json =
                new ObjectMapper(
                                JsonFactory.builder()
                                        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                                        .streamReadConstraints(
                                                StreamReadConstraints.builder()
                                                        .maxNestingDepth(24)
                                                        .maxStringLength(4096)
                                                        .build())
                                        .build())
                        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

        public ApprovedFiles(String approvalFile, String approvalHash) {
            this.approvalFile = approvalFile;
            this.approvalHash = approvalHash;
        }

        @Override
        public Result evaluate(
                ExecutionContext context,
                String generation,
                ResourceId profileId,
                long configRevision,
                long contentEpoch,
                long total,
                long ready) {
            try {
                if (context == null
                        || context.tenant() == null
                        || profileId == null
                        || generation == null
                        || !generation.matches("[A-Za-z0-9_-]{1,64}")
                        || configRevision < 0
                        || contentEpoch < 0
                        || total < 0
                        || total != ready
                        || approvalFile == null
                        || approvalFile.isBlank()) {
                    return DENIED;
                }
                Path manifest = Path.of(approvalFile);
                require(manifest.isAbsolute());
                manifest = manifest.normalize();
                Path root = manifest.getParent();
                JsonNode approvals =
                        checkedFile(root, manifest.getFileName().toString(), approvalHash);
                require(number(approvals, "schemaVersion") == 1);
                JsonNode entries = approvals.path("approvals");
                require(entries.isArray() && entries.size() <= 128);
                Map<String, String> expected = new LinkedHashMap<>();
                expected.put("tenantId", context.tenant().tenantId().value());
                expected.put("generation", generation);
                expected.put("profileId", profileId.value());
                JsonNode match = null;
                for (JsonNode entry : entries) {
                    if (binding(
                            entry.path("binding"),
                            expected,
                            configRevision,
                            contentEpoch,
                            total,
                            ready)) {
                        // Duplicate approvals are ambiguous even if both claim success.
                        require(match == null);
                        match = entry;
                    }
                }
                if (match == null) {
                    return DENIED;
                }
                require("PASSED".equals(text(match, "approvalStatus")));
                String evidenceHash = text(match, "evidenceSha256");
                JsonNode evidence = checkedFile(root, text(match, "evidencePath"), evidenceHash);
                require(number(evidence, "schemaVersion") == 1);
                require(
                        binding(
                                evidence.path("binding"),
                                expected,
                                configRevision,
                                contentEpoch,
                                total,
                                ready));
                String reportHash = text(evidence, "reportSha256");
                JsonNode report = checkedFile(root, text(evidence, "reportPath"), reportHash);
                require(validReport(report));
                return new Result("sha256:" + evidenceHash + ":" + reportHash, true);
            } catch (IOException | RuntimeException failure) {
                // Missing, stale, malformed or unapproved evidence never opens the switch gate.
                return DENIED;
            }
        }

        private boolean binding(
                JsonNode node,
                Map<String, String> expected,
                long revision,
                long epoch,
                long total,
                long ready) {
            if (!node.isObject() || node.size() != 7) {
                return false;
            }
            for (var field : expected.entrySet()) {
                if (!field.getValue().equals(text(node, field.getKey()))) {
                    return false;
                }
            }
            return number(node, "configRevision") == revision
                    && number(node, "contentEpoch") == epoch
                    && number(node, "total") == total
                    && number(node, "ready") == ready;
        }

        private JsonNode checkedFile(Path root, String relative, String expectedHash)
                throws IOException {
            require(expectedHash != null && expectedHash.matches("[a-f0-9]{64}"));
            Path child = Path.of(relative);
            require(!child.isAbsolute() && child.getNameCount() <= 8);
            for (Path part : child) {
                require(!part.toString().equals("..") && !part.toString().equals("."));
            }
            Path file = root.resolve(child).normalize();
            require(file.startsWith(root) && file.toRealPath().equals(file));
            require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS));
            byte[] bytes;
            try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                bytes = input.readNBytes(MAX_BYTES + 1);
            }
            require(bytes.length > 0 && bytes.length <= MAX_BYTES);
            String actual = HexFormat.of().formatHex(digest(bytes));
            require(
                    MessageDigest.isEqual(
                            actual.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                            expectedHash.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
            JsonNode node = json.readTree(bytes);
            require(node != null && node.isObject());
            return node;
        }

        private boolean validReport(JsonNode report) {
            require("PASS".equals(text(report, "status")));
            require(
                    report.path("synthetic").isBoolean()
                            && !report.path("synthetic").booleanValue());
            String profile = text(report, "profile");
            require(profile.equals("baseline100") || profile.equals("release300"));
            long fixed = number(report, "fixedTestQuestions");
            require(fixed >= (profile.equals("release300") ? 300 : 100) && fixed <= 1_000_000);
            require(number(report, "observedQuestions") == fixed);
            require(text(report, "datasetSha256").matches("[a-f0-9]{64}"));
            require(!text(report, "datasetVersion").isBlank());
            require(report.path("pending").isArray() && report.path("pending").isEmpty());
            require(report.path("failed").isArray() && report.path("failed").isEmpty());
            JsonNode metrics = report.path("metrics");
            Map<String, Double> minima =
                    Map.of(
                            "recallAt10",
                            .9,
                            "answerCorrect",
                            .9,
                            "citationResolvable",
                            1.0,
                            "citationSupport",
                            .95,
                            "correctRefusal",
                            .95,
                            "unauthorizedBlocked",
                            1.0,
                            "newVersionEffective",
                            1.0);
            for (var minimum : minima.entrySet()) {
                require(ratio(metrics.path(minimum.getKey())) >= minimum.getValue());
            }
            require(ratio(metrics.path("falseRefusal")) <= .1);
            long answerable = number(metrics.path("answerCorrect"), "denominator");
            long negative = number(metrics.path("correctRefusal"), "denominator");
            require(
                    answerable <= fixed
                            && negative == fixed - answerable
                            && negative >= (fixed * 3 + 9) / 10);
            require(number(metrics.path("recallAt10"), "denominator") == answerable);
            require(number(metrics.path("falseRefusal"), "denominator") == answerable);
            require(
                    number(metrics.path("citationResolvable"), "denominator")
                            == number(metrics.path("citationSupport"), "denominator"));
            require(number(metrics.path("unauthorizedBlocked"), "denominator") <= negative);
            require(number(metrics.path("newVersionEffective"), "denominator") <= fixed);
            require(number(metrics.path("unauthorizedDisclosures"), "denominator") == fixed);
            require(number(metrics.path("unauthorizedDisclosures"), "count") == 0);
            return true;
        }

        private double ratio(JsonNode node) {
            long numerator = number(node, "numerator");
            long denominator = number(node, "denominator");
            require(denominator > 0 && numerator <= denominator);
            require(node.path("value").isNumber());
            double value = node.path("value").doubleValue();
            require(
                    Double.isFinite(value)
                            && Math.abs(value - (double) numerator / denominator) < 1e-12);
            return value;
        }

        private String text(JsonNode node, String field) {
            require(node.path(field).isTextual());
            return node.path(field).textValue();
        }

        private long number(JsonNode node, String field) {
            JsonNode value = node.path(field);
            require(value.isIntegralNumber() && value.canConvertToLong() && value.longValue() >= 0);
            return value.longValue();
        }

        private byte[] digest(byte[] bytes) {
            try {
                return MessageDigest.getInstance("SHA-256").digest(bytes);
            } catch (java.security.NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }

        private void require(boolean accepted) {
            if (!accepted) {
                throw new IllegalArgumentException("MIGRATION_EVALUATION_EVIDENCE_INVALID");
            }
        }
    }
}
