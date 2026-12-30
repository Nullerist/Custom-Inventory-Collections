package dev.nullerist.invcoll.client;

import dev.nullerist.invcoll.C2SVaultActionPacket;
import dev.nullerist.invcoll.CollectionCatalog;
import dev.nullerist.invcoll.InventoryCollectionsClientConfig;
import dev.nullerist.invcoll.VaultActionHandler;
import dev.nullerist.invcoll.VaultCapability;
import dev.nullerist.invcoll.VaultNetwork;
import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.QuiverAmmoMode;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import java.util.function.Predicate;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Client-side read-only mirror of the player's unified vault, effective categories, and capacity policy.
 * Computes tooltip effective caps using the EXACT SAME strictest-overlap logic as the server!
 */
public final class ClientVaultCache {
    private static final Logger LOGGER = LogManager.getLogger("InventoryCollections");

    public static final class DisplayEntry {
        public final VariantKey key;
        public final ItemStack stack;
        public final long count;
        public final long effectiveCap;

        public DisplayEntry(VariantKey key, ItemStack stack, long count, long effectiveCap) {
            this.key = key;
            this.stack = stack;
            this.count = count;
            this.effectiveCap = effectiveCap;
        }

        public boolean isOwned() {
            return count > 0L;
        }
    }

    private static final VaultCapability.PlayerVault MIRROR = new VaultCapability.PlayerVault();
    private static final SyncChunkProtocol.Assembler ASSEMBLER = new SyncChunkProtocol.Assembler();
    private static final SyncChunkProtocol.ResyncScheduler RESYNC_SCHEDULER = new SyncChunkProtocol.ResyncScheduler();
    private static List<CategoryDefinition> syncedCategories = new ArrayList<>(CategoryDefinition.builtinPresets());
    private static long defaultCap = CapacityPolicy.DEFAULT_VARIANT_CAP;
    private static long hardCap = CapacityPolicy.ABSOLUTE_HARD_CAP;
    private static boolean allowCustomCategories = true;
    private static boolean allowCapacityOverride = true;
    private static int maxCategoriesPerPlayer = CapacityPolicy.DEFAULT_MAX_CUSTOM_CATEGORIES;
    private static QuiverAmmoMode quiverAmmoMode = QuiverAmmoMode.QUIVER_FIRST;
    private static Map<String, Long> serverCategoryCaps = new LinkedHashMap<>();
    private static Map<String, Long> serverVariantCaps = new LinkedHashMap<>();
    private static Map<String, Long> playerVariantCaps = new LinkedHashMap<>();
    private static int omittedWarningCount = 0;
    private static long omittedItemTotal = 0L;
    private static int revision = 0;

    private ClientVaultCache() {}

    public static void requestInitialSync(long nowMs) {
        RESYNC_SCHEDULER.markRequestSentNow(nowMs);
        VaultNetwork.sendToServer(new C2SVaultActionPacket(VaultActionHandler.Action.REQUEST_SYNC.code, 0, "", "", -1, false));
    }

    public static void tickPendingResync(long nowMs) {
        if (RESYNC_SCHEDULER.shouldSendRequest(nowMs)) {
            if (InventoryCollectionsClientConfig.isDebugSyncLogging()) {
                LOGGER.info("[SYNC-RESYNC-TX] retry={} reason={}",
                        RESYNC_SCHEDULER.getConsecutiveRetries(), RESYNC_SCHEDULER.getLastReason());
            }
            VaultNetwork.sendToServer(new C2SVaultActionPacket(VaultActionHandler.Action.REQUEST_SYNC.code, 0, "", "", -1, false));
        }
    }

    public static void acceptSyncChunk(SyncChunkProtocol.Chunk chunk) {
        long now = System.currentTimeMillis();
        SyncChunkProtocol.Result res = ASSEMBLER.acceptStaged(chunk, now);
        if (res.status == SyncChunkProtocol.Status.COMPLETE) {
            try {
                CompoundTag tag = VaultCapability.deserializeNbtFromBytes(res.assembled, SyncChunkProtocol.MAX_TOTAL_BYTES);
                boolean applied = applySyncAtomic(tag);
                if (!applied) {
                    ASSEMBLER.abortStagedSnapshot();
                    LOGGER.warn("Aborting snapshot gen={}: variantId mismatch detected; keeping previous valid mirror and scheduling resync.",
                            res.generation);
                    RESYNC_SCHEDULER.markNeeded("snapshot_variant_mismatch");
                    tickPendingResync(now);
                    return;
                }
                ASSEMBLER.commitSnapshotGeneration(res.generation);
                RESYNC_SCHEDULER.onFullSyncCompleted();
                if (InventoryCollectionsClientConfig.isDebugSyncLogging()) {
                    LOGGER.info("[SYNC-FULL-RX] gen={} variants={}",
                            ASSEMBLER.getLastCompletedGeneration(), MIRROR.getLedger().totalVariants());
                }
            } catch (Throwable t) {
                ASSEMBLER.abortStagedSnapshot();
                LOGGER.warn("Failed to deserialize/stage vault sync snapshot gen={}; keeping previous mirror: {}",
                        res.generation, t.getMessage());
                RESYNC_SCHEDULER.markNeeded("chunk_deserialize_error");
                tickPendingResync(now);
            }
        } else if (res.status != SyncChunkProtocol.Status.INCOMPLETE) {
            LOGGER.warn("Rejected vault sync chunk (status={}): {}", res.status, res.reason);
            if (res.status == SyncChunkProtocol.Status.REJECTED_MISMATCH
                    || res.status == SyncChunkProtocol.Status.REJECTED_OVERSIZE
                    || res.status == SyncChunkProtocol.Status.REJECTED_INVALID) {
                RESYNC_SCHEDULER.markNeeded("chunk_" + res.status.name());
                tickPendingResync(now);
            }
        }
    }

