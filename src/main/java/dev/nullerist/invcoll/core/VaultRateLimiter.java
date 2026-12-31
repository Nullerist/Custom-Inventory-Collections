package dev.nullerist.invcoll.core;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure-Java per-player packet rate limiter.
 * - Full-snapshot REQUEST_SYNC cooldown: 1000 ms.
 * - Mutating action token bucket: burst 40 (allows a fast 36-slot Shift+Drag sweep),
 *   sustained refill 40 actions/sec, blocks abusive packet floods.
 */
public final class VaultRateLimiter {
    public static final long SYNC_COOLDOWN_MS = 1000L;
    public static final long DEPOSIT_ALL_COOLDOWN_MS = 500L;
    public static final double ACTION_CAPACITY = 40.0;
    public static final double ACTION_REFILL_PER_SEC = 40.0;

    private static final class Bucket {
        double tokens = ACTION_CAPACITY;
        long lastRefillMs;
        long lastSyncMs = Long.MIN_VALUE / 2;
        long lastDepositAllMs = Long.MIN_VALUE / 2;

        Bucket(long nowMs) {
            this.lastRefillMs = nowMs;
        }
    }

    private final Map<UUID, Bucket> buckets = new ConcurrentHashMap<>();

    public boolean allowDepositAll(UUID playerId, long nowMs) {
        if (playerId == null) return false;
        Bucket b = buckets.computeIfAbsent(playerId, id -> new Bucket(nowMs));
        synchronized (b) {
            if (nowMs - b.lastDepositAllMs < DEPOSIT_ALL_COOLDOWN_MS) {
                return false;
            }
            b.lastDepositAllMs = nowMs;
            return true;
        }
    }

    public boolean allowSync(UUID playerId, long nowMs) {
        if (playerId == null) return false;
        Bucket b = buckets.computeIfAbsent(playerId, id -> new Bucket(nowMs));
        synchronized (b) {
            if (nowMs - b.lastSyncMs < SYNC_COOLDOWN_MS) {
                return false;
            }
            b.lastSyncMs = nowMs;
            return true;
        }
    }

    public boolean allowAction(UUID playerId, long nowMs) {
        if (playerId == null) return false;
        Bucket b = buckets.computeIfAbsent(playerId, id -> new Bucket(nowMs));
        synchronized (b) {
            long elapsedMs = Math.max(0L, nowMs - b.lastRefillMs);
            if (elapsedMs > 0) {
                double added = (elapsedMs / 1000.0) * ACTION_REFILL_PER_SEC;
                b.tokens = Math.min(ACTION_CAPACITY, b.tokens + added);
                b.lastRefillMs = nowMs;
            }
            if (b.tokens >= 1.0) {
                b.tokens -= 1.0;
                return true;
            }
            return false;
        }
    }

    public void remove(UUID playerId) {
        if (playerId != null) {
            buckets.remove(playerId);
        }
    }

    public int trackedPlayerCount() {
        return buckets.size();
    }
}
