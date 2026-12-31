package dev.nullerist.invcoll.core;

import java.util.HashSet;
import java.util.Set;

/**
 * Pure-Java tracker for Shift+Left-Drag quick withdraw across collection panel grid cells.
 *
 * <p>Deduplicates strictly by stable {@code variantId} (NEVER by slot index), and guards against
 * accidentally vacuuming the next shifted item under {@code ownedOnly} mode while the cursor has
 * not moved to a new grid cell or scroll row.</p>
 */
public final class SweepWithdrawTracker {
    public static final int DEFAULT_MAX_ACTIONS_PER_GESTURE = 36;

    private final int maxActionsPerGesture;
    private final Set<String> sweptVariantIds = new HashSet<>();
    private boolean active = false;
    private int lastGridSlotIndex = -1;
    private int lastScrollRow = -1;

    public SweepWithdrawTracker() {
        this(DEFAULT_MAX_ACTIONS_PER_GESTURE);
    }

    public SweepWithdrawTracker(int maxActionsPerGesture) {
        this.maxActionsPerGesture = Math.max(1, maxActionsPerGesture);
    }

    /**
     * Begins a new Shift+Left-Drag withdraw gesture at the pressed cell.
     *
     * @return {@code true} if the gesture started and the caller should send the initial withdraw.
     */
    public boolean begin(int gridSlotIndex, int scrollRow, String variantId) {
        cancel();
        if (gridSlotIndex < 0 || variantId == null || variantId.isEmpty()) {
            return false;
        }
        this.active = true;
        this.lastGridSlotIndex = gridSlotIndex;
        this.lastScrollRow = scrollRow;
        this.sweptVariantIds.add(variantId);
        return true;
    }

    /**
     * Checks whether sweeping across {@code (gridSlotIndex, scrollRow, variantId)} should trigger
     * a quick-withdraw request.
     *
     * @return {@code true} at most once per distinct {@code variantId} per gesture, and never if
     *         the pointer stayed on the same cell/scrollRow (prevents {@code ownedOnly} list-shift
     *         vacuuming).
     */
    public boolean tryAdvance(int gridSlotIndex, int scrollRow, String variantId) {
        if (!active || gridSlotIndex < 0 || variantId == null || variantId.isEmpty()) {
            return false;
        }
        if (sweptVariantIds.size() >= maxActionsPerGesture) {
            return false;
        }
        if (gridSlotIndex == lastGridSlotIndex && scrollRow == lastScrollRow) {
            return false;
        }
        if (!sweptVariantIds.add(variantId)) {
            lastGridSlotIndex = gridSlotIndex;
            lastScrollRow = scrollRow;
            return false;
        }
        lastGridSlotIndex = gridSlotIndex;
        lastScrollRow = scrollRow;
        return true;
    }

    public void cancel() {
        active = false;
        lastGridSlotIndex = -1;
        lastScrollRow = -1;
        sweptVariantIds.clear();
    }

    public boolean isActive() {
        return active;
    }

    public int sweptCount() {
        return sweptVariantIds.size();
    }

    public boolean hasSweptVariant(String variantId) {
        return variantId != null && sweptVariantIds.contains(variantId);
    }
}