    public static void acceptSyncDelta(SyncChunkProtocol.Delta delta) {
        if (delta == null) return;
        long now = System.currentTimeMillis();
        if (!ASSEMBLER.canAcceptDelta(delta.baseGeneration, delta.newGeneration)) {
            String reason = "delta_gen_mismatch:" + delta.baseGeneration + "->" + delta.newGeneration
                    + "_local=" + ASSEMBLER.getLastCompletedGeneration();
            if (InventoryCollectionsClientConfig.isDebugSyncLogging()) {
                LOGGER.info("[SYNC-DELTA-REJECT] {}", reason);
            }
            RESYNC_SCHEDULER.markNeeded(reason);
            tickPendingResync(now);
            return;
        }
        VaultLedger<CompoundTag> ledger = MIRROR.getLedger();
        if (delta.newCount <= 0L) {
            VariantKey existing = ledger.findKeyByVariantId(delta.variantId);
            if (existing != null) ledger.restoreExact(existing, null, 0L, "");
            ASSEMBLER.commitDeltaGeneration(delta.newGeneration);
            if (InventoryCollectionsClientConfig.isDebugSyncLogging()) {
                LOGGER.info("[SYNC-DELTA-RX] gen={} vid={} count=0 (removed={})",
                        delta.newGeneration, delta.variantId, existing != null);
            }
        } else {
            try {
                CompoundTag rawTag = VaultCapability.deserializeNbtFromBytes(delta.stackNbtBytes, SyncChunkProtocol.MAX_ENTRY_BYTES);
                CompoundTag stackTag = CollectionCatalog.normalizeSingleStackTag(rawTag);
                VariantKey key = CollectionCatalog.keyOfSerializedTag(stackTag);
                ItemStack st = stackTag == null ? ItemStack.f_41583_ : CollectionCatalog.deserializeSingleStack(stackTag);
                if (key == null || st.m_41619_() || !key.variantId().equals(delta.variantId)) {
                    LOGGER.warn("Rejected vault delta due to variantId mismatch: expected={} computed={}",
                            delta.variantId, key == null ? "null" : key.variantId());
                    RESYNC_SCHEDULER.markNeeded("delta_variant_mismatch");
                    tickPendingResync(now);
                    return;
                }
                ledger.restoreExact(key, stackTag, delta.newCount, delta.categoryHint);
                ASSEMBLER.commitDeltaGeneration(delta.newGeneration);
                if (InventoryCollectionsClientConfig.isDebugSyncLogging()) {
                    LOGGER.info("[SYNC-DELTA-RX] gen={} vid={} item={} count={}",
                            delta.newGeneration, key.variantId(), key.itemId(), delta.newCount);
                }
            } catch (Throwable t) {
                LOGGER.warn("Failed to apply vault delta: {}", t.getMessage());
                RESYNC_SCHEDULER.markNeeded("delta_decode_error");
                tickPendingResync(now);
                return;
            }
        }
        revision++;
    }

    public static void resetOnDisconnect() {
        ASSEMBLER.reset();
        RESYNC_SCHEDULER.reset();
        MIRROR.getLedger().clearAll();
        syncedCategories = new ArrayList<>(CategoryDefinition.builtinPresets());
        defaultCap = CapacityPolicy.DEFAULT_VARIANT_CAP;
        hardCap = CapacityPolicy.ABSOLUTE_HARD_CAP;
        allowCustomCategories = true;
        allowCapacityOverride = true;
        maxCategoriesPerPlayer = CapacityPolicy.DEFAULT_MAX_CUSTOM_CATEGORIES;
        quiverAmmoMode = QuiverAmmoMode.QUIVER_FIRST;
        serverCategoryCaps.clear();
        serverVariantCaps.clear();
        playerVariantCaps.clear();
        omittedWarningCount = 0;
        omittedItemTotal = 0L;
        revision++;
    }

