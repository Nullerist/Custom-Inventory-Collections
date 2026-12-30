package dev.nullerist.invcoll.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java safety rules for discriminating player inventory slots from container/armor/offhand slots,
 * validating eligible container screens, resolving authoritative menu slots, and selecting deterministic
 * deposit target categories.
 */
public final class ContainerSlotPolicy {
    public static final int HOTBAR_MIN = 0;
    public static final int HOTBAR_MAX = 8;
    public static final int MAIN_BACKPACK_MIN = 9;
    public static final int MAIN_BACKPACK_MAX = 35;
    public static final int MIN_REQUIRED_PLAYER_MAIN_SLOTS = 27;

    /**
     * Immutable snapshot of one {@code AbstractContainerMenu} slot for pure-Java authority validation.
     */
    public static final class SlotDescriptor {
        public final int menuSlotIndex;
        public final boolean isPlayerInventory;
        public final int invSlotIndex;
        public final boolean active;
        public final boolean mayPickup;
        public final boolean hasItem;
        public final boolean stackConsistent;

        public SlotDescriptor(
                int menuSlotIndex,
                boolean isPlayerInventory,
                int invSlotIndex,
                boolean active,
                boolean mayPickup,
                boolean hasItem,
                boolean stackConsistent
        ) {
            this.menuSlotIndex = menuSlotIndex;
            this.isPlayerInventory = isPlayerInventory;
            this.invSlotIndex = invSlotIndex;
            this.active = active;
            this.mayPickup = mayPickup;
            this.hasItem = hasItem;
            this.stackConsistent = stackConsistent;
        }
    }

    /**
     * Deterministic, deduplicated, authority-filtered slot set for One-Click Deposit.
     */
    public static final class DepositSlotResolution {
        public final List<SlotDescriptor> eligibleOrdered;
        public final int skippedDuplicateIndices;
        public final int skippedInactiveOrLocked;
        public final int skippedInconsistent;
        public final int skippedExternalOrOutOfRange;

        public DepositSlotResolution(
                List<SlotDescriptor> eligibleOrdered,
                int skippedDuplicateIndices,
                int skippedInactiveOrLocked,
                int skippedInconsistent,
                int skippedExternalOrOutOfRange
        ) {
            this.eligibleOrdered = Collections.unmodifiableList(eligibleOrdered);
            this.skippedDuplicateIndices = skippedDuplicateIndices;
            this.skippedInactiveOrLocked = skippedInactiveOrLocked;
            this.skippedInconsistent = skippedInconsistent;
            this.skippedExternalOrOutOfRange = skippedExternalOrOutOfRange;
        }
    }

    private ContainerSlotPolicy() {}

    /**
     * Counts UNIQUE, ACTIVE player main-backpack indices (9..35) exposed by {@code menuSlots}.
     * Any duplicate mapping to the same {@code invSlotIndex} is excluded so malformed or spoofed
     * menus cannot inflate the eligible count to pass container gating.
     */
    public static int countUniqueActivePlayerMainSlots(List<SlotDescriptor> menuSlots) {
        if (menuSlots == null || menuSlots.isEmpty()) return 0;
        Map<Integer, Integer> counts = new HashMap<>();
        for (SlotDescriptor s : menuSlots) {
            if (s != null && s.isPlayerInventory && s.active && isPlayerMainBackpackIndex(s.invSlotIndex)) {
                counts.put(s.invSlotIndex, counts.getOrDefault(s.invSlotIndex, 0) + 1);
            }
        }
        int unique = 0;
        for (int c : counts.values()) {
            if (c == 1) unique++;
        }
        return unique;
    }

