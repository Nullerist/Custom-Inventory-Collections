package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.util.INBTSerializable;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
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
import java.util.function.Supplier;

/**
 * Isolated V4 NeoForge Data Attachment for Custom Inventory Collections 1.21.1.
 *
 * <p>Format isolation policy:
 * <ul>
 *   <li>Uses {@code FORMAT_VERSION = 4} with MC 1.21.1 {@code DataComponents} serialized via {@link HolderLookup.Provider}.</li>
 *   <li>Uses attachment key {@code inventorycollections:vault_v4}.</li>
 *   <li>If legacy save data ({@code Version < 4}, e.g. Forge 1.20.1 V1/V2/V3) is ever encountered,
 *       it is explicitly REFUSED for silent loading/upgrade and preserved verbatim in {@code preservedLegacyTag}
 *       so no legacy data is corrupted or overwritten.</li>
 * </ul>
 */
public final class VaultAttachment {
    private static final Logger LOGGER = LogManager.getLogger("InventoryCollections");
    public static final int FORMAT_VERSION = 4;

    private static final class RegistryHolder {
        static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
                DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, InventoryCollectionsMod.MOD_ID);
        static final Supplier<AttachmentType<PlayerVault>> VAULT_V4 = ATTACHMENTS.register(
                "vault_v4",
                () -> AttachmentType.serializable(PlayerVault::new).copyOnDeath().build()
        );
    }

    private VaultAttachment() {}

    public static AttachmentType<PlayerVault> vaultType() {
        return RegistryHolder.VAULT_V4.get();
    }

    public static void register(IEventBus modBus) {
        RegistryHolder.ATTACHMENTS.register(modBus);
    }

    private static final class CountingOutputStream extends OutputStream {
        int count = 0;
        @Override public void write(int b) { count++; }
        @Override public void write(byte[] b, int off, int len) { count += len; }
    }

    public static int measureNbtBytes(CompoundTag tag) {
        if (tag == null) return 0;
        CountingOutputStream cos = new CountingOutputStream();
        try (DataOutputStream dos = new DataOutputStream(cos)) {
            NbtIo.write(tag, dos);
            return cos.count;
        } catch (IOException e) {
            LOGGER.warn("Failed to measure NBT byte size: {}", e.getMessage());
            return Integer.MAX_VALUE;
        }
    }

    public static byte[] serializeNbtToBytes(CompoundTag tag) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(512);
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            NbtIo.write(tag == null ? new CompoundTag() : tag, dos);
        }
        return baos.toByteArray();
    }

    public static CompoundTag deserializeNbtFromBytes(byte[] bytes, long maxBytes) throws IOException {
        if (bytes == null || bytes.length == 0) return new CompoundTag();
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(bytes))) {
            CompoundTag tag = NbtIo.read(dis, NbtAccounter.create(maxBytes));
            return tag == null ? new CompoundTag() : tag;
        }
    }

    public static CompoundTag buildEntryTag(String categoryHint, String itemId, long count, CompoundTag stackPayload) {
        CompoundTag entryTag = new CompoundTag();
        entryTag.putString("Category", categoryHint == null ? "" : categoryHint);
        entryTag.putString("ItemId", itemId == null ? "" : itemId);
        entryTag.putLong("Count", count);
        CompoundTag normalized = NbtVariantCanonicalizer.normalizeSingleStackTag(stackPayload);
        entryTag.put("Stack", normalized == null ? new CompoundTag() : normalized);
        return entryTag;
    }

    public static CompoundTag serializeCategoryToTag(CategoryDefinition c) {
        CompoundTag ct = new CompoundTag();
        ct.putString("Id", c.id);
        ct.putString("Name", c.displayName);
        ct.putString("TransKey", c.translationKey);
        ct.putString("Icon", c.iconItemId);
        ct.putInt("Order", c.order);
        ct.putBoolean("Enabled", c.enabled);
        ct.putString("ReqMod", c.requiredMod);
        ct.putLong("Cap", c.capacityOverride);
        ct.putBoolean("Builtin", c.builtinPreset);
        writeStringList(ct, "IncItems", c.includeItems);
        writeStringList(ct, "IncTags", c.includeTags);
        writeStringList(ct, "IncBuiltins", c.includeBuiltins);
        writeStringList(ct, "ExcItems", c.excludeItems);
        writeStringList(ct, "ExcTags", c.excludeTags);
        return ct;
    }

    public static CategoryDefinition deserializeCategoryFromTag(CompoundTag ct) {
        if (ct == null) return null;
        String id = ct.getString("Id");
        if (!CategoryDefinition.isValidCategoryId(id)) return null;
        return new CategoryDefinition(
                id,
                ct.getString("Name"),
                ct.getString("TransKey"),
                ct.getString("Icon"),
                ct.getInt("Order"),
                !ct.contains("Enabled") || ct.getBoolean("Enabled"),
                ct.getString("ReqMod"),
                ct.getLong("Cap"),
                readStringList(ct, "IncItems"),
                readStringList(ct, "IncTags"),
                readStringList(ct, "IncBuiltins"),
                readStringList(ct, "ExcItems"),
                readStringList(ct, "ExcTags"),
                ct.getBoolean("Builtin")
        );
    }

    private static void writeStringList(CompoundTag ct, String key, List<String> vals) {
        ListTag lt = new ListTag();
        if (vals != null) {
            for (String v : vals) lt.add(StringTag.valueOf(v));
        }
        ct.put(key, lt);
    }

    private static List<String> readStringList(CompoundTag ct, String key) {
        if (!ct.contains(key, Tag.TAG_LIST)) return Collections.emptyList();
        ListTag lt = ct.getList(key, Tag.TAG_STRING);
        List<String> out = new ArrayList<>(lt.size());
        for (int i = 0; i < lt.size(); i++) out.add(lt.getString(i));
        return out;
    }

    public static final class PlayerVault implements INBTSerializable<CompoundTag> {
        private final VaultLedger<CompoundTag> ledger = new VaultLedger<>();
        private final Map<String, CategoryDefinition> customCategories = new LinkedHashMap<>();
        private final Map<String, Long> playerVariantCaps = new LinkedHashMap<>();
        private CompoundTag preservedLegacyTag = null;
        private boolean legacyRefused = false;

        public VaultLedger<CompoundTag> getLedger() {
            return ledger;
        }

        public boolean wasLegacySaveRefused() {
            return legacyRefused;
        }

        public CompoundTag getPreservedLegacyTag() {
            return preservedLegacyTag == null ? null : preservedLegacyTag.copy();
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
                    if (base != null) {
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
                                base.builtinPreset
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

        @Override
        public CompoundTag serializeNBT(HolderLookup.Provider provider) {
            // If legacy save data was refused, NEVER overwrite it with an empty V4 compound!
            if (legacyRefused && preservedLegacyTag != null
                    && ledger.totalVariants() == 0 && ledger.unresolvedRecords().isEmpty()
                    && customCategories.isEmpty() && playerVariantCaps.isEmpty()) {
                return preservedLegacyTag.copy();
            }
            CompoundTag root = new CompoundTag();
            root.putInt("Version", FORMAT_VERSION);
            if (preservedLegacyTag != null) {
                root.put("PreservedLegacyData", preservedLegacyTag.copy());
            }

            ListTag entriesList = new ListTag();
            for (VaultLedger.VaultEntry<CompoundTag> e : ledger.entries()) {
                if (e.count() <= 0L || e.payload() == null) continue;
                entriesList.add(buildEntryTag(e.lastCategoryHint(), e.key().itemId(), e.count(), e.payload()));
            }
            root.put("Entries", entriesList);

            ListTag unresolvedList = new ListTag();
            for (VaultLedger.UnresolvedRecord<CompoundTag> ur : ledger.unresolvedRecords()) {
                CompoundTag ut = new CompoundTag();
                ut.putString("Category", ur.categoryId());
                ut.putString("ItemId", ur.itemId());
                ut.putLong("Count", ur.count());
                if (ur.rawPayload() != null) {
                    ut.put("Stack", ur.rawPayload().copy());
                }
                unresolvedList.add(ut);
            }
            root.put("Unresolved", unresolvedList);

            ListTag customCats = new ListTag();
            for (CategoryDefinition c : customCategories.values()) {
                customCats.add(serializeCategoryToTag(c));
            }
            root.put("CustomCategories", customCats);

            CompoundTag pvcTag = new CompoundTag();
            for (Map.Entry<String, Long> e : playerVariantCaps.entrySet()) {
                pvcTag.putLong(e.getKey(), e.getValue());
            }
            root.put("PlayerVariantCaps", pvcTag);

            ListTag qp = new ListTag();
            for (String vid : ledger.quiverPriority()) {
                qp.add(StringTag.valueOf(vid));
            }
            root.put("QuiverPriority", qp);
            return root;
        }

        @Override
        public void deserializeNBT(HolderLookup.Provider provider, CompoundTag root) {
            deserializeNBTWithAudit(provider, root);
        }

        /**
         * Deserializes a V4 snapshot strictly. Explicitly refuses legacy ({@code Version < 4})
         * saves without silently upgrading or dropping them.
         *
         * @return mismatch count for declared network {@code VariantId}s (0 for valid saves).
         */
        public int deserializeNBTWithAudit(HolderLookup.Provider provider, CompoundTag root) {
            ledger.clearAll();
            customCategories.clear();
            playerVariantCaps.clear();
            preservedLegacyTag = null;
            legacyRefused = false;
            if (root == null || root.isEmpty()) return 0;

            int version = root.getInt("Version");
            if (version < FORMAT_VERSION) {
                preservedLegacyTag = root.copy();
                legacyRefused = true;
                LOGGER.warn("Refusing legacy Custom Inventory Collections save format Version {} (expected Version {} for 1.21.1 NeoForge). "
                        + "Raw data is preserved verbatim without silent upgrade or overwrite.", version, FORMAT_VERSION);
                return 0;
            }
            if (version > FORMAT_VERSION) {
                preservedLegacyTag = root.copy();
                legacyRefused = true;
                LOGGER.warn("Refusing future Custom Inventory Collections save format Version {} (supported Version {}). "
                        + "Raw data is preserved verbatim.", version, FORMAT_VERSION);
                return 0;
            }
            if (root.contains("PreservedLegacyData", Tag.TAG_COMPOUND)) {
                preservedLegacyTag = root.getCompound("PreservedLegacyData").copy();
            }

            int mismatchCount = 0;
            long hardCap = CapacityPolicy.ABSOLUTE_HARD_CAP;

            ListTag entriesList = root.getList("Entries", Tag.TAG_COMPOUND);
            for (int i = 0; i < entriesList.size(); i++) {
                CompoundTag et = entriesList.getCompound(i);
                String catId = et.getString("Category");
                String itemId = et.getString("ItemId");
                String expectedVid = et.getString("VariantId");
                long count = Math.max(0L, et.getLong("Count"));
                CompoundTag stackTag = et.contains("Stack", Tag.TAG_COMPOUND) ? et.getCompound("Stack").copy() : null;
                if (count <= 0L) continue;
                if (!ingestOrPreserve(provider, catId, itemId, count, stackTag, expectedVid, false, hardCap)) {
                    mismatchCount++;
                }
            }

            ListTag unresolvedList = root.getList("Unresolved", Tag.TAG_COMPOUND);
            for (int i = 0; i < unresolvedList.size(); i++) {
                CompoundTag ut = unresolvedList.getCompound(i);
                String catId = ut.getString("Category");
                String itemId = ut.getString("ItemId");
                long count = Math.max(0L, ut.getLong("Count"));
                CompoundTag stackTag = ut.contains("Stack", Tag.TAG_COMPOUND) ? ut.getCompound("Stack").copy() : null;
                if (count <= 0L) continue;
                ingestOrPreserve(provider, catId, itemId, count, stackTag, "", true, hardCap);
            }

            if (root.contains("CustomCategories", Tag.TAG_LIST)) {
                ListTag ccCompound = root.getList("CustomCategories", Tag.TAG_COMPOUND);
                for (int i = 0; i < ccCompound.size(); i++) {
                    CategoryDefinition def = deserializeCategoryFromTag(ccCompound.getCompound(i));
                    if (def != null) customCategories.put(def.id, def);
                }
            }

            if (root.contains("PlayerVariantCaps", Tag.TAG_COMPOUND)) {
                CompoundTag pvc = root.getCompound("PlayerVariantCaps");
                for (String k : pvc.getAllKeys()) {
                    long v = pvc.getLong(k);
                    if (v > 0L && playerVariantCaps.size() < CapacityPolicy.MAX_PLAYER_VARIANT_CAPS) {
                        playerVariantCaps.put(k, Math.min(hardCap, v));
                    }
                }
            }

            if (root.contains("QuiverPriority", Tag.TAG_LIST)) {
                ListTag qp = root.getList("QuiverPriority", Tag.TAG_STRING);
                List<String> ids = new ArrayList<>(qp.size());
                for (int i = 0; i < qp.size(); i++) ids.add(qp.getString(i));
                ledger.setQuiverPriority(ids);
            }
            return mismatchCount;
        }

        private boolean ingestOrPreserve(
                HolderLookup.Provider provider,
                String catId,
                String itemId,
                long count,
                CompoundTag stackTag,
                String expectedVariantId,
                boolean wasUnresolved,
                long hardCap
        ) {
            CompoundTag normTag = CollectionCatalog.normalizeSingleStackTag(stackTag);
            ResourceLocation rl = itemId == null ? null : ResourceLocation.tryParse(itemId);
            Item item = rl == null ? null : BuiltInRegistries.ITEM.get(rl);
            if (item == null || item == Items.AIR || normTag == null) {
                if (!wasUnresolved) {
                    LOGGER.warn("Preserving unresolved collection entry: category='{}' item='{}' count={}", catId, itemId, count);
                }
                ledger.addUnresolved(new VaultLedger.UnresolvedRecord<>(catId, itemId, count, stackTag));
                return true;
            }
            ItemStack reconstructed = CollectionCatalog.decodeSingleStack(provider, normTag);
            VariantKey key = reconstructed.isEmpty() ? null : CollectionCatalog.keyOfSerializedTag(normTag);
            if (reconstructed.isEmpty() || key == null) {
                LOGGER.warn("Failed to reconstruct 1.21.1 stack; preserving verbatim: category='{}' item='{}' count={}", catId, itemId, count);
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

        public int measureExactSyncSize(List<CategoryDefinition> effectiveCategories, CapacityPolicy policy, int maxEntryBytes) {
            return measureTrueUnboundedSyncBytes(effectiveCategories, policy);
        }

        public int measureTrueUnboundedSyncBytes(List<CategoryDefinition> effectiveCategories, CapacityPolicy policy) {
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
            root.putInt("Version", FORMAT_VERSION);
            root.putLong("DefaultCap", policy.defaultVariantCap);
            root.putLong("HardCap", policy.serverHardCap);
            root.putBoolean("AllowCustom", InventoryCollectionsServerConfig.isAllowPlayerCustomCategories());
            root.putBoolean("AllowCap", InventoryCollectionsServerConfig.isAllowPlayerCapacityOverride());
            root.putInt("MaxCustom", InventoryCollectionsServerConfig.getMaxCategoriesPerPlayer());
            root.putString("QuiverMode", InventoryCollectionsServerConfig.getQuiverAmmoMode().name());

            ListTag catList = new ListTag();
            for (CategoryDefinition c : effectiveCategories) {
                catList.add(serializeCategoryToTag(c));
            }
            root.put("EffectiveCategories", catList);

            CompoundTag catCapsTag = new CompoundTag();
            for (Map.Entry<String, Long> e : policy.categoryCaps.entrySet()) {
                catCapsTag.putLong(e.getKey(), e.getValue());
            }
            root.put("CategoryCaps", catCapsTag);

            CompoundTag varCapsTag = new CompoundTag();
            for (Map.Entry<String, Long> e : policy.variantCaps.entrySet()) {
                varCapsTag.putLong(e.getKey(), e.getValue());
            }
            root.put("ServerVariantCaps", varCapsTag);

            CompoundTag pvcTag = new CompoundTag();
            for (Map.Entry<String, Long> e : playerVariantCaps.entrySet()) {
                pvcTag.putLong(e.getKey(), e.getValue());
            }
            root.put("PlayerVariantCaps", pvcTag);

            ListTag qp = new ListTag();
            for (String vid : ledger.quiverPriority()) {
                qp.add(StringTag.valueOf(vid));
            }
            root.put("QuiverPriority", qp);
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
            int used = baseBytes + 16;
            int omittedOversized = 0;
            int omittedBudget = 0;
            long omittedItemTotal = 0L;

            ListTag entriesList = new ListTag();
            for (VaultLedger.VaultEntry<CompoundTag> e : ledger.entries()) {
                if (e.count() <= 0L || e.payload() == null) continue;
                CompoundTag entryTag = buildEntryTag(e.lastCategoryHint(), e.key().itemId(), e.count(), e.payload());
                entryTag.putString("VariantId", e.key().variantId());
                int entryBytes = measureNbtBytes(entryTag);
                if (entryBytes > maxEntryBytes) {
                    omittedOversized++;
                    omittedItemTotal += e.count();
                    LOGGER.warn("Omitting oversized entry '{}' ({} B > {} B cap) from S2C sync; item remains safely on server.",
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
            root.put("Entries", entriesList);
            if (omittedOversized > 0) root.putInt("OmittedOversized", omittedOversized);
            if (omittedBudget > 0) root.putInt("OmittedBudget", omittedBudget);
            if (omittedItemTotal > 0L) root.putLong("OmittedItemTotal", omittedItemTotal);
            return root;
        }

        public static List<CategoryDefinition> readEffectiveCategoriesFromSync(CompoundTag root) {
            List<CategoryDefinition> out = new ArrayList<>();
            if (root == null || !root.contains("EffectiveCategories", Tag.TAG_LIST)) return out;
            ListTag list = root.getList("EffectiveCategories", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CategoryDefinition def = deserializeCategoryFromTag(list.getCompound(i));
                if (def != null) out.add(def);
            }
            return out;
        }

        public void copyFrom(PlayerVault other) {
            this.ledger.copyFrom(other.ledger, t -> t == null ? null : t.copy());
            this.customCategories.clear();
            this.customCategories.putAll(other.customCategories);
            this.playerVariantCaps.clear();
            this.playerVariantCaps.putAll(other.playerVariantCaps);
            this.preservedLegacyTag = other.preservedLegacyTag == null ? null : other.preservedLegacyTag.copy();
            this.legacyRefused = other.legacyRefused;
        }
    }
}