    public static void applySync(CompoundTag tag) {
        applySyncAtomic(tag);
    }

    /**
     * Stages and validates the full snapshot in an isolated {@link VaultCapability.PlayerVault}
     * before replacing {@link #MIRROR}. Returns {@code false} (leaving {@link #MIRROR} untouched)
     * if any entry declares a mismatched {@code VariantId}.
     */
    public static boolean applySyncAtomic(CompoundTag tag) {
        VaultCapability.PlayerVault staged = new VaultCapability.PlayerVault();
        int mismatches = staged.deserializeNBTWithAudit(tag);
        if (mismatches > 0) {
            return false;
        }
        MIRROR.copyFrom(staged);
        if (tag != null) {
            List<CategoryDefinition> cats = VaultCapability.PlayerVault.readEffectiveCategoriesFromSync(tag);
            if (!cats.isEmpty()) syncedCategories = cats;
            if (tag.m_128441_("DefaultCap")) defaultCap = Math.max(1L, tag.m_128454_("DefaultCap"));
            if (tag.m_128441_("HardCap")) hardCap = Math.max(1L, tag.m_128454_("HardCap"));
            if (tag.m_128441_("AllowCustom")) allowCustomCategories = tag.m_128471_("AllowCustom");
            if (tag.m_128441_("AllowCap")) allowCapacityOverride = tag.m_128471_("AllowCap");
            if (tag.m_128441_("MaxCustom")) maxCategoriesPerPlayer = tag.m_128451_("MaxCustom");
            if (tag.m_128441_("QuiverMode")) quiverAmmoMode = QuiverAmmoMode.byName(tag.m_128461_("QuiverMode"));
            readLongMap(tag, "CategoryCaps", serverCategoryCaps);
            readLongMap(tag, "ServerVariantCaps", serverVariantCaps);
            readLongMap(tag, "PlayerVariantCaps", playerVariantCaps);
            omittedWarningCount = tag.m_128451_("OmittedOversized") + tag.m_128451_("OmittedBudget");
            omittedItemTotal = tag.m_128454_("OmittedItemTotal");
        }
        revision++;
        return true;
    }

    private static void readLongMap(CompoundTag root, String key, Map<String, Long> dst) {
        dst.clear();
        if (root.m_128425_(key, 10)) {
            CompoundTag sub = root.m_128469_(key);
            for (String k : sub.m_128431_()) dst.put(k, sub.m_128454_(k));
        }
    }

    public static int getRevision() { return revision; }
    public static long getDefaultCap() { return defaultCap; }
    public static long getHardCap() { return hardCap; }
    public static boolean isAllowCustomCategories() { return allowCustomCategories; }
    public static boolean isAllowCapacityOverride() { return allowCapacityOverride; }
    public static int getMaxCategoriesPerPlayer() { return maxCategoriesPerPlayer; }
    public static QuiverAmmoMode getQuiverAmmoMode() { return quiverAmmoMode; }
    public static int getQuiverPriorityRank(String variantId) { return MIRROR.getLedger().getQuiverPriorityRank(variantId); }

    public static VaultLedger.VaultEntry<CompoundTag> findPreferredQuiverEntry(Predicate<ItemStack> weaponSupported) {
        CategoryDefinition quiverDef = null;
        for (CategoryDefinition c : getActiveCategories()) {
            if ("quiver".equals(c.id) && c.enabled) { quiverDef = c; break; }
        }
        if (quiverDef == null) return null;
        final CategoryDefinition qd = quiverDef;
        return MIRROR.getLedger().selectFirstAvailableQuiverEntry(entry -> {
            if (entry.count() <= 0L || entry.payload() == null) return false;
            ItemStack st = CollectionCatalog.deserializeSingleStack(entry.payload());
            if (st.m_41619_()) return false;
            if (!CollectionCatalog.matchesCategory(st, qd)) return false;
            return weaponSupported == null || weaponSupported.test(st);
        });
    }

    public static ItemStack findPreferredQuiverPreview(ProjectileWeaponItem weapon) {
        if (weapon == null) return ItemStack.f_41583_;
        VaultLedger.VaultEntry<CompoundTag> e = findPreferredQuiverEntry(weapon.m_6437_());
        if (e == null || e.payload() == null) return ItemStack.f_41583_;
        ItemStack copy = CollectionCatalog.deserializeSingleStack(e.payload());
        if (!copy.m_41619_()) copy.m_41764_(1);
        return copy;
    }
    public static Map<String, Long> getPlayerVariantCaps() { return Collections.unmodifiableMap(playerVariantCaps); }
    public static int getOmittedWarningCount() { return omittedWarningCount; }
    public static long getOmittedItemTotal() { return omittedItemTotal; }

