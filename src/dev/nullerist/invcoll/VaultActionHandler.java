package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.CountFormatter;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import dev.nullerist.invcoll.core.VaultRateLimiter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Strictly server-authoritative transaction handler for Custom Inventory Collections 0.4.1-alpha.
 * - Uses canonical serialized-tag keying ({@link CollectionCatalog#keyOfSerializedTag}) so deposit,
 *   reload, snapshot, and delta keys are mathematically identical.
 * - Enforces strictest overlapping-category capacity via {@link CapacityPolicy#resolveEffectiveCap}.
 * - Self-heals stale client variantId lookups with bounded diagnostics and rate-limited resync.
 */
public final class VaultActionHandler {
    private static final Logger LOGGER = LogManager.getLogger("InventoryCollections");
    private static final int INV_SLOT_MIN = 9;
    private static final int INV_SLOT_MAX = 44;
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
        QUICK_DEPOSIT_SLOT(4);

        public final int code;
        Action(int code) { this.code = code; }

        public static Action byCode(int code) {
            for (Action a : values()) {
                if (a.code == code) return a;
            }
            return null;
        }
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
            player.f_36095_.m_38946_();
            return;
        }

        if (player.f_36096_ != player.f_36095_ || pkt.containerId != player.f_36095_.f_38840_) {
            recordReject(player, "menu_mismatch:" + action.name());
            return;
        }

        player.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
            List<CategoryDefinition> effectiveCats = vault.resolveEffectiveCategories(InventoryCollectionsServerConfig.buildServerPresets());
            CategoryDefinition activeCat = resolveCategory(pkt.categoryId, effectiveCats);
            if (activeCat == null) {
                recordReject(player, "cat_missing:" + pkt.categoryId);
                return;
            }

            VaultLedger<CompoundTag> ledger = vault.getLedger();
            CapacityPolicy policy = InventoryCollectionsServerConfig.buildCapacityPolicy();
            VariantKey mutatedKey = null;

            switch (action) {
                case DEPOSIT_CARRIED:
                    mutatedKey = depositFromCarried(player, vault, ledger, effectiveCats, activeCat, policy, pkt.flag);
                    break;
                case WITHDRAW_TO_CARRIED: {
                    VariantKey key = ledger.findKeyByVariantId(pkt.variantId);
                    if (key == null) {
                        handleMissingVariant(player, ledger, pkt.variantId, now);
                        return;
                    }
                    mutatedKey = withdrawToCarried(player, ledger, key, pkt.flag);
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
                    mutatedKey = quickDepositFromSlot(player, vault, ledger, effectiveCats, activeCat, policy, pkt.slotIndex);
                    break;
                default:
                    break;
            }

            if (mutatedKey != null) {
                player.f_36095_.m_38946_();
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

    private static VariantKey depositFromCarried(
            ServerPlayer player,
            VaultCapability.PlayerVault vault,
            VaultLedger<CompoundTag> ledger,
            List<CategoryDefinition> effectiveCats,
            CategoryDefinition activeCat,
            CapacityPolicy policy,
            boolean singleOnly
    ) {
        ItemStack carried = player.f_36095_.m_142621_();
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
            player.f_36095_.m_142503_(ItemStack.f_41583_);
        }
        if (res.remainder > 0L && !singleOnly) {
            player.m_5661_(Component.m_237110_("msg.inventorycollections.vault_capped_partial",
                    CountFormatter.formatExact(cap), CountFormatter.formatExact(res.remainder)), true);
        }
        return key;
    }

    private static VariantKey withdrawToCarried(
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

        ItemStack carried = player.f_36095_.m_142621_();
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
                player.f_36095_.m_142503_(out);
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
            VaultCapability.PlayerVault vault,
            VaultLedger<CompoundTag> ledger,
            List<CategoryDefinition> effectiveCats,
            CategoryDefinition activeCat,
            CapacityPolicy policy,
            int slotIndex
    ) {
        if (slotIndex < INV_SLOT_MIN || slotIndex > INV_SLOT_MAX) return null;
        Slot slot = player.f_36095_.m_38853_(slotIndex);
        if (slot == null || !slot.m_6657_()) return null;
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
