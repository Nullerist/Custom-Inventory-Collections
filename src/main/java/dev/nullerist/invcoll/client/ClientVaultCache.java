package dev.nullerist.invcoll.client;

import dev.nullerist.invcoll.C2SVaultActionPayload;
import dev.nullerist.invcoll.CollectionCatalog;
import dev.nullerist.invcoll.InventoryCollectionsClientConfig;
import dev.nullerist.invcoll.S2CConfigMutationAckPayload;
import dev.nullerist.invcoll.VaultActionHandler;
import dev.nullerist.invcoll.VaultAttachment;
import dev.nullerist.invcoll.VaultNetwork;
import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.QuiverAmmoMode;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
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
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Client-side read-only mirror of the player's V4 vault, effective categories, and capacity policy.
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

    private static final VaultAttachment.PlayerVault MIRROR = new VaultAttachment.PlayerVault();
    private static final SyncChunkProtocol.Assembler ASSEMBLER = new SyncChunkProtocol.Assembler();
    private static final SyncChunkProtocol.ResyncScheduler RESYNC_SCHEDULER = new SyncChunkProtocol.ResyncScheduler();
    private static List<CategoryDefinition> syncedCategories = new ArrayList<>(CategoryDefinition.builtinPresets());
    private static long defaultCap = CapacityPolicy.DEFAULT_VARIANT_CAP;
    private static long hardCap = CapacityPolicy.ABSOLUTE_HARD_CAP;
    private static boolean allowCustomCategories = true;
    private static boolean allowCapacityOverride = true;
    private static int maxCategoriesPerPlayer = CapacityPolicy.DEFAULT_MAX_CUSTOM_CATEGORIES;
    private static QuiverAmmoMode quiverAmmoMode = QuiverAmmoMode.QUIVER_FIRST;
    private static final Map<String, Long> serverCategoryCaps = new LinkedHashMap<>();
    private static final Map<String, Long> serverVariantCaps = new LinkedHashMap<>();
    private static final Map<String, Long> playerVariantCaps = new LinkedHashMap<>();
    private static int omittedWarningCount = 0;
    private static long omittedItemTotal = 0L;
    private static int revision = 0;
    private static volatile Consumer<S2CConfigMutationAckPayload> configMutationAckListener = null;

    private ClientVaultCache() {}

    public static void setConfigMutationAckListener(Consumer<S2CConfigMutationAckPayload> listener) {
        configMutationAckListener = listener;
    }

    public static void clearConfigMutationAckListener(Consumer<S2CConfigMutationAckPayload> listener) {
        if (configMutationAckListener == listener) {
            configMutationAckListener = null;
        }
    }

    public static void acceptConfigMutationAck(S2CConfigMutationAckPayload ack) {
        Consumer<S2CConfigMutationAckPayload> listener = configMutationAckListener;
        if (listener != null && ack != null) {
            listener.accept(ack);
        }
    }

    public static int getLastCompletedGeneration() {
        return ASSEMBLER.getLastCompletedGeneration();
    }

    public static HolderLookup.Provider clientRegistries() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level == null ? null : mc.level.registryAccess();
    }

    public static void requestInitialSync(long nowMs) {
        RESYNC_SCHEDULER.markRequestSentNow(nowMs);
        VaultNetwork.sendToServer(new C2SVaultActionPayload(VaultActionHandler.Action.REQUEST_SYNC.code, 0, "", "", -1, false));
    }

    public static void tickPendingResync(long nowMs) {
        if (RESYNC_SCHEDULER.shouldSendRequest(nowMs)) {
            if (InventoryCollectionsClientConfig.isDebugSyncLogging()) {
                LOGGER.info("[SYNC-RESYNC-TX] retry={} reason={}",
                        RESYNC_SCHEDULER.getConsecutiveRetries(), RESYNC_SCHEDULER.getLastReason());
            }
            VaultNetwork.sendToServer(new C2SVaultActionPayload(VaultActionHandler.Action.REQUEST_SYNC.code, 0, "", "", -1, false));
        }
    }

    public static void acceptSyncChunk(SyncChunkProtocol.Chunk chunk) {
        long now = System.currentTimeMillis();
        SyncChunkProtocol.Result res = ASSEMBLER.acceptStaged(chunk, now);
        if (res.status == SyncChunkProtocol.Status.COMPLETE) {
            try {
                CompoundTag tag = VaultAttachment.deserializeNbtFromBytes(res.assembled, SyncChunkProtocol.MAX_TOTAL_BYTES);
                if (!applySyncAtomic(tag)) {
                    ASSEMBLER.abortStagedSnapshot();
                    LOGGER.warn("Aborting snapshot gen={}: variantId mismatch; keeping previous mirror.", res.generation);
                    RESYNC_SCHEDULER.markNeeded("snapshot_variant_mismatch");
                    tickPendingResync(now);
                    return;
                }
                ASSEMBLER.commitSnapshotGeneration(res.generation);
                RESYNC_SCHEDULER.onFullSyncCompleted();
            } catch (Throwable t) {
                ASSEMBLER.abortStagedSnapshot();
                LOGGER.warn("Failed to deserialize vault sync snapshot gen={}: {}", res.generation, t.getMessage());
                RESYNC_SCHEDULER.markNeeded("chunk_deserialize_error");
                tickPendingResync(now);
            }
        } else if (res.status != SyncChunkProtocol.Status.INCOMPLETE) {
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
            RESYNC_SCHEDULER.markNeeded("delta_gen_mismatch:" + delta.baseGeneration + "->" + delta.newGeneration);
            tickPendingResync(now);
            return;
        }
        VaultLedger<CompoundTag> ledger = MIRROR.getLedger();
        if (delta.newCount <= 0L) {
            VariantKey existing = ledger.findKeyByVariantId(delta.variantId);
            if (existing != null) ledger.restoreExact(existing, null, 0L, "");
            ASSEMBLER.commitDeltaGeneration(delta.newGeneration);
        } else {
            try {
                HolderLookup.Provider regs = clientRegistries();
                if (regs == null) return;
                CompoundTag rawTag = VaultAttachment.deserializeNbtFromBytes(delta.stackNbtBytes, SyncChunkProtocol.MAX_ENTRY_BYTES);
                CompoundTag stackTag = CollectionCatalog.normalizeSingleStackTag(rawTag);
                VariantKey key = CollectionCatalog.keyOfSerializedTag(stackTag);
                ItemStack st = stackTag == null ? ItemStack.EMPTY : CollectionCatalog.decodeSingleStack(regs, stackTag);
                if (key == null || st.isEmpty() || !key.variantId().equals(delta.variantId)) {
                    RESYNC_SCHEDULER.markNeeded("delta_variant_mismatch");
                    tickPendingResync(now);
                    return;
                }
                ledger.restoreExact(key, stackTag, delta.newCount, delta.categoryHint);
                ASSEMBLER.commitDeltaGeneration(delta.newGeneration);
            } catch (Throwable t) {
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
        configMutationAckListener = null;
        revision++;
    }

    public static boolean applySyncAtomic(CompoundTag tag) {
        HolderLookup.Provider regs = clientRegistries();
        if (regs == null) return false;
        VaultAttachment.PlayerVault staged = new VaultAttachment.PlayerVault();
        int mismatches = staged.deserializeNBTWithAudit(regs, tag);
        if (mismatches > 0 || staged.wasLegacySaveRefused()) return false;
        MIRROR.copyFrom(staged);
        if (tag != null) {
            List<CategoryDefinition> cats = VaultAttachment.PlayerVault.readEffectiveCategoriesFromSync(tag);
            if (!cats.isEmpty()) syncedCategories = cats;
            if (tag.contains("DefaultCap")) defaultCap = Math.max(1L, tag.getLong("DefaultCap"));
            if (tag.contains("HardCap")) hardCap = Math.max(1L, tag.getLong("HardCap"));
            if (tag.contains("AllowCustom")) allowCustomCategories = tag.getBoolean("AllowCustom");
            if (tag.contains("AllowCap")) allowCapacityOverride = tag.getBoolean("AllowCap");
            if (tag.contains("MaxCustom")) maxCategoriesPerPlayer = tag.getInt("MaxCustom");
            if (tag.contains("QuiverMode")) quiverAmmoMode = QuiverAmmoMode.byName(tag.getString("QuiverMode"));
            readLongMap(tag, "CategoryCaps", serverCategoryCaps);
            readLongMap(tag, "ServerVariantCaps", serverVariantCaps);
            readLongMap(tag, "PlayerVariantCaps", playerVariantCaps);
            omittedWarningCount = tag.getInt("OmittedOversized") + tag.getInt("OmittedBudget");
            omittedItemTotal = tag.getLong("OmittedItemTotal");
        }
        revision++;
        return true;
    }

    private static void readLongMap(CompoundTag root, String key, Map<String, Long> dst) {
        dst.clear();
        if (root.contains(key, Tag.TAG_COMPOUND)) {
            CompoundTag sub = root.getCompound(key);
            for (String k : sub.getAllKeys()) dst.put(k, sub.getLong(k));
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
    public static Map<String, Long> getPlayerVariantCaps() { return Collections.unmodifiableMap(playerVariantCaps); }
    public static int getOmittedWarningCount() { return omittedWarningCount; }
    public static long getOmittedItemTotal() { return omittedItemTotal; }

    public static VaultLedger.VaultEntry<CompoundTag> findPreferredQuiverEntry(Predicate<ItemStack> weaponSupported) {
        HolderLookup.Provider regs = clientRegistries();
        if (regs == null) return null;
        CategoryDefinition quiverDef = null;
        for (CategoryDefinition c : getActiveCategories()) {
            if ("quiver".equals(c.id) && c.enabled) { quiverDef = c; break; }
        }
        if (quiverDef == null) return null;
        final CategoryDefinition qd = quiverDef;
        return MIRROR.getLedger().selectFirstAvailableQuiverEntry(entry -> {
            if (entry.count() <= 0L || entry.payload() == null) return false;
            ItemStack st = CollectionCatalog.decodeSingleStack(regs, entry.payload());
            if (st.isEmpty() || !CollectionCatalog.matchesCategory(st, qd)) return false;
            return weaponSupported == null || weaponSupported.test(st);
        });
    }

    public static ItemStack findPreferredQuiverPreview(ProjectileWeaponItem weapon) {
        HolderLookup.Provider regs = clientRegistries();
        if (weapon == null || regs == null) return ItemStack.EMPTY;
        ItemStack dummyWeapon = new ItemStack(weapon);
        VaultLedger.VaultEntry<CompoundTag> e = findPreferredQuiverEntry(weapon.getAllSupportedProjectiles(dummyWeapon));
        if (e == null || e.payload() == null) return ItemStack.EMPTY;
        ItemStack copy = CollectionCatalog.decodeSingleStack(regs, e.payload());
        if (!copy.isEmpty()) copy.setCount(1);
        return copy;
    }

    public static long resolveClientEffectiveCap(ItemStack stack, VariantKey key, List<CategoryDefinition> activeCategories) {
        CapacityPolicy policy = new CapacityPolicy(defaultCap, hardCap, serverCategoryCaps, serverVariantCaps);
        return policy.resolveEffectiveCap(CollectionCatalog.findMatchingCategories(stack, activeCategories), key, playerVariantCaps, allowCapacityOverride);
    }

    public static List<CategoryDefinition> getActiveCategories() {
        List<CategoryDefinition> out = new ArrayList<>();
        for (CategoryDefinition c : syncedCategories) {
            if (c.enabled && (c.requiredMod.isEmpty() || CollectionCatalog.isModLoaded(c.requiredMod))) out.add(c);
        }
        return out;
    }

    public static List<CategoryDefinition> getVisibleCategories() {
        List<CategoryDefinition> active = getActiveCategories();
        if (hasUncategorizedItems(active)) active.add(CategoryDefinition.recoveryView());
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
        HolderLookup.Provider regs = clientRegistries();
        if (regs == null) return false;
        for (VaultLedger.VaultEntry<CompoundTag> e : MIRROR.getLedger().entries()) {
            if (e.count() <= 0L || e.payload() == null) continue;
            ItemStack st = CollectionCatalog.decodeSingleStack(regs, e.payload());
            if (!st.isEmpty() && CollectionCatalog.findMatchingCategories(st, active).isEmpty()) return true;
        }
        return false;
    }

    public static List<DisplayEntry> buildDisplayEntries(CategoryDefinition cat, String query, boolean ownedOnly) {
        List<DisplayEntry> ordered = new ArrayList<>();
        HolderLookup.Provider regs = clientRegistries();
        if (cat == null || regs == null) return ordered;
        VaultLedger<CompoundTag> ledger = MIRROR.getLedger();
        List<CategoryDefinition> active = getActiveCategories();

        if (cat.isRecoveryView()) {
            List<DisplayEntry> rec = new ArrayList<>();
            for (VaultLedger.VaultEntry<CompoundTag> e : ledger.entries()) {
                if (e.count() <= 0L || e.payload() == null) continue;
                ItemStack st = CollectionCatalog.decodeSingleStack(regs, e.payload());
                if (st.isEmpty()) continue;
                if (CollectionCatalog.findMatchingCategories(st, active).isEmpty() && ItemSearchIndex.matchesStack(st, e.key().itemId(), query)) {
                    rec.add(new DisplayEntry(e.key(), st, e.count(), resolveClientEffectiveCap(st, e.key(), active)));
                }
            }
            rec.sort(Comparator.comparing(d -> d.key.toCompactString()));
            return rec;
        }

        Set<VariantKey> baseKeys = new LinkedHashSet<>();
        for (ItemStack preview : CollectionCatalog.getBasePreviews(regs, cat)) {
            VariantKey key = CollectionCatalog.keyOf(regs, preview);
            if (key == null || !baseKeys.add(key)) continue;
            VaultLedger.VaultEntry<CompoundTag> stored = ledger.getEntry(key);
            long cnt = stored == null ? 0L : stored.count();
            if (ownedOnly && cnt <= 0L) continue;
            ItemStack display = (stored != null && stored.payload() != null && cnt > 0L)
                    ? CollectionCatalog.decodeSingleStack(regs, stored.payload()) : preview;
            if (ItemSearchIndex.matchesStack(display, key.itemId(), query)) {
                ordered.add(new DisplayEntry(key, display, cnt, resolveClientEffectiveCap(display, key, active)));
            }
        }

        List<DisplayEntry> dynamic = new ArrayList<>();
        for (VaultLedger.VaultEntry<CompoundTag> e : ledger.entries()) {
            if (e.count() <= 0L || e.payload() == null || baseKeys.contains(e.key())) continue;
            ItemStack st = CollectionCatalog.decodeSingleStack(regs, e.payload());
            if (st.isEmpty()) continue;
            if (CollectionCatalog.matchesCategory(st, cat) && ItemSearchIndex.matchesStack(st, e.key().itemId(), query)) {
                dynamic.add(new DisplayEntry(e.key(), st, e.count(), resolveClientEffectiveCap(st, e.key(), active)));
            }
        }
        dynamic.sort(Comparator.comparing(d -> d.key.toCompactString()));
        ordered.addAll(dynamic);
        return ordered;
    }
}
