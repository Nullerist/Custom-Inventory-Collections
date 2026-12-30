package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.ContainerSlotPolicy;
import dev.nullerist.invcoll.core.CountFormatter;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import dev.nullerist.invcoll.core.VaultRateLimiter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Strictly server-authoritative transaction handler for Custom Inventory Collections 1.0.1.
 * - Uses canonical serialized-tag keying ({@link CollectionCatalog#keyOfSerializedTag}) so deposit,
 *   reload, snapshot, and delta keys are mathematically identical.
 * - Supports safe player-inventory slots inside eligible {@link AbstractContainerMenu} containers
 *   (strictly verifying {@code slot.container == player.getInventory()} & storage slot index 0..35).
 * - Adds authoritative One-Click Deposit ({@code DEPOSIT_ALL_MATCHING}) protecting hotbar by default
 *   (explicit Shift+Click includes hotbar; armor/offhand/cursor/external containers NEVER touched).
 */
public final class VaultActionHandler {
    private static final Logger LOGGER = LogManager.getLogger("InventoryCollections");
    private static final int MAX_DIAG_LOGS_PER_SEC = 20;
    private static final VaultRateLimiter RATE_LIMITER = new VaultRateLimiter();
    private static final ConcurrentHashMap<UUID, String> LAST_REJECT_REASON = new ConcurrentHashMap<>();
    private static final AtomicLong DIAG_WINDOW_START_MS = new AtomicLong(0L);
    private static final AtomicInteger DIAG_WINDOW_COUNT = new AtomicInteger(0);

    private VaultActionHandler() {}

    public enum Action {
        REQUEST_SYNC(0),
        DEPOSIT_CARRIED(1),
        WITHDRAW_TO_CARRIED(2),
        QUICK_WITHDRAW_TO_INV(3),
        QUICK_DEPOSIT_SLOT(4),
        DEPOSIT_ALL_MATCHING(5);

        public final int code;
        Action(int code) { this.code = code; }

        public static Action byCode(int code) {
            for (Action a : values()) {
                if (a.code == code) return a;
            }
            return null;
        }
    }

    public static int countPlayerMainSlots(AbstractContainerMenu menu, net.minecraft.world.entity.player.Player player) {
        if (menu == null || player == null) return 0;
        Inventory inv = player.m_150109_();
        List<ContainerSlotPolicy.SlotDescriptor> descs = new ArrayList<>(menu.f_38839_.size());
        for (int i = 0; i < menu.f_38839_.size(); i++) {
            Slot s = menu.f_38839_.get(i);
            if (s == null) continue;
            boolean isPlayerInv = (s.f_40218_ == inv);
            int invIdx = s.getSlotIndex();
            boolean active = s.m_6659_();
            descs.add(new ContainerSlotPolicy.SlotDescriptor(s.f_40219_, isPlayerInv, invIdx, active, true, false, true));
        }
        return ContainerSlotPolicy.countUniqueActivePlayerMainSlots(descs);
    }

    public static void onPlayerLogout(ServerPlayer player) {
        if (player != null) {
            UUID pid = player.m_20148_();
            QuiverAmmoManager.onPlayerLogout(player);
            RATE_LIMITER.remove(pid);
            LAST_REJECT_REASON.remove(pid);
            VaultNetwork.onPlayerLogout(player);
        }
    }

    public static String getLastRejectReason(UUID playerId) {
        if (playerId == null) return "none";
        return LAST_REJECT_REASON.getOrDefault(playerId, "none");
    }

    public static boolean requestManualResync(ServerPlayer player) {
        if (player == null || !player.m_6084_()) return false;
        long now = System.currentTimeMillis();
        if (!RATE_LIMITER.allowSync(player.m_20148_(), now)) {
            return false;
        }
        QuiverAmmoManager.reconcile(player);
        VaultNetwork.syncToPlayer(player);
        logDiag(player, "MANUAL_RESYNC gen=" + VaultNetwork.getCurrentGeneration(player.m_20148_()));
        return true;
    }

    private static void recordReject(ServerPlayer player, String reason) {
        if (player == null) return;
        LAST_REJECT_REASON.put(player.m_20148_(), reason);
        logDiag(player, "REJECT reason=" + reason);
    }

    private static void logDiag(ServerPlayer player, String message) {
        if (!InventoryCollectionsServerConfig.isDebugSyncLogging()) return;
        long now = System.currentTimeMillis();
        long win = DIAG_WINDOW_START_MS.get();
        if (now - win >= 1000L) {
            if (DIAG_WINDOW_START_MS.compareAndSet(win, now)) {
                DIAG_WINDOW_COUNT.set(0);
            }
        }
        if (DIAG_WINDOW_COUNT.incrementAndGet() <= MAX_DIAG_LOGS_PER_SEC) {
            LOGGER.info("[DIAG] player={} {}", player == null ? "?" : player.m_6302_(), message);
        }
    }

    private static String shortId(String id) {
        if (id == null || id.isEmpty()) return "empty";
        return id.length() <= 12 ? id : id.substring(0, 12);
    }

    public static boolean allowConfigMutation(ServerPlayer player) {
        if (player == null || !player.m_6084_()) return false;
        return RATE_LIMITER.allowAction(player.m_20148_(), System.currentTimeMillis());
    }

    public static void handle(ServerPlayer player, C2SVaultActionPacket pkt) {
        if (player == null || pkt == null || !player.m_6084_() || player.m_5833_()) {
            return;
        }
        QuiverAmmoManager.reconcile(player);
        Action action = Action.byCode(pkt.actionCode);
        if (action == null) return;

        long now = System.currentTimeMillis();
        if (action == Action.REQUEST_SYNC) {
            if (RATE_LIMITER.allowSync(player.m_20148_(), now)) {
                VaultNetwork.syncToPlayer(player);
            } else {
                recordReject(player, "sync_cooldown");
            }
            return;
        }

        if (!RATE_LIMITER.allowAction(player.m_20148_(), now)) {
            recordReject(player, "rate_limited:" + action.name());
            if (player.f_36096_ != null) player.f_36096_.m_38946_();
            return;
        }

        AbstractContainerMenu activeMenu = player.f_36096_;
        if (activeMenu == null || pkt.containerId != activeMenu.f_38840_ || !activeMenu.m_6875_(player)) {
            recordReject(player, "menu_mismatch:" + action.name());
            return;
        }
        if (activeMenu != player.f_36095_ && countPlayerMainSlots(activeMenu, player) < ContainerSlotPolicy.MIN_REQUIRED_PLAYER_MAIN_SLOTS) {
            recordReject(player, "menu_ineligible:" + action.name());
            return;
        }

        player.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
            List<CategoryDefinition> effectiveCats = vault.resolveEffectiveCategories(InventoryCollectionsServerConfig.buildServerPresets());
            VaultLedger<CompoundTag> ledger = vault.getLedger();
            CapacityPolicy policy = InventoryCollectionsServerConfig.buildCapacityPolicy();

            if (action == Action.DEPOSIT_ALL_MATCHING) {
                handleDepositAllMatching(player, activeMenu, vault, ledger, effectiveCats, policy, pkt.flag, now);
                return;
            }

            CategoryDefinition activeCat = resolveCategory(pkt.categoryId, effectiveCats);
            if (activeCat == null) {
                recordReject(player, "cat_missing:" + pkt.categoryId);
                return;
            }

            VariantKey mutatedKey = null;

            switch (action) {
                case DEPOSIT_CARRIED:
                    mutatedKey = depositFromCarried(player, activeMenu, vault, ledger, effectiveCats, activeCat, policy, pkt.flag);
                    break;
                case WITHDRAW_TO_CARRIED: {
                    VariantKey key = ledger.findKeyByVariantId(pkt.variantId);
                    if (key == null) {
                        handleMissingVariant(player, ledger, pkt.variantId, now);
                        return;
                    }
                    mutatedKey = withdrawToCarried(player, activeMenu, ledger, key, pkt.flag);
                    break;
                }
                case QUICK_WITHDRAW_TO_INV: {
                    VariantKey key = ledger.findKeyByVariantId(pkt.variantId);
                    if (key == null) {
                        handleMissingVariant(player, ledger, pkt.variantId, now);
                        return;
                    }
                    mutatedKey = quickWithdrawToInventory(player, ledger, key, pkt.flag);
                    break;
                }
                case QUICK_DEPOSIT_SLOT:
                    mutatedKey = quickDepositFromSlot(player, activeMenu, vault, ledger, effectiveCats, activeCat, policy, pkt.slotIndex);
                    break;
                default:
                    break;
            }

            if (mutatedKey != null) {
                activeMenu.m_38946_();
                VaultNetwork.syncDeltaToPlayer(player, mutatedKey, ledger.getEntry(mutatedKey));
            }
        });
    }

    private static void handleMissingVariant(ServerPlayer player, VaultLedger<CompoundTag> ledger, String variantId, long now) {
        String reason = "variant_not_found:" + shortId(variantId)
                + " vars=" + ledger.totalVariants()
                + " idxOk=" + ledger.isIndexConsistent()
                + " gen=" + VaultNetwork.getCurrentGeneration(player.m_20148_());
        recordReject(player, reason);
        player.m_5661_(Component.m_237115_("msg.inventorycollections.sync_mismatch_resync"), true);
        if (RATE_LIMITER.allowSync(player.m_20148_(), now)) {
            VaultNetwork.syncToPlayer(player);
        }
    }

    private static CategoryDefinition resolveCategory(String id, List<CategoryDefinition> effectiveCats) {
        if (id == null || id.isEmpty()) return null;
        if (CategoryDefinition.RECOVERY_ID.equals(id)) {
            return CategoryDefinition.recoveryView();
        }
        for (CategoryDefinition c : effectiveCats) {
            if (c.id.equals(id) && c.enabled) {
                if (c.requiredMod.isEmpty() || CollectionCatalog.isModLoaded(c.requiredMod)) {
                    return c;
                }
                return null;
            }
        }
        return null;
    }

    private static boolean validateDepositCandidate(
            ServerPlayer player,
            VaultCapability.PlayerVault vault,
            VaultLedger<CompoundTag> ledger,
            List<CategoryDefinition> effectiveCats,
            CategoryDefinition activeCat,
            CapacityPolicy policy,
            ItemStack stack,
            VariantKey key,
            CompoundTag singleTag
    ) {
        if (activeCat.isRecoveryView()) {
            player.m_5661_(Component.m_237115_("msg.inventorycollections.recovery_withdraw_only"), true);
            return false;
        }
        if (CollectionCatalog.isDangerousContainer(stack, InventoryCollectionsServerConfig.isBlockNestedContainers())) {
            player.m_5661_(Component.m_237115_("msg.inventorycollections.container_blocked"), true);
            return false;
        }
        if (!CollectionCatalog.matchesCategory(stack, activeCat)) {
            player.m_5661_(Component.m_237115_("msg.inventorycollections.wrong_category"), true);
            return false;
        }
        int maxEntryBytes = InventoryCollectionsServerConfig.getMaxEntryNbtBytes();
        // Measure the FULL wrapped entry tag (Category + ItemId + Count + Stack), not just inner payload!
        CompoundTag fullEntryTag = VaultCapability.buildEntryTag(activeCat.id, key.itemId(), CapacityPolicy.ABSOLUTE_HARD_CAP, singleTag);
        int exactEntryBytes = VaultCapability.measureNbtBytes(fullEntryTag);
        if (exactEntryBytes > maxEntryBytes) {
            player.m_5661_(Component.m_237110_("msg.inventorycollections.nbt_too_large", maxEntryBytes / 1024), true);
            return false;
        }
        // True UNBOUNDED sync admission check (does NOT rely on already-truncated snapshot!)
        if (ledger.getEntry(key) == null) {
            int currentTrueSync = vault.measureTrueUnboundedSyncBytes(effectiveCats, policy);
            if (!SyncChunkProtocol.fitsWithinSyncBudget(currentTrueSync, 0, exactEntryBytes)) {
                player.m_5661_(Component.m_237115_("msg.inventorycollections.max_variants_reached"), true);
                return false;
            }
        }
        return true;
    }

    private static void handleDepositAllMatching(
            ServerPlayer player,
            AbstractContainerMenu activeMenu,
            VaultCapability.PlayerVault vault,
            VaultLedger<CompoundTag> ledger,
            List<CategoryDefinition> effectiveCats,
            CapacityPolicy policy,
            boolean includeHotbar,
            long now
    ) {
        if (!RATE_LIMITER.allowDepositAll(player.m_20148_(), now)) {
            recordReject(player, "deposit_all_cooldown");
            player.m_5661_(Component.m_237115_("msg.inventorycollections.deposit_all_cooldown"), true);
            return;
        }
        List<CategoryDefinition> depositCats = new ArrayList<>();
        for (CategoryDefinition c : effectiveCats) {
            if (c != null && c.enabled && !c.isRecoveryView()
                    && (c.requiredMod.isEmpty() || CollectionCatalog.isModLoaded(c.requiredMod))) {
                depositCats.add(c);
            }
        }
        if (depositCats.isEmpty()) {
            player.m_5661_(Component.m_237115_("msg.inventorycollections.deposit_all_none"), true);
            return;
        }

        boolean blockNested = InventoryCollectionsServerConfig.isBlockNestedContainers();
        int maxEntryBytes = InventoryCollectionsServerConfig.getMaxEntryNbtBytes();
        int maxVars = InventoryCollectionsServerConfig.getMaxTotalVariants();
        boolean allowCapOverride = InventoryCollectionsServerConfig.isAllowPlayerCapacityOverride();
        int runningSyncBytes = vault.measureTrueUnboundedSyncBytes(effectiveCats, policy);

        Inventory inv = player.m_150109_();
        long depositedTotal = 0L;
        long leftoverTotal = 0L;
        int matchedSlots = 0;
        int blockedSlots = 0;
        Set<VariantKey> mutatedKeys = new LinkedHashSet<>();

        // Deterministic scan strictly over authoritative activeMenu slots:
        // - Verifies slot.container == player.getInventory(), unique invSlotIndex mapping, isActive(), mayPickup(player),
        //   and exact stack consistency against inv.items[invIdx].
        // - Main backpack (9..35) first, then hotbar (0..8) ONLY when Shift+Clicked.
        // - Armor (36..39), offhand (40), cursor carried stack, duplicate/locked/inactive, and external container slots are NEVER touched!
        List<ContainerSlotPolicy.SlotDescriptor> slotDescs = new ArrayList<>(activeMenu.f_38839_.size());
        Map<Integer, Slot> menuSlotsByMenuIdx = new HashMap<>(activeMenu.f_38839_.size() * 2);
        for (int i = 0; i < activeMenu.f_38839_.size(); i++) {
            Slot s = activeMenu.f_38839_.get(i);
            if (s == null) continue;
            menuSlotsByMenuIdx.put(s.f_40219_, s);
            boolean isPlayerInv = (s.f_40218_ == inv);
            int invIdx = s.getSlotIndex();
            boolean active = s.m_6659_();
            boolean mayPickup = active && s.m_8010_(player);
            boolean hasItem = s.m_6657_();
            boolean stackConsistent = false;
            if (isPlayerInv && ContainerSlotPolicy.isPlayerStorageIndex(invIdx) && invIdx >= 0 && invIdx < inv.f_35974_.size()) {
                ItemStack slotStack = s.m_7993_();
                ItemStack invStack = inv.f_35974_.get(invIdx);
                if (slotStack == invStack) {
                    stackConsistent = true;
                } else if (slotStack != null && invStack != null && !slotStack.m_41619_() && !invStack.m_41619_()
                        && slotStack.m_41613_() == invStack.m_41613_()
                        && CollectionCatalog.isExactSameVariant(slotStack, invStack)) {
                    stackConsistent = true;
                }
            }
            slotDescs.add(new ContainerSlotPolicy.SlotDescriptor(
                    s.f_40219_, isPlayerInv, invIdx, active, mayPickup, hasItem, stackConsistent));
        }

        ContainerSlotPolicy.DepositSlotResolution resolution =
                ContainerSlotPolicy.resolveAuthoritativeDepositSlots(slotDescs, includeHotbar);

        for (ContainerSlotPolicy.SlotDescriptor desc : resolution.eligibleOrdered) {
            Slot slot = menuSlotsByMenuIdx.get(desc.menuSlotIndex);
            if (slot == null || slot.f_40218_ != inv
                    || !ContainerSlotPolicy.isAllowedForOneClickDeposit(slot.getSlotIndex(), includeHotbar)
                    || !slot.m_6659_() || !slot.m_8010_(player) || !slot.m_6657_()) {
                continue;
            }
            ItemStack stack = slot.m_7993_();
            if (stack == null || stack.m_41619_()) continue;
            List<CategoryDefinition> matching = CollectionCatalog.findMatchingCategories(stack, depositCats);
            if (matching.isEmpty()) continue;
            matchedSlots++;

            if (CollectionCatalog.isDangerousContainer(stack, blockNested)) {
                blockedSlots++;
                leftoverTotal += stack.m_41613_();
                continue;
            }
            CategoryDefinition primaryCat = ContainerSlotPolicy.resolveDeterministicDepositCategory(matching);
            if (primaryCat == null) {
                blockedSlots++;
                leftoverTotal += stack.m_41613_();
                continue;
            }

            CompoundTag singleTag = CollectionCatalog.serializeSingleStack(stack);
            VariantKey key = CollectionCatalog.keyOfSerializedTag(singleTag);
            if (key == null) {
                blockedSlots++;
                leftoverTotal += stack.m_41613_();
                continue;
            }

            CompoundTag fullEntryTag = VaultCapability.buildEntryTag(primaryCat.id, key.itemId(), CapacityPolicy.ABSOLUTE_HARD_CAP, singleTag);
            int exactEntryBytes = VaultCapability.measureNbtBytes(fullEntryTag);
            if (exactEntryBytes > maxEntryBytes) {
                blockedSlots++;
                leftoverTotal += stack.m_41613_();
                continue;
            }
            boolean isNewVariant = (ledger.getEntry(key) == null);
            if (isNewVariant && !SyncChunkProtocol.fitsWithinSyncBudget(runningSyncBytes, 0, exactEntryBytes)) {
                blockedSlots++;
                leftoverTotal += stack.m_41613_();
                continue;
            }

            long cap = policy.resolveEffectiveCap(matching, key, vault.getPlayerVariantCaps(), allowCapOverride);
            VaultLedger.DepositResult res = ledger.deposit(key, singleTag, (long) stack.m_41613_(), cap, maxVars, primaryCat.id);
            if (res.accepted > 0L) {
                int take = (int) Math.min(res.accepted, (long) stack.m_41613_());
                stack.m_41774_(take);
                if (stack.m_41619_()) {
                    slot.m_5852_(ItemStack.f_41583_);
                }
                slot.m_6654_();
                depositedTotal += take;
                leftoverTotal += Math.max(0L, res.remainder);
                mutatedKeys.add(key);
                if (isNewVariant) runningSyncBytes += exactEntryBytes;
            } else {
                blockedSlots++;
                leftoverTotal += stack.m_41613_();
            }
        }

        if (mutatedKeys.isEmpty()) {
            String msgKey = matchedSlots == 0
                    ? "msg.inventorycollections.deposit_all_none"
                    : "msg.inventorycollections.deposit_all_full_or_blocked";
            player.m_5661_(Component.m_237115_(msgKey), true);
            return;
        }

        inv.m_6596_();
        activeMenu.m_38946_();
        if (mutatedKeys.size() == 1) {
            VariantKey onlyKey = mutatedKeys.iterator().next();
            VaultNetwork.syncDeltaToPlayer(player, onlyKey, ledger.getEntry(onlyKey));
        } else {
            VaultNetwork.syncToPlayer(player);
        }

        final long fDep = depositedTotal;
        final long fLeft = leftoverTotal;
        final int fKinds = mutatedKeys.size();
        if (fLeft > 0L || blockedSlots > 0) {
            player.m_5661_(Component.m_237110_("msg.inventorycollections.deposit_all_partial",
                    CountFormatter.formatExact(fDep), fKinds, CountFormatter.formatExact(fLeft)), true);
        } else {
            player.m_5661_(Component.m_237110_("msg.inventorycollections.deposit_all_done",
                    CountFormatter.formatExact(fDep), fKinds), true);
        }
        logDiag(player, "DEPOSIT_ALL includeHotbar=" + includeHotbar + " dep=" + fDep + " kinds=" + fKinds + " left=" + fLeft
                + " skipDup=" + resolution.skippedDuplicateIndices
                + " skipLocked=" + resolution.skippedInactiveOrLocked
                + " skipIncons=" + resolution.skippedInconsistent);
    }

    private static VariantKey depositFromCarried(
            ServerPlayer player,
            AbstractContainerMenu activeMenu,
            VaultCapability.PlayerVault vault,
            VaultLedger<CompoundTag> ledger,
            List<CategoryDefinition> effectiveCats,
            CategoryDefinition activeCat,
            CapacityPolicy policy,
            boolean singleOnly
    ) {
        ItemStack carried = activeMenu.m_142621_();
        if (carried.m_41619_()) return null;
        CompoundTag singleTag = CollectionCatalog.serializeSingleStack(carried);
        VariantKey key = CollectionCatalog.keyOfSerializedTag(singleTag);
        if (key == null) return null;
        if (!validateDepositCandidate(player, vault, ledger, effectiveCats, activeCat, policy, carried, key, singleTag)) {
            return null;
        }

        // Strictest cap across ALL matching active categories (cannot bypass lower cap via overlapping category!)
        List<CategoryDefinition> matching = CollectionCatalog.findMatchingCategories(carried, effectiveCats);
        long cap = policy.resolveEffectiveCap(matching, key, vault.getPlayerVariantCaps(),
                InventoryCollectionsServerConfig.isAllowPlayerCapacityOverride());

        long want = singleOnly ? 1L : (long) carried.m_41613_();
        int maxVars = InventoryCollectionsServerConfig.getMaxTotalVariants();
        VaultLedger.DepositResult res = ledger.deposit(key, singleTag, want, cap, maxVars, activeCat.id);
        if (res.blockedByVariantLimit) {
            player.m_5661_(Component.m_237115_("msg.inventorycollections.max_variants_reached"), true);
            return null;
        }
        if (res.accepted <= 0L) {
            player.m_5661_(Component.m_237110_("msg.inventorycollections.vault_full", CountFormatter.formatExact(cap)), true);
            return null;
        }
        int take = (int) Math.min(res.accepted, (long) carried.m_41613_());
        carried.m_41774_(take);
        if (carried.m_41619_()) {
            activeMenu.m_142503_(ItemStack.f_41583_);
        }
        if (res.remainder > 0L && !singleOnly) {
            player.m_5661_(Component.m_237110_("msg.inventorycollections.vault_capped_partial",
                    CountFormatter.formatExact(cap), CountFormatter.formatExact(res.remainder)), true);
        }
        return key;
    }

    private static VariantKey withdrawToCarried(
            ServerPlayer player,
            AbstractContainerMenu activeMenu,
            VaultLedger<CompoundTag> ledger,
            VariantKey key,
            boolean half
    ) {
        if (key == null) return null;
        VaultLedger.VaultEntry<CompoundTag> entry = ledger.getEntry(key);
        if (entry == null || entry.count() <= 0L || entry.payload() == null) return null;

        ItemStack template = CollectionCatalog.deserializeSingleStack(entry.payload());
        if (template.m_41619_()) return null;
        int maxStack = Math.max(1, template.m_41741_());

        ItemStack carried = activeMenu.m_142621_();
        int cursorRoom;
        if (carried.m_41619_()) {
            cursorRoom = maxStack;
        } else {
            if (!CollectionCatalog.isExactSameVariant(carried, template)) return null;
            cursorRoom = Math.max(0, Math.min(maxStack, carried.m_41741_()) - carried.m_41613_());
            if (cursorRoom <= 0) return null;
        }

        long desired = half
                ? VaultLedger.computeHalfWithdrawCount(entry.count(), maxStack, false)
                : Math.min(entry.count(), (long) maxStack);
        long prevCount = entry.count();
        CompoundTag prevPayload = entry.payload().m_6426_();
        String prevHint = entry.lastCategoryHint();
        VaultLedger.WithdrawResult<CompoundTag> res = ledger.withdraw(key, desired, (long) cursorRoom);
        if (res.taken <= 0L) return null;

        try {
            int takenInt = (int) Math.min(res.taken, (long) cursorRoom);
            if (carried.m_41619_()) {
                ItemStack out = CollectionCatalog.deserializeSingleStack(res.payload);
                out.m_41764_(takenInt);
                activeMenu.m_142503_(out);
            } else {
                carried.m_41769_(takenInt);
            }
        } catch (Throwable t) {
            ledger.restoreExact(key, prevPayload, prevCount, prevHint);
            return null;
        }
        return key;
    }

    private static VariantKey quickWithdrawToInventory(
            ServerPlayer player,
            VaultLedger<CompoundTag> ledger,
            VariantKey key,
            boolean half
    ) {
        if (key == null) return null;
        VaultLedger.VaultEntry<CompoundTag> entry = ledger.getEntry(key);
        if (entry == null || entry.count() <= 0L || entry.payload() == null) return null;

        ItemStack template = CollectionCatalog.deserializeSingleStack(entry.payload());
        if (template.m_41619_()) return null;
        int maxStack = Math.max(1, template.m_41741_());
        long hardInvBound = 36L * (long) maxStack;
        long desired = half
                ? Math.min(hardInvBound, VaultLedger.computeHalfWithdrawCount(entry.count(), maxStack, true))
                : Math.min(entry.count(), hardInvBound);

        int inserted = insertLegallyIntoMainInventory(player.m_150109_(), template, desired, maxStack);
        if (inserted <= 0) {
            player.m_5661_(Component.m_237115_("msg.inventorycollections.inv_full"), true);
            return null;
        }
        ledger.withdraw(key, (long) inserted, (long) inserted);
        if (inserted < desired) {
            player.m_5661_(Component.m_237110_("msg.inventorycollections.inv_partial",
                    CountFormatter.formatExact(inserted), CountFormatter.formatExact(desired - inserted)), true);
        }
        return key;
    }

    private static VariantKey quickDepositFromSlot(
            ServerPlayer player,
            AbstractContainerMenu activeMenu,
            VaultCapability.PlayerVault vault,
            VaultLedger<CompoundTag> ledger,
            List<CategoryDefinition> effectiveCats,
            CategoryDefinition activeCat,
            CapacityPolicy policy,
            int slotIndex
    ) {
        if (slotIndex < 0 || slotIndex >= activeMenu.f_38839_.size()) return null;
        Slot slot = activeMenu.m_38853_(slotIndex);
        // STRICT authority check: slot MUST belong to the player's own Inventory (slots 0..35 only —
        // NEVER chest/furnace/crafting/result/armor/offhand slots!).
        if (slot == null || slot.f_40218_ != player.m_150109_()
                || !ContainerSlotPolicy.isPlayerStorageIndex(slot.getSlotIndex())
                || !slot.m_6659_()
                || !slot.m_8010_(player)
                || !slot.m_6657_()) {
            return null;
        }
        ItemStack stack = slot.m_7993_();
        if (stack.m_41619_()) return null;
        CompoundTag singleTag = CollectionCatalog.serializeSingleStack(stack);
        VariantKey key = CollectionCatalog.keyOfSerializedTag(singleTag);
        if (key == null) return null;
        if (!validateDepositCandidate(player, vault, ledger, effectiveCats, activeCat, policy, stack, key, singleTag)) {
            return null;
        }

        List<CategoryDefinition> matching = CollectionCatalog.findMatchingCategories(stack, effectiveCats);
        long cap = policy.resolveEffectiveCap(matching, key, vault.getPlayerVariantCaps(),
                InventoryCollectionsServerConfig.isAllowPlayerCapacityOverride());

        int maxVars = InventoryCollectionsServerConfig.getMaxTotalVariants();
        VaultLedger.DepositResult res = ledger.deposit(key, singleTag, (long) stack.m_41613_(), cap, maxVars, activeCat.id);
        if (res.blockedByVariantLimit) {
            player.m_5661_(Component.m_237115_("msg.inventorycollections.max_variants_reached"), true);
            return null;
        }
        if (res.accepted <= 0L) {
            player.m_5661_(Component.m_237110_("msg.inventorycollections.vault_full", CountFormatter.formatExact(cap)), true);
            return null;
        }
        int take = (int) Math.min(res.accepted, (long) stack.m_41613_());
        stack.m_41774_(take);
        if (stack.m_41619_()) {
            slot.m_5852_(ItemStack.f_41583_);
        }
        slot.m_6654_();
        if (res.remainder > 0L) {
            player.m_5661_(Component.m_237110_("msg.inventorycollections.vault_capped_partial",
                    CountFormatter.formatExact(cap), CountFormatter.formatExact(res.remainder)), true);
        }
        return key;
    }

    public static int insertLegallyIntoMainInventory(Inventory inv, ItemStack template, long totalCount, int maxStack) {
        if (totalCount <= 0L || maxStack <= 0) return 0;
        long cappedRequest = Math.min(totalCount, 36L * (long) maxStack);
        long remaining = cappedRequest;
        if (maxStack > 1) {
            for (int i = 0; i < inv.f_35974_.size() && remaining > 0L; i++) {
                ItemStack existing = inv.f_35974_.get(i);
                if (!existing.m_41619_() && CollectionCatalog.isExactSameVariant(existing, template)) {
                    int room = Math.max(0, Math.min(maxStack, existing.m_41741_()) - existing.m_41613_());
                    if (room > 0) {
                        int put = (int) Math.min((long) room, remaining);
                        existing.m_41769_(put);
                        remaining -= put;
                    }
                }
            }
        }
        List<Integer> chunks = VaultLedger.splitBoundedBatch(remaining, maxStack, inv.f_35974_.size());
        int chunkIdx = 0;
        for (int i = 0; i < inv.f_35974_.size() && chunkIdx < chunks.size(); i++) {
            ItemStack existing = inv.f_35974_.get(i);
            if (existing.m_41619_()) {
                int put = chunks.get(chunkIdx++);
                ItemStack st = template.m_41777_();
                st.m_41764_(put);
                inv.f_35974_.set(i, st);
                remaining -= put;
            }
        }
        return (int) (cappedRequest - remaining);
    }
}
