package com.zhuxing.cskb.platform.infrastructure.id;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

/** Same-filesystem exclusion plus a durable time fence against rapid process restarts. */
public final class NodeLease implements AutoCloseable {
    private final FileChannel channel;
    private final FileLock lock;
    private final long startupFence;
    private long reservedThrough;

    public NodeLease(Path directory, int node) {
        if (node < 0 || node > 1023) throw new IllegalArgumentException("INVALID_NODE_ID");
        FileChannel opened = null;
        try {
            Files.createDirectories(directory);
            Path path = directory.resolve("node-" + node + ".lock");
            opened =
                    FileChannel.open(
                            path,
                            StandardOpenOption.CREATE,
                            StandardOpenOption.READ,
                            StandardOpenOption.WRITE);
            FileLock acquired = opened.tryLock();
            if (acquired == null) throw new IllegalStateException("ID_NODE_ALREADY_IN_USE");
            long last = -1;
            if (opened.size() > 0) {
                var buffer = ByteBuffer.allocate(4096);
                var line = new StringBuilder();
                // Windows mandatory locks require reading through this same locked channel.
                while (opened.read(buffer) > 0) {
                    buffer.flip();
                    while (buffer.hasRemaining()) {
                        char ch = (char) buffer.get();
                        if (ch == '\n') {
                            String[] parts = line.toString().split(":", -1);
                            if (parts.length != 2 || !parts[1].equals(checksum(parts[0])))
                                throw new IllegalStateException("ID_NODE_FENCE_INVALID");
                            long value = Long.parseLong(parts[0]);
                            if (value <= last)
                                throw new IllegalStateException("ID_NODE_FENCE_INVALID");
                            last = value;
                            line.setLength(0);
                        } else {
                            if (line.length() >= 64 || ch > 127)
                                throw new IllegalStateException("ID_NODE_FENCE_INVALID");
                            line.append(ch);
                        }
                    }
                    buffer.clear();
                }
                if (!line.isEmpty()) throw new IllegalStateException("ID_NODE_FENCE_INVALID");
            }
            this.startupFence = last;
            this.reservedThrough = startupFence;
            this.channel = opened;
            this.lock = acquired;
        } catch (IOException | OverlappingFileLockException | NumberFormatException e) {
            if (opened != null)
                try {
                    opened.close();
                } catch (IOException ignored) {
                }
            throw new IllegalStateException("ID_NODE_LEASE_UNAVAILABLE");
        } catch (RuntimeException e) {
            if (opened != null)
                try {
                    opened.close();
                } catch (IOException ignored) {
                }
            throw e;
        }
    }

    public synchronized void reserve(long wallClockMillis) {
        if (!lock.isValid()) throw new IllegalStateException("ID_NODE_LEASE_LOST");
        if (wallClockMillis <= startupFence)
            throw new IllegalStateException("ID_NODE_CLOCK_NOT_ADVANCED");
        if (wallClockMillis > reservedThrough) {
            try {
                long next = Math.addExact(wallClockMillis, 1000);
                String value = Long.toString(next);
                byte[] bytes =
                        (value + ":" + checksum(value) + "\n").getBytes(StandardCharsets.US_ASCII);
                channel.position(channel.size());
                var data = ByteBuffer.wrap(bytes);
                while (data.hasRemaining()) channel.write(data);
                channel.force(true);
                reservedThrough = next;
            } catch (IOException | ArithmeticException e) {
                throw new IllegalStateException("ID_NODE_FENCE_WRITE_FAILED");
            }
        }
    }

    private static String checksum(String value) {
        var crc = new java.util.zip.CRC32();
        crc.update(value.getBytes(StandardCharsets.US_ASCII));
        return Long.toHexString(crc.getValue());
    }

    @Override
    public synchronized void close() {
        try {
            lock.release();
            channel.close();
        } catch (IOException e) {
            throw new IllegalStateException("ID_NODE_LEASE_CLOSE_FAILED");
        }
    }
}