    /**
     * Resolves strictly authoritative player storage slots from {@code menuSlots}:
     * <ul>
     *   <li>Rejects non-player containers and out-of-range indices (armor/offhand/external).</li>
     *   <li>Rejects ALL slots sharing a duplicate {@code invSlotIndex} (prevents double-deduction/spoofing).</li>
     *   <li>Rejects inactive ({@code !isActive}) or locked ({@code !mayPickup}) slots.</li>
     *   <li>Rejects slots whose backing stack diverges from the player's inventory slot.</li>
     *   <li>Orders main backpack (9..35) ascending first, then hotbar (0..8) ascending iff {@code includeHotbar}.</li>
     * </ul>
     */
    public static DepositSlotResolution resolveAuthoritativeDepositSlots(
            List<SlotDescriptor> menuSlots,
            boolean includeHotbar
    ) {
        if (menuSlots == null || menuSlots.isEmpty()) {
            return new DepositSlotResolution(Collections.emptyList(), 0, 0, 0, 0);
        }
        Map<Integer, Integer> invIdxCounts = new HashMap<>();
        for (SlotDescriptor s : menuSlots) {
            if (s != null && s.isPlayerInventory && isPlayerStorageIndex(s.invSlotIndex)) {
                invIdxCounts.put(s.invSlotIndex, invIdxCounts.getOrDefault(s.invSlotIndex, 0) + 1);
            }
        }

        int skippedDup = 0;
        int skippedInactiveOrLocked = 0;
        int skippedInconsistent = 0;
        int skippedExternal = 0;
        Map<Integer, SlotDescriptor> byInvIdx = new HashMap<>();

        for (SlotDescriptor s : menuSlots) {
            if (s == null) continue;
            if (!s.isPlayerInventory || !isAllowedForOneClickDeposit(s.invSlotIndex, includeHotbar)) {
                skippedExternal++;
                continue;
            }
            if (invIdxCounts.getOrDefault(s.invSlotIndex, 0) != 1) {
                skippedDup++;
                continue;
            }
            if (!s.active || !s.mayPickup) {
                skippedInactiveOrLocked++;
                continue;
            }
            if (!s.hasItem) {
                continue;
            }
            if (!s.stackConsistent) {
                skippedInconsistent++;
                continue;
            }
            byInvIdx.put(s.invSlotIndex, s);
        }

        List<SlotDescriptor> ordered = new ArrayList<>(byInvIdx.size());
        for (int i = MAIN_BACKPACK_MIN; i <= MAIN_BACKPACK_MAX; i++) {
            SlotDescriptor s = byInvIdx.get(i);
            if (s != null) ordered.add(s);
        }
        if (includeHotbar) {
            for (int i = HOTBAR_MIN; i <= HOTBAR_MAX; i++) {
                SlotDescriptor s = byInvIdx.get(i);
                if (s != null) ordered.add(s);
            }
        }
        return new DepositSlotResolution(ordered, skippedDup, skippedInactiveOrLocked, skippedInconsistent, skippedExternal);
    }

    public static boolean isPlayerHotbarIndex(int invSlotIndex) {
        return invSlotIndex >= HOTBAR_MIN && invSlotIndex <= HOTBAR_MAX;
    }

    public static boolean isPlayerMainBackpackIndex(int invSlotIndex) {
        return invSlotIndex >= MAIN_BACKPACK_MIN && invSlotIndex <= MAIN_BACKPACK_MAX;
    }

    /**
     * Returns {@code true} strictly for player storage slots (hotbar 0..8 + main backpack 9..35).
     * Excludes armor (36..39), offhand (40), crafting/result, and external container slots.
     */
    public static boolean isPlayerStorageIndex(int invSlotIndex) {
        return invSlotIndex >= HOTBAR_MIN && invSlotIndex <= MAIN_BACKPACK_MAX;
    }

    /**
     * One-Click Deposit slot policy:
     * - Default ({@code includeHotbar == false}): ONLY 27-slot main backpack (9..35).
     * - Explicit Shift+Click ({@code includeHotbar == true}): main backpack (9..35) + hotbar (0..8).
     * Armor (36..39), offhand (40), cursor carried item, and external containers are NEVER touched.
     */
    public static boolean isAllowedForOneClickDeposit(int invSlotIndex, boolean includeHotbar) {
        return includeHotbar ? isPlayerStorageIndex(invSlotIndex) : isPlayerMainBackpackIndex(invSlotIndex);
    }

    /**
     * Determines whether an {@code AbstractContainerScreen} may display the collection overlay.
     * - Always allows vanilla survival {@code InventoryScreen}.
     * - Always blocks {@code CreativeModeInventoryScreen} and Curios screens to avoid slot/layout conflicts.
     * - For other container screens (Chest, Ender Chest, Crafting Table, Furnace, compatible mod GUIs):
     *   requires {@code showInContainerScreens == true} AND at least 27 verified player main-backpack slots.
     */
    public static boolean isScreenClassEligible(
            String simpleClassName,
            String fullClassName,
            int playerMainSlotCount,
            boolean showInContainerScreens
    ) {
        if (simpleClassName == null || simpleClassName.isEmpty()) return false;
        String simpleLower = simpleClassName.toLowerCase(Locale.ROOT);
        String fullLower = fullClassName == null ? "" : fullClassName.toLowerCase(Locale.ROOT);

        if ("inventoryscreen".equals(simpleLower)
                && (fullLower.isEmpty() || fullLower.startsWith("net.minecraft.client.gui.screens.inventory."))) {
            return true;
        }
        if (simpleLower.contains("creative") || fullLower.contains("creativemodeinventoryscreen")) {
            return false;
        }
        if (simpleLower.contains("curios") || fullLower.contains("curios")) {
            return false;
        }
        return showInContainerScreens && playerMainSlotCount >= MIN_REQUIRED_PLAYER_MAIN_SLOTS;
    }

    /**
     * Deterministically selects the primary deposit target category from a list of matching categories.
     * Strictly skips disabled or Recovery views. Never duplicates storage across overlapping views.
     */
    public static CategoryDefinition resolveDeterministicDepositCategory(List<CategoryDefinition> matchingCategories) {
        if (matchingCategories == null || matchingCategories.isEmpty()) {
            return null;
        }
        for (CategoryDefinition c : matchingCategories) {
            if (c != null && c.enabled && !c.isRecoveryView()) {
                return c;
            }
        }
        return null;
    }
}
