package dev.nullerist.invcoll.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Pure-Java bounded chunked S2C sync protocol + O(1) delta sync contract (NeoForge 1.21.1 Protocol nf2).
 * Enforces strict limits on:
 * - per-entry serialized NBT size ({@link #MAX_ENTRY_BYTES})
 * - per-chunk payload size ({@link #MAX_CHUNK_BYTES})
 * - total chunk count ({@link #MAX_CHUNKS})
 * - total reassembled payload size ({@link #MAX_TOTAL_BYTES})
 * - reassembly timeout ({@link #REASSEMBLY_TIMEOUT_MS})
 * - monotonic generation ID, exact metadata match, duplicate rejection, atomic snapshot & delta commit,
 *   bounded resync retry scheduling, and disconnect reset.
 */
public final class SyncChunkProtocol {
    public static final String PROTOCOL_VERSION = "nf2";
    public static final int MAX_ENTRY_BYTES = 32_768;       // 32 KiB per single item stack NBT
    public static final int MAX_CHUNK_BYTES = 24_576;       // 24 KiB per network chunk packet
    public static final int MAX_CHUNKS = 256;               // hard cap on chunk count per snapshot
    public static final int MAX_TOTAL_BYTES = 4_194_304;    // 4 MiB hard cap on reassembled payload
    public static final long REASSEMBLY_TIMEOUT_MS = 15_000L;

    public static final class Chunk {
        public final int generation;
        public final int chunkIndex;
        public final int totalChunks;
        public final int totalBytes;
        public final byte[] payload;

        public Chunk(int generation, int chunkIndex, int totalChunks, int totalBytes, byte[] payload) {
            this.generation = generation;
            this.chunkIndex = chunkIndex;
            this.totalChunks = totalChunks;
            this.totalBytes = totalBytes;
            this.payload = payload == null ? new byte[0] : payload;
        }
    }

    public static final class Delta {
        public final int baseGeneration;
        public final int newGeneration;
        public final String variantId;
        public final long newCount;
        public final String itemId;
        public final String categoryHint;
        public final byte[] stackNbtBytes;

        public Delta(
                int baseGeneration,
                int newGeneration,
                String variantId,
                long newCount,
                String itemId,
                String categoryHint,
                byte[] stackNbtBytes
        ) {
            this.baseGeneration = baseGeneration;
            this.newGeneration = newGeneration;
            this.variantId = variantId == null ? "" : variantId;
            this.newCount = Math.max(0L, newCount);
            this.itemId = itemId == null ? "" : itemId;
            this.categoryHint = categoryHint == null ? "" : categoryHint;
            this.stackNbtBytes = stackNbtBytes == null ? new byte[0] : stackNbtBytes;
        }
    }

    public enum Status {
        INCOMPLETE,
        COMPLETE,
        REJECTED_INVALID,
        REJECTED_OVERSIZE,
        REJECTED_STALE_GEN,
        REJECTED_DUPLICATE,
        REJECTED_MISMATCH
    }

    public static final class Result {
        public final Status status;
        public final byte[] assembled;
        public final String reason;
        public final int generation;

        public Result(Status status, byte[] assembled, String reason) {
            this(status, assembled, reason, 0);
        }

        public Result(Status status, byte[] assembled, String reason, int generation) {
            this.status = status;
            this.assembled = assembled;
            this.reason = reason == null ? "" : reason;
            this.generation = generation;
        }

        public boolean isComplete() {
            return status == Status.COMPLETE;
        }
    }

    private SyncChunkProtocol() {}

    public static boolean fitsWithinSyncBudget(int headerBytes, int existingEntriesBytes, int newEntryBytes) {
        long total = (long) Math.max(0, headerBytes) + Math.max(0, existingEntriesBytes) + Math.max(0, newEntryBytes);
        return total <= (MAX_TOTAL_BYTES - 2048);
    }

    public static List<Chunk> split(int generation, byte[] payload) {
        if (generation <= 0) {
            throw new IllegalArgumentException("generation must be > 0, got " + generation);
        }
        if (payload == null) {
            throw new IllegalArgumentException("payload must not be null");
        }
        if (payload.length > MAX_TOTAL_BYTES) {
            throw new IllegalArgumentException("payload length " + payload.length + " exceeds MAX_TOTAL_BYTES " + MAX_TOTAL_BYTES);
        }
        if (payload.length == 0) {
            return Collections.singletonList(new Chunk(generation, 0, 1, 0, new byte[0]));
        }
        int totalChunks = (payload.length + MAX_CHUNK_BYTES - 1) / MAX_CHUNK_BYTES;
        if (totalChunks > MAX_CHUNKS) {
            throw new IllegalArgumentException("totalChunks " + totalChunks + " exceeds MAX_CHUNKS " + MAX_CHUNKS);
        }
        List<Chunk> out = new ArrayList<>(totalChunks);
        for (int i = 0; i < totalChunks; i++) {
            int start = i * MAX_CHUNK_BYTES;
            int end = Math.min(payload.length, start + MAX_CHUNK_BYTES);
            byte[] slice = Arrays.copyOfRange(payload, start, end);
            out.add(new Chunk(generation, i, totalChunks, payload.length, slice));
        }
        return out;
    }

    public static final class Assembler {
        private int activeGeneration = 0;
        private int lastCompletedGeneration = 0;
        private int expectedChunks = 0;
        private int expectedTotalBytes = 0;
        private int receivedCount = 0;
        private int accumulatedBytes = 0;
        private long startedAtMs = 0L;
        private byte[][] parts = null;

        public synchronized void reset() {
            activeGeneration = 0;
            lastCompletedGeneration = 0;
            clearActive();
        }

        private void clearActive() {
            activeGeneration = 0;
            expectedChunks = 0;
            expectedTotalBytes = 0;
            receivedCount = 0;
            accumulatedBytes = 0;
            startedAtMs = 0L;
            parts = null;
        }

        public synchronized int getActiveGeneration() {
            return activeGeneration;
        }

        public synchronized int getLastCompletedGeneration() {
            return lastCompletedGeneration;
        }

        public synchronized boolean expireIfTimedOut(long nowMs) {
            if (activeGeneration > 0 && (nowMs - startedAtMs) > REASSEMBLY_TIMEOUT_MS) {
                clearActive();
                return true;
            }
            return false;
        }

        /**
         * Read-only delta continuity check. Call {@link #commitDeltaGeneration(int)} ONLY after
         * payload decoding, {@code variantId} verification, and ledger mutation all succeed!
         */
        public synchronized boolean canAcceptDelta(int baseGen, int newGen) {
            if (baseGen <= 0 || newGen <= baseGen || activeGeneration > 0) {
                return false;
            }
            return baseGen == lastCompletedGeneration;
        }

        /**
         * Commits a verified delta generation atomically.
         */
        public synchronized void commitDeltaGeneration(int newGen) {
            if (newGen > lastCompletedGeneration) {
                lastCompletedGeneration = newGen;
            }
        }

        /**
         * Validates and advances the completed generation for a single-entry delta.
         * Returns {@code true} only when {@code baseGen == lastCompletedGeneration && newGen > baseGen}.
         */
        public synchronized boolean acceptDeltaGeneration(int baseGen, int newGen) {
            if (!canAcceptDelta(baseGen, newGen)) {
                return false;
            }
            commitDeltaGeneration(newGen);
            return true;
        }

        /**
         * Commits a verified full snapshot generation atomically (call ONLY after staged
         * deserialization and {@code variantId} audit succeed!).
         */
        public synchronized void commitSnapshotGeneration(int completedGen) {
            if (completedGen > lastCompletedGeneration) {
                lastCompletedGeneration = completedGen;
            }
        }

        /**
         * Aborts a staged/in-flight snapshot without modifying {@code lastCompletedGeneration},
         * preserving the previously valid client mirror.
         */
        public synchronized void abortStagedSnapshot() {
            clearActive();
        }

        public synchronized Result accept(Chunk c, long nowMs) {
            Result res = acceptStaged(c, nowMs);
            if (res.status == Status.COMPLETE) {
                commitSnapshotGeneration(res.generation);
            }
            return res;
        }

        /**
         * Reassembles a chunked full snapshot WITHOUT advancing {@code lastCompletedGeneration}.
         * Callers MUST stage & verify the assembled payload first, then call either
         * {@link #commitSnapshotGeneration(int)} or {@link #abortStagedSnapshot()}.
         */
        public synchronized Result acceptStaged(Chunk c, long nowMs) {
            if (c == null) {
                return new Result(Status.REJECTED_INVALID, null, "null chunk");
            }
            if (c.generation <= 0) {
                return new Result(Status.REJECTED_INVALID, null, "invalid generation: " + c.generation);
            }
            if (c.totalChunks < 1 || c.totalChunks > MAX_CHUNKS) {
                return new Result(Status.REJECTED_OVERSIZE, null, "totalChunks out of bounds: " + c.totalChunks);
            }
            if (c.chunkIndex < 0 || c.chunkIndex >= c.totalChunks) {
                return new Result(Status.REJECTED_INVALID, null, "chunkIndex out of bounds: " + c.chunkIndex + "/" + c.totalChunks);
            }
            if (c.totalBytes < 0 || c.totalBytes > MAX_TOTAL_BYTES) {
                return new Result(Status.REJECTED_OVERSIZE, null, "totalBytes out of bounds: " + c.totalBytes);
            }
            if (c.payload == null || c.payload.length > MAX_CHUNK_BYTES) {
                return new Result(Status.REJECTED_OVERSIZE, null, "chunk payload exceeds MAX_CHUNK_BYTES");
            }

            expireIfTimedOut(nowMs);

            if (c.generation <= lastCompletedGeneration) {
                return new Result(Status.REJECTED_STALE_GEN, null, "generation already completed or older: " + c.generation);
            }
            if (activeGeneration > 0 && c.generation < activeGeneration) {
                return new Result(Status.REJECTED_STALE_GEN, null, "older than active generation " + activeGeneration);
            }

            if (activeGeneration == 0 || c.generation > activeGeneration) {
                clearActive();
                activeGeneration = c.generation;
                expectedChunks = c.totalChunks;
                expectedTotalBytes = c.totalBytes;
                startedAtMs = nowMs;
                parts = new byte[expectedChunks][];
            } else {
                if (c.totalChunks != expectedChunks || c.totalBytes != expectedTotalBytes) {
                    clearActive();
                    return new Result(Status.REJECTED_MISMATCH, null, "chunk metadata mismatch within generation " + c.generation);
                }
                if (parts[c.chunkIndex] != null) {
                    return new Result(Status.REJECTED_DUPLICATE, null, "duplicate chunk index " + c.chunkIndex);
                }
            }

            long nextAccum = (long) accumulatedBytes + c.payload.length;
            if (nextAccum > expectedTotalBytes || nextAccum > MAX_TOTAL_BYTES) {
                clearActive();
                return new Result(Status.REJECTED_OVERSIZE, null, "accumulated bytes exceed declared totalBytes");
            }

            parts[c.chunkIndex] = Arrays.copyOf(c.payload, c.payload.length);
            accumulatedBytes = (int) nextAccum;
            receivedCount++;

            if (receivedCount < expectedChunks) {
                return new Result(Status.INCOMPLETE, null, "");
            }

            if (accumulatedBytes != expectedTotalBytes) {
                clearActive();
                return new Result(Status.REJECTED_MISMATCH, null, "assembled length mismatch");
            }
            byte[] full = new byte[expectedTotalBytes];
            int pos = 0;
            for (int i = 0; i < expectedChunks; i++) {
                byte[] part = parts[i];
                if (part == null) {
                    clearActive();
                    return new Result(Status.REJECTED_MISMATCH, null, "missing chunk " + i);
                }
                System.arraycopy(part, 0, full, pos, part.length);
                pos += part.length;
            }
            int completedGen = activeGeneration;
            clearActive();
            return new Result(Status.COMPLETE, full, "", completedGen);
        }
    }

    /**
     * Pure-Java bounded retry controller for client-initiated full snapshot resyncs.
     * {@link #MIN_RETRY_INTERVAL_MS} is strictly greater than server {@link VaultRateLimiter#SYNC_COOLDOWN_MS}
     * (1000 ms) so a retry is never silently swallowed by the server cooldown.
     */
    public static final class ResyncScheduler {
        public static final long MIN_RETRY_INTERVAL_MS = 1100L;
        public static final int MAX_CONSECUTIVE_RETRIES = 5;

        private boolean pending = false;
        private long lastRequestMs = Long.MIN_VALUE / 2;
        private int consecutiveRetries = 0;
        private String lastReason = "";

        public synchronized void markNeeded(String reason) {
            this.pending = true;
            this.lastReason = reason == null ? "" : reason;
        }

        public synchronized void markRequestSentNow(long nowMs) {
            this.lastRequestMs = nowMs;
        }

        public synchronized boolean shouldSendRequest(long nowMs) {
            if (!pending) return false;
            if (consecutiveRetries >= MAX_CONSECUTIVE_RETRIES) return false;
            if (nowMs - lastRequestMs < MIN_RETRY_INTERVAL_MS) return false;
            lastRequestMs = nowMs;
            consecutiveRetries++;
            return true;
        }

        public synchronized void onFullSyncCompleted() {
            pending = false;
            consecutiveRetries = 0;
            lastReason = "";
        }

        public synchronized void reset() {
            pending = false;
            lastRequestMs = Long.MIN_VALUE / 2;
            consecutiveRetries = 0;
            lastReason = "";
        }

        public synchronized boolean isPending() { return pending; }
        public synchronized int getConsecutiveRetries() { return consecutiveRetries; }
        public synchronized String getLastReason() { return lastReason; }
    }
}