    public static long resolveClientEffectiveCap(ItemStack stack, VariantKey key, List<CategoryDefinition> activeCategories) {
        CapacityPolicy policy = new CapacityPolicy(defaultCap, hardCap, serverCategoryCaps, serverVariantCaps);
        List<CategoryDefinition> matching = CollectionCatalog.findMatchingCategories(stack, activeCategories);
        return policy.resolveEffectiveCap(matching, key, playerVariantCaps, allowCapacityOverride);
    }

    public static List<CategoryDefinition> getActiveCategories() {
        List<CategoryDefinition> out = new ArrayList<>();
        for (CategoryDefinition c : syncedCategories) {
            if (c.enabled && (c.requiredMod.isEmpty() || CollectionCatalog.isModLoaded(c.requiredMod))) {
                out.add(c);
            }
        }
        return out;
    }

    public static List<CategoryDefinition> getVisibleCategories() {
        List<CategoryDefinition> active = getActiveCategories();
        if (hasUncategorizedItems(active)) {
            active.add(CategoryDefinition.recoveryView());
        }
        return active;
    }

    public static CategoryDefinition findVisibleCategory(String id) {
        if (id == null || id.isEmpty()) return null;
        for (CategoryDefinition c : getVisibleCategories()) {
            if (c.id.equals(id)) return c;
        }
        return null;
    }

    private static boolean hasUncategorizedItems(List<CategoryDefinition> active) {
        for (VaultLedger.VaultEntry<CompoundTag> e : MIRROR.getLedger().entries()) {
            if (e.count() <= 0L || e.payload() == null) continue;
            ItemStack st = CollectionCatalog.deserializeSingleStack(e.payload());
            if (!st.m_41619_() && CollectionCatalog.findMatchingCategories(st, active).isEmpty()) return true;
        }
        return false;
    }

    public static List<DisplayEntry> buildDisplayEntries(CategoryDefinition cat, String query, boolean ownedOnly) {
        List<DisplayEntry> ordered = new ArrayList<>();
        if (cat == null) return ordered;
        VaultLedger<CompoundTag> ledger = MIRROR.getLedger();
        List<CategoryDefinition> active = getActiveCategories();

        if (cat.isRecoveryView()) {
            List<DisplayEntry> rec = new ArrayList<>();
            for (VaultLedger.VaultEntry<CompoundTag> e : ledger.entries()) {
                if (e.count() <= 0L || e.payload() == null) continue;
                ItemStack st = CollectionCatalog.deserializeSingleStack(e.payload());
                if (st.m_41619_()) continue;
                if (CollectionCatalog.findMatchingCategories(st, active).isEmpty() && CollectionCatalog.matchesSearch(st, query)) {
                    long cap = resolveClientEffectiveCap(st, e.key(), active);
                    rec.add(new DisplayEntry(e.key(), st, e.count(), cap));
                }
            }
            rec.sort(Comparator.comparing(d -> d.key.toCompactString()));
            return rec;
        }

        Set<VariantKey> baseKeys = new LinkedHashSet<>();
        for (ItemStack preview : CollectionCatalog.getBasePreviews(cat)) {
            VariantKey key = CollectionCatalog.keyOf(preview);
            if (key == null || !baseKeys.add(key)) continue;
            VaultLedger.VaultEntry<CompoundTag> stored = ledger.getEntry(key);
            long cnt = stored == null ? 0L : stored.count();
            if (ownedOnly && cnt <= 0L) continue;
            ItemStack display = (stored != null && stored.payload() != null && cnt > 0L)
                    ? CollectionCatalog.deserializeSingleStack(stored.payload())
                    : preview;
            if (CollectionCatalog.matchesSearch(display, query)) {
                long cap = resolveClientEffectiveCap(display, key, active);
                ordered.add(new DisplayEntry(key, display, cnt, cap));
            }
        }

        List<DisplayEntry> dynamic = new ArrayList<>();
        for (VaultLedger.VaultEntry<CompoundTag> e : ledger.entries()) {
            if (e.count() <= 0L || e.payload() == null || baseKeys.contains(e.key())) continue;
            ItemStack st = CollectionCatalog.deserializeSingleStack(e.payload());
            if (st.m_41619_()) continue;
            if (CollectionCatalog.matchesCategory(st, cat) && CollectionCatalog.matchesSearch(st, query)) {
                long cap = resolveClientEffectiveCap(st, e.key(), active);
                dynamic.add(new DisplayEntry(e.key(), st, e.count(), cap));
            }
        }
        dynamic.sort(Comparator.comparing(d -> d.key.toCompactString()));
        ordered.addAll(dynamic);
        return ordered;
    }
}
