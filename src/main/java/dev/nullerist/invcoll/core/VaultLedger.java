package dev.nullerist.invcoll.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Unified single-source-of-truth virtual collection ledger for 0.4.0-alpha.
 * - Every exact {@link VariantKey} is stored EXACTLY ONCE across overlapping category views.
 * - Checked {@code long} arithmetic up to {@link CapacityPolicy#ABSOLUTE_HARD_CAP} (1B).
 * - Deterministic quiver selector (explicit user priority first, then sorted {@code toCompactString()} fallback —
 *   NEVER depends on HashMap iteration, search query, or UI scroll).
 * - Includes pure-Java {@link QuiverLoanTracker} for transactional ammo reconciliation.
 */
public final class VaultLedger<P> {
    public static final class VaultEntry<P> {
        private final VariantKey key;
        private long count;
        private P singleStackPayload;
        private String lastCategoryHint;

        public VaultEntry(VariantKey key, long count, P singleStackPayload, String lastCategoryHint) {
            this.key = Objects.requireNonNull(key, "key");
            if (count <= 0L) throw new IllegalArgumentException("count must be > 0, got " + count);
            this.count = count;
            this.singleStackPayload = singleStackPayload;
            this.lastCategoryHint = lastCategoryHint == null ? "" : lastCategoryHint;
        }

        public VariantKey key() { return key; }
        public long count() { return count; }
        public P payload() { return singleStackPayload; }
        public String lastCategoryHint() { return lastCategoryHint; }
    }

    public static final class UnresolvedRecord<P> {
        private final String categoryId;
        private final String itemId;
        private final long count;
        private final P rawPayload;

        public UnresolvedRecord(String categoryId, String itemId, long count, P rawPayload) {
            this.categoryId = categoryId == null ? "" : categoryId;
            this.itemId = itemId == null ? "" : itemId;
            this.count = Math.max(0L, count);
            this.rawPayload = rawPayload;
        }

        public String categoryId() { return categoryId; }
        public String itemId() { return itemId; }
        public long count() { return count; }
        public P rawPayload() { return rawPayload; }
    }

    public static final class DepositResult {
        public final long accepted;
        public final long remainder;
        public final long newStoredCount;
        public final boolean blockedByVariantLimit;

        public DepositResult(long accepted, long remainder, long newStoredCount, boolean blockedByVariantLimit) {
            this.accepted = accepted;
            this.remainder = remainder;
            this.newStoredCount = newStoredCount;
            this.blockedByVariantLimit = blockedByVariantLimit;
        }
    }

    public static final class WithdrawResult<P> {
        public final long taken;
        public final long remainingInVault;
        public final P payload;

        public WithdrawResult(long taken, long remainingInVault, P payload) {
            this.taken = taken;
            this.remainingInVault = remainingInVault;
            this.payload = payload;
        }
    }

    /**
     * Pure-Java transactional loan contract: a single proxy stack of size {@code initialCount}
     * is loaned to a weapon event; reconciliation deducts ONLY {@code clamp(initial - remaining, 0, initial)}
     * once (idempotent on double-reconcile, zero deduction on cancel/weak-draw/infinity/creative).
     */
    public static final class QuiverLoan {
        public final VariantKey key;
        public final int initialCount;
        private boolean settled = false;

        public QuiverLoan(VariantKey key, int initialCount) {
            this.key = Objects.requireNonNull(key, "key");
            this.initialCount = Math.max(0, initialCount);
        }

        public <P> long reconcile(VaultLedger<P> ledger, int remainingCount) {
            if (settled || ledger == null) return 0L;
            settled = true;
            int clampedRem = Math.max(0, Math.min(initialCount, remainingCount));
            int consumed = initialCount - clampedRem;
            if (consumed <= 0) return 0L;
            return ledger.withdraw(key, (long) consumed, (long) consumed).taken;
        }

        public boolean isSettled() { return settled; }
    }

    private final LinkedHashMap<VariantKey, VaultEntry<P>> entries = new LinkedHashMap<>();
    private final HashMap<String, VariantKey> idIndex = new HashMap<>();
    private final List<UnresolvedRecord<P>> unresolved = new ArrayList<>();
    private final List<String> quiverPriority = new ArrayList<>();

    public DepositResult deposit(
            VariantKey key, P singlePayload, long amount,
            long effectiveCap, int maxTotalVariants, String categoryHint
    ) {
        if (key == null || amount <= 0L) {
            return new DepositResult(0L, Math.max(0L, amount), getCount(key), false);
        }
        long safeCap = CapacityPolicy.clamp(effectiveCap, CapacityPolicy.MIN_CAP, CapacityPolicy.ABSOLUTE_HARD_CAP);
        VaultEntry<P> existing = entries.get(key);
        if (existing == null && maxTotalVariants > 0 && entries.size() >= maxTotalVariants) {
            return new DepositResult(0L, amount, 0L, true);
        }
        long current = existing == null ? 0L : existing.count;
        if (current >= safeCap) {
            return new DepositResult(0L, amount, current, false);
        }
        long space = safeCap - current;
        long accept = Math.min(space, amount);
        long next = Math.addExact(current, accept);

        if (existing == null) {
            entries.put(key, new VaultEntry<>(key, next, singlePayload, categoryHint));
            idIndex.put(key.variantId(), key);
        } else {
            existing.count = next;
            if (existing.singleStackPayload == null && singlePayload != null) existing.singleStackPayload = singlePayload;
            if (categoryHint != null && !categoryHint.isEmpty()) existing.lastCategoryHint = categoryHint;
        }
        return new DepositResult(accept, amount - accept, next, false);
    }

    public WithdrawResult<P> withdraw(VariantKey key, long requested, long maxAllowed) {
        if (key == null || requested <= 0L || maxAllowed <= 0L) {
            return new WithdrawResult<>(0L, getCount(key), null);
        }
        VaultEntry<P> entry = entries.get(key);
        if (entry == null || entry.count <= 0L) {
            return new WithdrawResult<>(0L, 0L, null);
        }
        long take = Math.min(entry.count, Math.min(requested, maxAllowed));
        P payload = entry.singleStackPayload;
        entry.count -= take;
        long remain = entry.count;
        if (remain <= 0L) {
            entries.remove(key);
            idIndex.remove(key.variantId());
        }
        return new WithdrawResult<>(take, Math.max(0L, remain), payload);
    }

    public void restoreExact(VariantKey key, P singlePayload, long exactCount, String categoryHint) {
        if (key == null) return;
        if (exactCount <= 0L) {
            entries.remove(key);
            idIndex.remove(key.variantId());
            return;
        }
        long clamped = Math.min(CapacityPolicy.ABSOLUTE_HARD_CAP, exactCount);
        VaultEntry<P> existing = entries.get(key);
        if (existing == null) {
            entries.put(key, new VaultEntry<>(key, clamped, singlePayload, categoryHint));
            idIndex.put(key.variantId(), key);
        } else {
            existing.count = clamped;
            if (singlePayload != null) existing.singleStackPayload = singlePayload;
            if (categoryHint != null && !categoryHint.isEmpty()) existing.lastCategoryHint = categoryHint;
        }
    }

    public VariantKey findKeyByVariantId(String variantId) {
        return (variantId == null || variantId.isEmpty()) ? null : idIndex.get(variantId);
    }

    public long getCount(VariantKey key) {
        if (key == null) return 0L;
        VaultEntry<P> e = entries.get(key);
        return e == null ? 0L : e.count;
    }

    public VaultEntry<P> getEntry(VariantKey key) {
        return key == null ? null : entries.get(key);
    }

    public Collection<VaultEntry<P>> entries() {
        return Collections.unmodifiableCollection(entries.values());
    }

    public List<VariantKey> snapshotKeys() {
        return new ArrayList<>(entries.keySet());
    }

    public int totalVariants() { return entries.size(); }

    /**
     * Read-only integrity check verifying {@code entries} and {@code idIndex} remain in 1:1 bijection
     * with strictly positive item counts.
     */
    public boolean isIndexConsistent() {
        if (entries.size() != idIndex.size()) return false;
        for (Map.Entry<VariantKey, VaultEntry<P>> e : entries.entrySet()) {
            VariantKey k = e.getKey();
            VaultEntry<P> v = e.getValue();
            if (k == null || v == null || v.count <= 0L) return false;
            VariantKey indexed = idIndex.get(k.variantId());
            if (!k.equals(indexed)) return false;
        }
        return true;
    }

    public long totalItems() {
        long sum = 0L;
        for (VaultEntry<P> e : entries.values()) {
            long rem = Long.MAX_VALUE - sum;
            sum = e.count >= rem ? Long.MAX_VALUE : sum + e.count;
        }
        return sum;
    }

    public List<UnresolvedRecord<P>> unresolvedRecords() {
        return Collections.unmodifiableList(unresolved);
    }

    public void addUnresolved(UnresolvedRecord<P> record) {
        if (record != null && record.count > 0L) unresolved.add(record);
    }

    public void replaceUnresolved(List<UnresolvedRecord<P>> updated) {
        unresolved.clear();
        if (updated != null) {
            for (UnresolvedRecord<P> r : updated) {
                if (r != null && r.count > 0L) unresolved.add(r);
            }
        }
    }

    public long totalUnresolvedItems() {
        long sum = 0L;
        for (UnresolvedRecord<P> r : unresolved) {
            long rem = Long.MAX_VALUE - sum;
            sum = r.count >= rem ? Long.MAX_VALUE : sum + r.count;
        }
        return sum;
    }

    // ---- Quiver Priority Data Model (Deterministic) ----

    public List<String> quiverPriority() {
        return Collections.unmodifiableList(quiverPriority);
    }

    public int getQuiverPriorityRank(String variantId) {
        if (variantId == null || variantId.isEmpty()) return 0;
        int idx = quiverPriority.indexOf(variantId);
        return idx >= 0 ? idx + 1 : 0; // 1-based rank, 0 = unranked
    }

    public void setQuiverPriority(List<String> variantIds) {
        quiverPriority.clear();
        if (variantIds == null) return;
        Set<String> seen = new LinkedHashSet<>();
        for (String id : variantIds) {
            if (id != null && !id.trim().isEmpty() && seen.add(id.trim())) quiverPriority.add(id.trim());
        }
    }

    /**
     * Moves {@code variantId} to {@code targetIndex}. Returns {@code true} only if the list
     * order actually changed (prevents redundant syncs & user notifications).
     */
    public boolean moveQuiverPriority(String variantId, int targetIndex) {
        if (variantId == null || variantId.trim().isEmpty()) return false;
        String id = variantId.trim();
        int oldIdx = quiverPriority.indexOf(id);
        int maxIdx = oldIdx >= 0 ? Math.max(0, quiverPriority.size() - 1) : quiverPriority.size();
        int clampedTarget = Math.max(0, Math.min(maxIdx, targetIndex));
        if (oldIdx == clampedTarget) {
            return false;
        }
        if (oldIdx >= 0) {
            quiverPriority.remove(oldIdx);
        }
        int insertAt = Math.max(0, Math.min(quiverPriority.size(), clampedTarget));
        quiverPriority.add(insertAt, id);
        return true;
    }

    public boolean removeFromQuiverPriority(String variantId) {
        return variantId != null && quiverPriority.remove(variantId.trim());
    }

    public boolean clearQuiverPriority() {
        if (quiverPriority.isEmpty()) return false;
        quiverPriority.clear();
        return true;
    }

    /**
     * Deterministic selector:
     * 1. Scans explicit user {@code quiverPriority} order, skipping missing/empty/incompatible entries.
     * 2. Falls back to lexicographically smallest {@link VariantKey#toCompactString()} among compatible
     *    stored entries (NEVER depends on HashMap order, search query, or UI scroll).
     */
    public VaultEntry<P> selectFirstAvailableQuiverEntry(Predicate<VaultEntry<P>> compatibleMatcher) {
        if (compatibleMatcher == null) return null;
        for (String vid : quiverPriority) {
            VariantKey k = idIndex.get(vid);
            if (k == null) continue;
            VaultEntry<P> e = entries.get(k);
            if (e != null && e.count > 0L && compatibleMatcher.test(e)) {
                return e;
            }
        }
        VaultEntry<P> best = null;
        for (VaultEntry<P> e : entries.values()) {
            if (e == null || e.count <= 0L || !compatibleMatcher.test(e)) continue;
            if (best == null || e.key.toCompactString().compareTo(best.key.toCompactString()) < 0) {
                best = e;
            }
        }
        return best;
    }

    // ---- Overflow-Safe Stack Math ----

    public static long computeHalfWithdrawCount(long stored, int maxPhysicalStackSize, boolean intoInventory) {
        if (stored <= 0L || maxPhysicalStackSize <= 0) return 0L;
        long half = (stored / 2L) + (stored & 1L);
        return intoInventory ? half : Math.min(half, (long) maxPhysicalStackSize);
    }

    public static boolean shouldHalfWithdrawToInventory(long stored, int maxPhysicalStackSize) {
        return maxPhysicalStackSize <= 1 && stored > 1L;
    }

    public static List<Integer> splitBoundedBatch(long count, int maxPhysicalStackSize, int maxStacks) {
        List<Integer> out = new ArrayList<>();
        if (count <= 0L || maxPhysicalStackSize <= 0 || maxStacks <= 0) return out;
        long rem = count;
        for (int i = 0; i < maxStacks && rem > 0L; i++) {
            int chunk = (int) Math.min(rem, (long) maxPhysicalStackSize);
            out.add(chunk);
            rem -= chunk;
        }
        return out;
    }

    public static List<Integer> splitIntoLegalStacks(long totalCount, int maxPhysicalStackSize) {
        return splitBoundedBatch(totalCount, maxPhysicalStackSize, CapacityPolicy.MAX_EJECT_STACKS_PER_BATCH);
    }

    public void clearAll() {
        entries.clear();
        idIndex.clear();
        unresolved.clear();
        quiverPriority.clear();
    }

    public void copyFrom(VaultLedger<P> other, PayloadCopier<P> copier) {
        clearAll();
        for (VaultEntry<P> e : other.entries.values()) {
            entries.put(e.key, new VaultEntry<>(e.key, e.count, copier.copy(e.singleStackPayload), e.lastCategoryHint));
            idIndex.put(e.key.variantId(), e.key);
        }
        for (UnresolvedRecord<P> r : other.unresolved) {
            unresolved.add(new UnresolvedRecord<>(r.categoryId, r.itemId, r.count, copier.copy(r.rawPayload)));
        }
        quiverPriority.addAll(other.quiverPriority);
    }

    @FunctionalInterface
    public interface PayloadCopier<P> {
        P copy(P payload);
    }
}
