package com.zhuxing.cskb.platform.infrastructure.id;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NodeLeaseTest {
    @TempDir Path directory;

    @Test
    void sameNodeIsExclusiveAndDifferentNodesCanCoexist() {
        try (var one = new NodeLease(directory, 1);
                var two = new NodeLease(directory, 2)) {
            assertThrows(IllegalStateException.class, () -> new NodeLease(directory, 1));
        }
        try (var again = new NodeLease(directory, 1)) {
            assertDoesNotThrow(() -> again.reserve(10000));
        }
    }

    @Test
    void restartMustPassPersistedTimeFence() {
        try (var one = new NodeLease(directory, 1)) {
            one.reserve(10000);
        }
        try (var next = new NodeLease(directory, 1)) {
            assertThrows(IllegalStateException.class, () -> next.reserve(10000));
            assertThrows(IllegalStateException.class, () -> next.reserve(11000));
            assertDoesNotThrow(() -> next.reserve(11001));
        }
    }

    @Test
    void partialJournalRejectsStartupAndReleasedLeaseCannotIssueIds() throws Exception {
        Files.writeString(directory.resolve("node-1.lock"), "11000:partial");
        assertThrows(IllegalStateException.class, () -> new NodeLease(directory, 1));
        var lease = new NodeLease(directory, 2);
        lease.close();
        assertThrows(IllegalStateException.class, () -> lease.reserve(10000));
    }
}
