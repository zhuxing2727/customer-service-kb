package com.zhuxing.cskb.conversation;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.conversation.domain.model.ConversationModels.*;
import com.zhuxing.cskb.conversation.domain.model.TurnStatus;
import com.zhuxing.cskb.conversation.domain.policy.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class EvidencePolicyTest {
    private static ResourceId id(String s) {
        return new ResourceId(s);
    }

    private Source source(String chunk, int start, int end) {
        String text = "Trusted body";
        return new Source(
                id("1"),
                id("2"),
                id("3"),
                id("4"),
                id(chunk),
                id("6"),
                "g1",
                EvidencePolicy.hash(text),
                1,
                text,
                "Heading",
                new Location(null, null, "Section", start, end),
                20,
                "AVAILABLE");
    }

    @Test
    void overlapsAndDuplicatesDoNotConsumeEvidenceSlots() {
        var source = source("5", 0, 10);
        var selected =
                EvidencePolicy.select(
                        List.of(
                                source,
                                source,
                                source("7", 5, 15),
                                source("8", 20, 30),
                                source("9", 40, 50),
                                source("10", 60, 70)));
        assertEquals(
                List.of("5", "8", "9"), selected.stream().map(s -> s.chunkId().value()).toList());
    }

    @Test
    void outOfRangeOrMissingFinalCitationsFail() {
        assertThrows(BusinessException.class, () -> EvidencePolicy.citations("fact [2]", 1, true));
        assertThrows(BusinessException.class, () -> EvidencePolicy.citations("fact", 1, true));
        assertEquals(Set.of(1), EvidencePolicy.citations("fact [1]", 1, true));
    }

    @Test
    void terminalTurnsCannotResumeGeneration() {
        for (var state :
                List.of(TurnStatus.COMPLETED, TurnStatus.CANCELLED, TurnStatus.INTERRUPTED))
            assertThrows(
                    BusinessException.class,
                    () -> TurnPolicy.requireTransition(state, TurnStatus.GENERATING));
    }

    @Test
    void terminalReleaseNeverReleasesAnotherTurnOrAnUnownedLease() {
        var policy = new TerminalReleasePolicy();
        assertFalse(policy.mayRelease(TurnStatus.COMPLETED, id("2"), id("1"), true));
        assertFalse(policy.mayRelease(TurnStatus.COMPLETED, id("1"), id("1"), false));
        assertFalse(policy.mayRelease(TurnStatus.GENERATING, id("1"), id("1"), true));
    }
}
