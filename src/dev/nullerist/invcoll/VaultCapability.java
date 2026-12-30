package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import dev.nullerist.invcoll.core.VariantIdMigration;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.common.capabilities.CapabilityToken;
import net.minecraftforge.common.capabilities.ICapabilitySerializable;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.registries.ForgeRegistries;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-player Forge Capability for Custom Inventory Collections 0.3.0-alpha.
 *
 * Save format upgraded to {@code Version: 3}:
 * - Structured CompoundTag serialization for {@code CustomCategories} (immune to '|' or ';' in display names).
 * - Adds {@code PlayerVariantCaps} (per-item / per-variant personal capacity overrides).
 * - Losslessly reads Version 1 (0.1.x), Version 2 (0.2.0 pipe-delimited strings), AND Version 3 saves.
 * - Preserves server mandatory exclusions and {@code requiredMod} when merging player preset overrides.
 * - Provides byte-exact {@link #buildEntryTag} and {@link #measureExactSyncSize} helpers (no 512B heuristic).
 */
public final class VaultCapability {
    private static final Logger LOGGER = LogManager.getLogger("InventoryCollections");
    public static final int FORMAT_VERSION = 3;
    public static final ResourceLocation CAP_ID = new ResourceLocation("inventorycollections", "vault");

    public static final Capability<PlayerVault> VAULT_CAP = CapabilityManager.get(new CapabilityToken<PlayerVault>() {});

    private VaultCapability() {}

    private static final class CountingOutputStream extends OutputStream {
        int count = 0;
        @Override public void write(int b) { count++; }
        @Override public void write(byte[] b, int off, int len) { count += len; }
    }

    public static int measureNbtBytes(CompoundTag tag) {
        if (tag == null) return 0;
        CountingOutputStream cos = new CountingOutputStream();
        try (DataOutputStream dos = new DataOutputStream(cos)) {
            NbtIo.m_128941_(tag, dos);
            return cos.count;
        } catch (IOException e) {
            LOGGER.warn("Failed to measure NBT byte size: {}", e.getMessage());
            return Integer.MAX_VALUE;
        }
    }

    public static byte[] serializeNbtToBytes(CompoundTag tag) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(512);
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            NbtIo.m_128941_(tag == null ? new CompoundTag() : tag, dos);
        }
        return baos.toByteArray();
    }

    public static CompoundTag deserializeNbtFromBytes(byte[] bytes, long maxBytes) throws IOException {
        if (bytes == null || bytes.length == 0) return new CompoundTag();
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(bytes))) {
            CompoundTag tag = NbtIo.m_128934_(dis, new NbtAccounter(maxBytes));
            return tag == null ? new CompoundTag() : tag;
        }
    }

    /**
     * Exact serialized wire structure used for BOTH measurement and S2C sync.
     */
    public static CompoundTag buildEntryTag(String categoryHint, String itemId, long count, CompoundTag stackPayload) {
        CompoundTag entryTag = new CompoundTag();
        entryTag.m_128359_("Category", categoryHint == null ? "" : categoryHint);
        entryTag.m_128359_("ItemId", itemId == null ? "" : itemId);
        entryTag.m_128356_("Count", count);
        CompoundTag normalized = NbtVariantCanonicalizer.normalizeSingleStackTag(stackPayload);
        entryTag.m_128365_("Stack", normalized == null ? new CompoundTag() : normalized);
        return entryTag;
    }

    public static CompoundTag serializeCategoryToTag(CategoryDefinition c) {
        CompoundTag ct = new CompoundTag();
        ct.m_128359_("Id", c.id);
        ct.m_128359_("Name", c.displayName);
        ct.m_128359_("TransKey", c.translationKey);
        ct.m_128359_("Icon", c.iconItemId);
        ct.m_128405_("Order", c.order);
        ct.m_128379_("Enabled", c.enabled);
        ct.m_128359_("ReqMod", c.requiredMod);
        ct.m_128356_("Cap", c.capacityOverride);
        ct.m_128379_("Builtin", c.builtinPreset);
        writeStringList(ct, "IncItems", c.includeItems);
        writeStringList(ct, "IncTags", c.includeTags);
        writeStringList(ct, "IncBuiltins", c.includeBuiltins);
        writeStringList(ct, "ExcItems", c.excludeItems);
        writeStringList(ct, "ExcTags", c.excludeTags);
        return ct;
    }

    public static CategoryDefinition deserializeCategoryFromTag(CompoundTag ct) {
        if (ct == null) return null;
        String id = ct.m_128461_("Id");
        if (!CategoryDefinition.isValidCategoryId(id)) return null;
        return new CategoryDefinition(
                id,
                ct.m_128461_("Name"),
                ct.m_128461_("TransKey"),
                ct.m_128461_("Icon"),
                ct.m_128451_("Order"),
                !ct.m_128441_("Enabled") || ct.m_128471_("Enabled"),
                ct.m_128461_("ReqMod"),
                ct.m_128454_("Cap"),
                readStringList(ct, "IncItems"),
                readStringList(ct, "IncTags"),
                readStringList(ct, "IncBuiltins"),
                readStringList(ct, "ExcItems"),
                readStringList(ct, "ExcTags"),
                ct.m_128471_("Builtin")
        );
    }

    private static void writeStringList(CompoundTag ct, String key, List<String> vals) {
        ListTag lt = new ListTag();
        if (vals != null) {
            for (String v : vals) lt.add(StringTag.m_129297_(v));
        }
        ct.m_128365_(key, lt);
    }

    private static List<String> readStringList(CompoundTag ct, String key) {
        if (!ct.m_128425_(key, 9)) return Collections.emptyList();
        ListTag lt = ct.m_128437_(key, 8);
        List<String> out = new ArrayList<>(lt.size());
        for (int i = 0; i < lt.size(); i++) out.add(lt.m_128778_(i));
        return out;
    }

    public static final class PlayerVault {
        private final VaultLedger<CompoundTag> ledger = new VaultLedger<>();
        private final Map<String, CategoryDefinition> customCategories = new LinkedHashMap<>();
        private final Map<String, Long> playerVariantCaps = new LinkedHashMap<>();

        public VaultLedger<CompoundTag> getLedger() {
            return ledger;
        }

        public Map<String, CategoryDefinition> getCustomCategoryMap() {
            return Collections.unmodifiableMap(customCategories);
        }

        public List<CategoryDefinition> getCustomCategories() {
            return Collections.unmodifiableList(new ArrayList<>(customCategories.values()));
        }

        public CategoryDefinition getCustomCategory(String id) {
            return id == null ? null : customCategories.get(id);
        }

        public void putCustomCategory(CategoryDefinition def) {
            if (def != null && CategoryDefinition.isValidCategoryId(def.id)) {
                customCategories.put(def.id, def);
            }
        }

        public boolean removeCustomCategory(String id) {
            return id != null && customCategories.remove(id) != null;
        }

        public Map<String, Long> getPlayerVariantCaps() {
            return Collections.unmodifiableMap(playerVariantCaps);
        }

        public void setPlayerVariantCap(String targetId, long cap) {
            if (targetId == null || targetId.trim().isEmpty()) return;
            String k = targetId.trim();
            if (cap <= 0L) {
                playerVariantCaps.remove(k);
            } else {
                playerVariantCaps.put(k, Math.min(CapacityPolicy.ABSOLUTE_HARD_CAP, cap));
            }
        }

        public void removePlayerVariantCap(String targetId) {
            if (targetId != null) playerVariantCaps.remove(targetId.trim());
        }

        public int countNonPresetCustomCategories(List<CategoryDefinition> serverPresets) {
            int n = 0;
            for (String id : customCategories.keySet()) {
                boolean isPreset = false;
                if (serverPresets != null) {
                    for (CategoryDefinition p : serverPresets) {
                        if (p.id.equals(id)) {
                            isPreset = true;
                            break;
                        }
                    }
                }
                if (!isPreset) n++;
            }
            return n;
        }

        public List<CategoryDefinition> resolveEffectiveCategories(List<CategoryDefinition> serverPresets) {
            Map<String, CategoryDefinition> merged = new LinkedHashMap<>();
            if (serverPresets != null) {
                for (CategoryDefinition p : serverPresets) {
                    if (p != null) merged.put(p.id, p);
                }
            }
            boolean allowCustom = InventoryCollectionsServerConfig.isAllowPlayerCustomCategories();
            boolean allowCap = InventoryCollectionsServerConfig.isAllowPlayerCapacityOverride();
            if (allowCustom) {
                for (CategoryDefinition c : customCategories.values()) {
                    CategoryDefinition base = merged.get(c.id);
                    if (base != null && base.builtinPreset) {
                        // Preserve server mandatory exclusions, requiredMod, and builtin flags!
                        List<String> mergedExcItems = new ArrayList<>(base.excludeItems);
                        mergedExcItems.addAll(c.excludeItems);
                        List<String> mergedExcTags = new ArrayList<>(base.excludeTags);
                        mergedExcTags.addAll(c.excludeTags);
                        long cap = allowCap ? c.capacityOverride : base.capacityOverride;
                        merged.put(c.id, new CategoryDefinition(
                                base.id,
                                c.displayName.isEmpty() ? base.displayName : c.displayName,
                                base.translationKey,
                                c.iconItemId,
                                c.order,
                                c.enabled,
                                base.requiredMod,
                                cap,
                                c.includeItems,
                                c.includeTags,
                                base.includeBuiltins,
                                mergedExcItems,
                                mergedExcTags,
                                true
                        ));
                    } else if (base != null) {
                        // Server custom preset override: preserve server exclusions & cap ceiling
                        List<String> mergedExcItems = new ArrayList<>(base.excludeItems);
                        mergedExcItems.addAll(c.excludeItems);
                        List<String> mergedExcTags = new ArrayList<>(base.excludeTags);
                        mergedExcTags.addAll(c.excludeTags);
                        long cap = allowCap ? c.capacityOverride : base.capacityOverride;
                        merged.put(c.id, new CategoryDefinition(
                                base.id,
                                c.displayName.isEmpty() ? base.displayName : c.displayName,
                                base.translationKey,
                                c.iconItemId,
                                c.order,
                                c.enabled,
                                base.requiredMod,
                                cap,
                                c.includeItems,
                                c.includeTags,
                                base.includeBuiltins,
                                mergedExcItems,
                                mergedExcTags,
                                false
                        ));
                    } else {
                        long cap = allowCap ? c.capacityOverride : 0L;
                        merged.put(c.id, cap == c.capacityOverride ? c : c.withCapacityOverride(cap));
                    }
                }
            }
            List<CategoryDefinition> result = new ArrayList<>(merged.values());
            result.sort((a, b) -> {
                int cmp = Integer.compare(a.order, b.order);
                return cmp != 0 ? cmp : a.id.compareTo(b.id);
            });
            return result;
        }

        public CompoundTag serializeNBT() {
            CompoundTag root = new CompoundTag();
            root.m_128405_("Version", FORMAT_VERSION);

            ListTag entriesList = new ListTag();
            for (VaultLedger.VaultEntry<CompoundTag> e : ledger.entries()) {
                if (e.count() <= 0L || e.payload() == null) continue;
                entriesList.add(buildEntryTag(e.lastCategoryHint(), e.key().itemId(), e.count(), e.payload()));
            }
            root.m_128365_("Entries", entriesList);

            ListTag unresolvedList = new ListTag();
            for (VaultLedger.UnresolvedRecord<CompoundTag> ur : ledger.unresolvedRecords()) {
                CompoundTag ut = new CompoundTag();
                ut.m_128359_("Category", ur.categoryId());
                ut.m_128359_("ItemId", ur.itemId());
                ut.m_128356_("Count", ur.count());
                if (ur.rawPayload() != null) {
                    ut.m_128365_("Stack", ur.rawPayload().m_6426_());
                }
                unresolvedList.add(ut);
            }
            root.m_128365_("Unresolved", unresolvedList);

            // Version 3: structured CompoundTag categories (safe for '|', ';', Unicode!)
            ListTag customCats = new ListTag();
            for (CategoryDefinition c : customCategories.values()) {
                customCats.add(serializeCategoryToTag(c));
            }
            root.m_128365_("CustomCategories", customCats);

            CompoundTag pvcTag = new CompoundTag();
            for (Map.Entry<String, Long> e : playerVariantCaps.entrySet()) {
                pvcTag.m_128356_(e.getKey(), e.getValue());
            }
            root.m_128365_("PlayerVariantCaps", pvcTag);

            ListTag qp = new ListTag();
            for (String vid : ledger.quiverPriority()) {
                qp.add(StringTag.m_129297_(vid));
            }
            root.m_128365_("QuiverPriority", qp);
            return root;
        }

        public int measureExactSyncSize(
                List<CategoryDefinition> effectiveCategories,
                CapacityPolicy policy,
                int maxEntryBytes
        ) {
            return measureTrueUnboundedSyncBytes(effectiveCategories, policy);
        }

        /**
         * Measures the TRUE serialized byte size of header + ALL active ledger entries
         * WITHOUT skipping/truncating any entry — prevents already-oversized vaults from
         * fooling admission control!
         */
        public int measureTrueUnboundedSyncBytes(
                List<CategoryDefinition> effectiveCategories,
                CapacityPolicy policy
        ) {
            CompoundTag header = buildSyncHeaderTag(effectiveCategories, policy);
            long total = (long) measureNbtBytes(header) + 32L;
            for (VaultLedger.VaultEntry<CompoundTag> e : ledger.entries()) {
                if (e.count() <= 0L || e.payload() == null) continue;
                CompoundTag entryTag = buildEntryTag(e.lastCategoryHint(), e.key().itemId(), e.count(), e.payload());
                total += (long) measureNbtBytes(entryTag);
                if (total > Integer.MAX_VALUE / 2) return Integer.MAX_VALUE;
            }
            return (int) total;
        }

        private CompoundTag buildSyncHeaderTag(List<CategoryDefinition> effectiveCategories, CapacityPolicy policy) {
            CompoundTag root = new CompoundTag();
            root.m_128405_("Version", FORMAT_VERSION);
            root.m_128356_("DefaultCap", policy.defaultVariantCap);
            root.m_128356_("HardCap", policy.serverHardCap);
            root.m_128379_("AllowCustom", InventoryCollectionsServerConfig.isAllowPlayerCustomCategories());
            root.m_128379_("AllowCap", InventoryCollectionsServerConfig.isAllowPlayerCapacityOverride());
            root.m_128405_("MaxCustom", InventoryCollectionsServerConfig.getMaxCategoriesPerPlayer());
            root.m_128359_("QuiverMode", InventoryCollectionsServerConfig.getQuiverAmmoMode().name());

            ListTag catList = new ListTag();
            for (CategoryDefinition c : effectiveCategories) {
                catList.add(serializeCategoryToTag(c));
            }
            root.m_128365_("EffectiveCategories", catList);

            CompoundTag catCapsTag = new CompoundTag();
            for (Map.Entry<String, Long> e : policy.categoryCaps.entrySet()) {
                catCapsTag.m_128356_(e.getKey(), e.getValue());
            }
            root.m_128365_("CategoryCaps", catCapsTag);

            CompoundTag varCapsTag = new CompoundTag();
            for (Map.Entry<String, Long> e : policy.variantCaps.entrySet()) {
                varCapsTag.m_128356_(e.getKey(), e.getValue());
            }
            root.m_128365_("ServerVariantCaps", varCapsTag);

            CompoundTag pvcTag = new CompoundTag();
            for (Map.Entry<String, Long> e : playerVariantCaps.entrySet()) {
                pvcTag.m_128356_(e.getKey(), e.getValue());
            }
            root.m_128365_("PlayerVariantCaps", pvcTag);

            ListTag qp = new ListTag();
            for (String vid : ledger.quiverPriority()) {
                qp.add(StringTag.m_129297_(vid));
            }
            root.m_128365_("QuiverPriority", qp);
            return root;
        }

        public CompoundTag serializeForNetworkSync(
                List<CategoryDefinition> effectiveCategories,
                CapacityPolicy policy,
                int maxEntryBytes
        ) {
            CompoundTag root = buildSyncHeaderTag(effectiveCategories, policy);

            int baseBytes = measureNbtBytes(root);
            int budget = SyncChunkProtocol.MAX_TOTAL_BYTES - 2048;
            int used = baseBytes + 16; // reserve ListTag header overhead
            int omittedOversized = 0;
            int omittedBudget = 0;
            long omittedItemTotal = 0L;

            ListTag entriesList = new ListTag();
            for (VaultLedger.VaultEntry<CompoundTag> e : ledger.entries()) {
                if (e.count() <= 0L || e.payload() == null) continue;
                CompoundTag entryTag = buildEntryTag(e.lastCategoryHint(), e.key().itemId(), e.count(), e.payload());
                entryTag.m_128359_("VariantId", e.key().variantId());
                int entryBytes = measureNbtBytes(entryTag);
                if (entryBytes > maxEntryBytes) {
                    omittedOversized++;
                    omittedItemTotal += e.count();
                    LOGGER.warn("Omitting oversized entry '{}' ({} B > {} B cap) from S2C sync; item remains safely on server (/invcoll withdraw_all).",
                            e.key().itemId(), entryBytes, maxEntryBytes);
                    continue;
                }
                if (used + entryBytes > budget) {
                    omittedBudget++;
                    omittedItemTotal += e.count();
                    continue;
                }
                used += entryBytes;
                entriesList.add(entryTag);
            }
            root.m_128365_("Entries", entriesList);
            if (omittedOversized > 0) root.m_128405_("OmittedOversized", omittedOversized);
            if (omittedBudget > 0) {
                root.m_128405_("OmittedBudget", omittedBudget);
                LOGGER.warn("S2C sync budget reached ({} B); {} entry(ies) omitted from client view but safely retained on server.",
                        SyncChunkProtocol.MAX_TOTAL_BYTES, omittedBudget);
            }
            if (omittedItemTotal > 0L) {
                root.m_128356_("OmittedItemTotal", omittedItemTotal);
            }
            return root;
        }

        public static List<CategoryDefinition> readEffectiveCategoriesFromSync(CompoundTag root) {
            List<CategoryDefinition> out = new ArrayList<>();
            if (root == null || !root.m_128425_("EffectiveCategories", 9)) return out;
            ListTag list = root.m_128437_("EffectiveCategories", 10);
            for (int i = 0; i < list.size(); i++) {
                CategoryDefinition def = deserializeCategoryFromTag(list.m_128728_(i));
                if (def != null) out.add(def);
            }
            return out;
        }

        public void deserializeNBT(CompoundTag root) {
            deserializeNBTWithAudit(root);
        }

        /**
         * Deserializes a vault snapshot and runs legacy empty-compound {@code variantId} migration
         * for {@code PlayerVariantCaps} and {@code QuiverPriority}.
         *
         * @return count of entries whose declared network {@code VariantId} did not match the
         *         computed canonical serialized-tag key (always 0 for valid saves/snapshots).
         */
        public int deserializeNBTWithAudit(CompoundTag root) {
            ledger.clearAll();
            customCategories.clear();
            playerVariantCaps.clear();
            if (root == null || root.m_128456_()) return 0;

            int mismatchCount = 0;
            long hardCap = CapacityPolicy.ABSOLUTE_HARD_CAP;
            int version = root.m_128451_("Version");
            if (version < FORMAT_VERSION) {
                LOGGER.info("Migrating Custom Inventory Collections vault data from Version {} -> {}.", version, FORMAT_VERSION);
            }

            ListTag entriesList = root.m_128437_("Entries", 10);
            for (int i = 0; i < entriesList.size(); i++) {
                CompoundTag et = entriesList.m_128728_(i);
                String catId = et.m_128461_("Category");
                String itemId = et.m_128461_("ItemId");
                String expectedVid = et.m_128461_("VariantId");
                long count = Math.max(0L, et.m_128454_("Count"));
                CompoundTag stackTag = et.m_128441_("Stack") ? et.m_128469_("Stack").m_6426_() : null;
                if (count <= 0L) continue;
                if (!ingestOrPreserve(catId, itemId, count, stackTag, expectedVid, false, hardCap)) {
                    mismatchCount++;
                }
            }

            ListTag unresolvedList = root.m_128437_("Unresolved", 10);
            for (int i = 0; i < unresolvedList.size(); i++) {
                CompoundTag ut = unresolvedList.m_128728_(i);
                String catId = ut.m_128461_("Category");
                String itemId = ut.m_128461_("ItemId");
                long count = Math.max(0L, ut.m_128454_("Count"));
                CompoundTag stackTag = ut.m_128441_("Stack") ? ut.m_128469_("Stack").m_6426_() : null;
                if (count <= 0L) continue;
                ingestOrPreserve(catId, itemId, count, stackTag, "", true, hardCap);
            }

            // Support BOTH Version 3 structured CompoundTag list (tag type 10) AND Version 2 pipe-delimited String list (tag type 8)
            if (root.m_128425_("CustomCategories", 9)) {
                ListTag ccCompound = root.m_128437_("CustomCategories", 10);
                if (!ccCompound.isEmpty()) {
                    for (int i = 0; i < ccCompound.size(); i++) {
                        CategoryDefinition def = deserializeCategoryFromTag(ccCompound.m_128728_(i));
                        if (def != null) customCategories.put(def.id, def);
                    }
                } else {
                    ListTag ccStrings = root.m_128437_("CustomCategories", 8);
                    for (int i = 0; i < ccStrings.size(); i++) {
                        CategoryDefinition def = CategoryDefinition.parseConfigSpec(ccStrings.m_128778_(i));
                        if (def != null) customCategories.put(def.id, def);
                    }
                }
            }

            java.util.List<VariantKey> snapKeys = ledger.snapshotKeys();
            java.util.Set<String> canonicalIds = new java.util.HashSet<>();
            for (VariantKey sk : snapKeys) canonicalIds.add(sk.variantId());
            Map<String, String> legacyToCanonical = VariantIdMigration.buildLegacyToCanonicalMap(snapKeys);

            if (root.m_128425_("PlayerVariantCaps", 10)) {
                CompoundTag pvc = root.m_128469_("PlayerVariantCaps");
                Map<String, Long> rawCaps = new LinkedHashMap<>();
                for (String k : pvc.m_128431_()) {
                    long v = pvc.m_128454_(k);
                    if (v > 0L && rawCaps.size() < CapacityPolicy.MAX_PLAYER_VARIANT_CAPS) {
                        rawCaps.put(k, Math.min(hardCap, v));
                    }
                }
                VariantIdMigration.MigrationResult<Map<String, Long>> migCaps =
                        VariantIdMigration.migratePlayerVariantCaps(rawCaps, legacyToCanonical, canonicalIds);
                playerVariantCaps.putAll(migCaps.value);
                if (migCaps.remappedCount > 0) {
                    LOGGER.info("Migrated {} legacy variantId capacity rule(s) to canonical normalized IDs (preserved {} unmapped hash rule(s)).",
                            migCaps.remappedCount, migCaps.preservedUnmappedCount);
                }
            }

            if (root.m_128425_("QuiverPriority", 9)) {
                ListTag qp = root.m_128437_("QuiverPriority", 8);
                List<String> ids = new ArrayList<>(qp.size());
                for (int i = 0; i < qp.size(); i++) ids.add(qp.m_128778_(i));
                VariantIdMigration.MigrationResult<List<String>> migQp =
                        VariantIdMigration.migrateQuiverPriority(ids, legacyToCanonical, canonicalIds);
                ledger.setQuiverPriority(migQp.value);
                if (migQp.remappedCount > 0) {
                    LOGGER.info("Migrated {} legacy quiver priority ID(s) to canonical normalized IDs (preserved {} unmapped hash ID(s)).",
                            migQp.remappedCount, migQp.preservedUnmappedCount);
                }
            }
            return mismatchCount;
        }

        private boolean ingestOrPreserve(String catId, String itemId, long count, CompoundTag stackTag, String expectedVariantId, boolean wasUnresolved, long hardCap) {
            CompoundTag normTag = CollectionCatalog.normalizeSingleStackTag(stackTag);
            Item item = isValidRl(itemId) ? ForgeRegistries.ITEMS.getValue(new ResourceLocation(itemId)) : null;
            if (item == null || item == Items.f_41852_ || normTag == null) {
                if (!wasUnresolved) {
                    LOGGER.warn("Preserving unresolved collection entry: category='{}' item='{}' count={}", catId, itemId, count);
                }
                ledger.addUnresolved(new VaultLedger.UnresolvedRecord<>(catId, itemId, count, stackTag));
                return true;
            }
            ItemStack reconstructed = CollectionCatalog.deserializeSingleStack(normTag);
            VariantKey key = reconstructed.m_41619_() ? null : CollectionCatalog.keyOfSerializedTag(normTag);
            if (reconstructed.m_41619_() || key == null) {
                LOGGER.warn("Failed to reconstruct stack; preserving verbatim: category='{}' item='{}' count={}", catId, itemId, count);
                ledger.addUnresolved(new VaultLedger.UnresolvedRecord<>(catId, itemId, count, stackTag));
                return true;
            }
            boolean matched = true;
            if (expectedVariantId != null && !expectedVariantId.isEmpty() && !expectedVariantId.equals(key.variantId())) {
                LOGGER.warn("Sync VariantId mismatch for '{}': expected={} computed={}",
                        itemId, expectedVariantId, key.variantId());
                matched = false;
            }
            VaultLedger.DepositResult res = ledger.deposit(key, normTag, count, hardCap, 0, catId);
            if (res.accepted > 0L && wasUnresolved) {
                LOGGER.info("Recovered previously unresolved entry: {} x{}", itemId, res.accepted);
            }
            if (res.remainder > 0L) {
                LOGGER.warn("Overflow preserving {} extra item(s) of '{}' in Unresolved (hardCap={})", res.remainder, itemId, hardCap);
                ledger.addUnresolved(new VaultLedger.UnresolvedRecord<>(catId, itemId, res.remainder, normTag));
            }
            return matched;
        }

        public void copyFrom(PlayerVault other) {
            this.ledger.copyFrom(other.ledger, t -> t == null ? null : t.m_6426_());
            this.customCategories.clear();
            this.customCategories.putAll(other.customCategories);
            this.playerVariantCaps.clear();
            this.playerVariantCaps.putAll(other.playerVariantCaps);
        }

        private static boolean isValidRl(String s) {
            return s != null && ResourceLocation.m_135830_(s);
        }
    }

    public static final class Provider implements ICapabilitySerializable<CompoundTag> {
        private final PlayerVault instance = new PlayerVault();
        private final LazyOptional<PlayerVault> optional = LazyOptional.of(() -> instance);

        @Override
        public <T> LazyOptional<T> getCapability(Capability<T> cap, Direction side) {
            return VAULT_CAP.orEmpty(cap, optional);
        }

        @Override
        public CompoundTag serializeNBT() {
            return instance.serializeNBT();
        }

        @Override
        public void deserializeNBT(CompoundTag nbt) {
            instance.deserializeNBT(nbt);
        }

        public void invalidate() {
            optional.invalidate();
        }
    }

    public static void attachEntityCapabilities(AttachCapabilitiesEvent<Entity> event) {
        if (event.getObject() instanceof Player) {
            Provider provider = new Provider();
            event.addCapability(CAP_ID, provider);
            event.addListener(provider::invalidate);
        }
    }
}
