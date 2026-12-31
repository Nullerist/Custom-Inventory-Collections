package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.ContainerSafetyPolicy;
import dev.nullerist.invcoll.core.PinyinEngine;
import dev.nullerist.invcoll.core.VariantKey;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BundleItem;
import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PotionItem;
import net.minecraft.world.item.TippedArrowItem;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Data-driven, DataComponent-aware catalog for Custom Inventory Collections 1.21.1 NeoForge.
 *
 * <p>All item encoding/decoding strictly uses MC 1.21.1 {@link HolderLookup.Provider} and
 * verifies lossless roundtrip identity via {@link ItemStack#isSameItemSameComponents}.</p>
 */
public final class CollectionCatalog {
    private static final Logger LOGGER = LogManager.getLogger("InventoryCollections");

    public static final TagKey<Item> ARROWS_TAG = ItemTags.ARROWS;
    public static final TagKey<Item> MUSIC_DISCS_TAG =
            TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("minecraft", "music_discs"));
    public static final TagKey<Item> COMMON_MUSIC_DISCS_TAG =
            TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("c", "music_discs"));

    private static final ConcurrentHashMap<String, TagKey<Item>> TAG_KEY_CACHE = new ConcurrentHashMap<>();
    private static volatile boolean slashBladeCached = false;
    private static volatile boolean slashBladeChecked = false;
    private static volatile Runnable clientCacheInvalidator = null;
    private static final Map<String, List<ItemStack>> PREVIEW_CACHE = new HashMap<>();
    private static final Object CACHE_LOCK = new Object();

    private CollectionCatalog() {}

    public static void setClientCacheInvalidator(Runnable invalidator) {
        clientCacheInvalidator = invalidator;
    }

    public static boolean isModLoaded(String modId) {
        if (modId == null || modId.trim().isEmpty()) return true;
        if ("slashblade".equals(modId)) {
            return isSlashBladeLoaded();
        }
        try {
            return ModList.get() != null && ModList.get().isLoaded(modId);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isSlashBladeLoaded() {
        if (!slashBladeChecked) {
            try {
                slashBladeCached = ModList.get() != null && ModList.get().isLoaded("slashblade");
            } catch (Throwable ignored) {
                slashBladeCached = false;
            }
            slashBladeChecked = true;
        }
        return slashBladeCached;
    }

    public static void invalidateCache() {
        synchronized (CACHE_LOCK) {
            PREVIEW_CACHE.clear();
        }
        Runnable r = clientCacheInvalidator;
        if (r != null) {
            try {
                r.run();
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * Checks 1.21.1 container components ({@code CONTAINER}, {@code BUNDLE_CONTENTS},
     * {@code CONTAINER_LOOT}, {@code BLOCK_ENTITY_DATA}), {@code CUSTOM_DATA} nested lists,
     * NeoForge {@link Capabilities.ItemHandler#ITEM}, and {@link ContainerSafetyPolicy} heuristics.
     */
    public static boolean isDangerousContainer(ItemStack stack, boolean blockNestedContainers) {
        if (stack == null || stack.isEmpty() || !blockNestedContainers) {
            return false;
        }
        Item item = stack.getItem();
        boolean isShulker = (item instanceof BlockItem bi) && (bi.getBlock() instanceof ShulkerBoxBlock);
        boolean isBundle = item instanceof BundleItem;
        boolean hasItemHandler = false;
        try {
            hasItemHandler = stack.getCapability(Capabilities.ItemHandler.ITEM) != null;
        } catch (Throwable ignored) {
        }
        boolean hasNestedData = hasNestedContainerComponents(stack);
        return ContainerSafetyPolicy.isBlocked(isShulker, isBundle, hasItemHandler, hasNestedData, blockNestedContainers);
    }

    private static boolean hasNestedContainerComponents(ItemStack stack) {
        ItemContainerContents container = stack.get(DataComponents.CONTAINER);
        if (container != null && container.nonEmptyItems().iterator().hasNext()) {
            return true;
        }
        BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
        if (bundle != null && !bundle.isEmpty()) {
            return true;
        }
        if (stack.has(DataComponents.CONTAINER_LOOT)) {
            return true;
        }
        CustomData beData = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (beData != null && !beData.isEmpty()) {
            CompoundTag bet = beData.copyTag();
            if (hasNonEmptyList(bet, "Items") || hasNonEmptyList(bet, "inventory") || hasNonEmptyList(bet, "Inventory")) {
                return true;
            }
        }
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        if (customData != null && !customData.isEmpty()) {
            CompoundTag ct = customData.copyTag();
            if (hasNonEmptyList(ct, "Items")
                    || hasNonEmptyList(ct, "Inventory")
                    || hasNonEmptyList(ct, "contents")
                    || hasNonEmptyList(ct, "Contents")) {
                return true;
            }
            if (ct.contains("BlockEntityTag", Tag.TAG_COMPOUND)) {
                CompoundTag bet = ct.getCompound("BlockEntityTag");
                if (hasNonEmptyList(bet, "Items") || hasNonEmptyList(bet, "inventory") || hasNonEmptyList(bet, "Inventory")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasNonEmptyList(CompoundTag ct, String key) {
        return ct.contains(key, Tag.TAG_LIST) && !ct.getList(key, Tag.TAG_COMPOUND).isEmpty();
    }

    private static Set<String> extractBuiltins(ItemStack stack) {
        Item item = stack.getItem();
        Set<String> out = new HashSet<>(2);
        if (stack.has(DataComponents.JUKEBOX_PLAYABLE)
                || stack.is(MUSIC_DISCS_TAG)
                || stack.is(COMMON_MUSIC_DISCS_TAG)) {
            out.add(CategoryDefinition.BUILTIN_RECORD_ITEM);
        }
        if (item instanceof EnchantedBookItem || stack.has(DataComponents.STORED_ENCHANTMENTS)) {
            out.add(CategoryDefinition.BUILTIN_ENCHANTED_BOOK);
        }
        if (item instanceof PotionItem) {
            out.add(CategoryDefinition.BUILTIN_POTION_ITEM);
        }
        if (item instanceof ArrowItem) {
            out.add(CategoryDefinition.BUILTIN_ARROW_ITEM);
        }
        return out;
    }

    private static Set<String> extractMatchingTags(ItemStack stack, CategoryDefinition def) {
        if (def.includeTags.isEmpty() && def.excludeTags.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> matched = new HashSet<>();
        for (String tagId : def.includeTags) {
            if (hasTag(stack, tagId)) matched.add(tagId);
        }
        for (String tagId : def.excludeTags) {
            if (hasTag(stack, tagId)) matched.add(tagId);
        }
        return matched;
    }

    public static boolean hasTag(ItemStack stack, String rawTagId) {
        String tagId = CategoryDefinition.normalizeTagId(rawTagId);
        if (!CategoryDefinition.isValidResourceId(tagId)) return false;
        TagKey<Item> key;
        if ("minecraft:arrows".equals(tagId)) {
            key = ARROWS_TAG;
        } else if ("minecraft:music_discs".equals(tagId)) {
            key = MUSIC_DISCS_TAG;
        } else if ("c:music_discs".equals(tagId)) {
            key = COMMON_MUSIC_DISCS_TAG;
        } else {
            ResourceLocation rl = ResourceLocation.tryParse(tagId);
            if (rl == null) return false;
            key = TAG_KEY_CACHE.computeIfAbsent(tagId, id -> TagKey.create(Registries.ITEM, rl));
        }
        return stack.is(key);
    }

    public static boolean matchesCategory(ItemStack stack, CategoryDefinition def) {
        if (stack == null || stack.isEmpty() || def == null || !def.enabled || def.isRecoveryView()) {
            return false;
        }
        if (!def.requiredMod.isEmpty() && !isModLoaded(def.requiredMod)) {
            return false;
        }
        ResourceLocation rl = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (rl == null) return false;
        Set<String> tags = extractMatchingTags(stack, def);
        Set<String> builtins = extractBuiltins(stack);
        return def.matches(rl.toString(), tags, builtins);
    }

    public static List<CategoryDefinition> findMatchingCategories(ItemStack stack, List<CategoryDefinition> activeCategories) {
        List<CategoryDefinition> out = new ArrayList<>();
        if (stack == null || stack.isEmpty() || activeCategories == null) return out;
        for (CategoryDefinition def : activeCategories) {
            if (matchesCategory(stack, def)) {
                out.add(def);
            }
        }
        return out;
    }

    public static boolean isArrowStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return stack.getItem() instanceof ArrowItem || stack.is(ARROWS_TAG);
    }

    public static CompoundTag normalizeSingleStackTag(CompoundTag raw) {
        return NbtVariantCanonicalizer.normalizeSingleStackTag(raw);
    }

    public static VariantKey keyOfSerializedTag(CompoundTag singleTag) {
        return NbtVariantCanonicalizer.keyOfSerializedTag(singleTag);
    }

    /**
     * Strictly encodes a single-count copy of {@code stack} using 1.21.1 DataComponent codecs
     * and verifies lossless roundtrip identity via {@link ItemStack#isSameItemSameComponents}.
     * Returns {@code null} if encoding or roundtrip verification fails (conservative rejection).
     */
    public static CompoundTag encodeSingleStackStrict(HolderLookup.Provider registries, ItemStack stack) {
        if (registries == null || stack == null || stack.isEmpty()) return null;
        try {
            ItemStack one = stack.copyWithCount(1);
            Tag saved = one.save(registries);
            if (!(saved instanceof CompoundTag ct)) return null;
            CompoundTag norm = normalizeSingleStackTag(ct);
            if (norm == null) return null;
            Optional<ItemStack> roundtrip = ItemStack.parse(registries, norm);
            if (roundtrip.isEmpty() || roundtrip.get().isEmpty()) {
                LOGGER.warn("Rejecting unparseable stack roundtrip for item '{}'", BuiltInRegistries.ITEM.getKey(stack.getItem()));
                return null;
            }
            if (!ItemStack.isSameItemSameComponents(one, roundtrip.get())) {
                LOGGER.warn("Rejecting lossy component roundtrip for item '{}'", BuiltInRegistries.ITEM.getKey(stack.getItem()));
                return null;
            }
            return norm;
        } catch (Throwable t) {
            LOGGER.warn("Rejecting unencodable stack '{}': {}", BuiltInRegistries.ITEM.getKey(stack.getItem()), t.getMessage());
            return null;
        }
    }

    public static ItemStack decodeSingleStack(HolderLookup.Provider registries, CompoundTag tag) {
        if (registries == null || tag == null || tag.isEmpty()) return ItemStack.EMPTY;
        try {
            Optional<ItemStack> parsed = ItemStack.parse(registries, tag.copy());
            if (parsed.isEmpty() || parsed.get().isEmpty()) return ItemStack.EMPTY;
            ItemStack st = parsed.get();
            st.setCount(1);
            return st;
        } catch (Throwable t) {
            return ItemStack.EMPTY;
        }
    }

    public static VariantKey keyOf(HolderLookup.Provider registries, ItemStack stack) {
        CompoundTag encoded = encodeSingleStackStrict(registries, stack);
        return encoded == null ? null : keyOfSerializedTag(encoded);
    }

    public static boolean isExactSameVariant(ItemStack a, ItemStack b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return false;
        return ItemStack.isSameItemSameComponents(a, b);
    }

    public static List<ItemStack> getBasePreviews(HolderLookup.Provider registries, CategoryDefinition def) {
        if (registries == null || def == null || def.isRecoveryView() || !def.enabled) {
            return Collections.emptyList();
        }
        if (!def.requiredMod.isEmpty() && !isModLoaded(def.requiredMod)) {
            return Collections.emptyList();
        }
        String sig = def.ruleSignature();
        synchronized (CACHE_LOCK) {
            List<ItemStack> cached = PREVIEW_CACHE.get(sig);
            if (cached != null) return cached;
            List<ItemStack> built = buildBasePreviews(registries, def);
            PREVIEW_CACHE.put(sig, built);
            return built;
        }
    }

    private static List<ItemStack> buildBasePreviews(HolderLookup.Provider registries, CategoryDefinition def) {
        List<ItemStack> out = new ArrayList<>();
        Set<VariantKey> seen = new HashSet<>();

        // Enchanted book single-enchant levels (registry-lookup aware in 1.21.1)
        if (def.includeBuiltins.contains(CategoryDefinition.BUILTIN_ENCHANTED_BOOK)) {
            var enchLookup = registries.lookup(Registries.ENCHANTMENT);
            if (enchLookup.isPresent()) {
                List<Holder.Reference<Enchantment>> enchants = enchLookup.get().listElements()
                        .sorted(Comparator.comparing(h -> h.key().location().toString()))
                        .toList();
                for (Holder.Reference<Enchantment> holder : enchants) {
                    int maxLvl = Math.max(1, holder.value().getMaxLevel());
                    for (int lvl = 1; lvl <= maxLvl; lvl++) {
                        ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
                        ItemEnchantments.Mutable mut = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
                        mut.set(holder, lvl);
                        book.set(DataComponents.STORED_ENCHANTMENTS, mut.toImmutable());
                        if (matchesCategory(book, def)) addUnique(registries, out, seen, book);
                    }
                }
            }
        }

        // Normal / splash / lingering potions
        if (def.includeBuiltins.contains(CategoryDefinition.BUILTIN_POTION_ITEM)) {
            Item[] potionItems = new Item[] { Items.POTION, Items.SPLASH_POTION, Items.LINGERING_POTION };
            List<Holder.Reference<Potion>> potions = BuiltInRegistries.POTION.holders()
                    .sorted(Comparator.comparing(h -> h.key().location().toString()))
                    .toList();
            for (Item pItem : potionItems) {
                for (Holder.Reference<Potion> holder : potions) {
                    if ("minecraft:empty".equals(holder.key().location().toString())) continue;
                    ItemStack st = PotionContents.createItemStack(pItem, holder);
                    if (matchesCategory(st, def)) addUnique(registries, out, seen, st);
                }
            }
        }

        // Explicit includeItems first (preserves preset order, e.g. wallet currencies)
        for (String id : def.includeItems) {
            if (!CategoryDefinition.isValidResourceId(id)) continue;
            ResourceLocation rl = ResourceLocation.tryParse(id);
            if (rl == null) continue;
            Item item = BuiltInRegistries.ITEM.get(rl);
            if (item == Items.AIR) continue;
            ItemStack st = new ItemStack(item);
            if (matchesCategory(st, def)) addUnique(registries, out, seen, st);
        }

        boolean needsScan = !def.includeTags.isEmpty()
                || def.includeBuiltins.contains(CategoryDefinition.BUILTIN_RECORD_ITEM)
                || def.includeBuiltins.contains(CategoryDefinition.BUILTIN_ARROW_ITEM);
        if (needsScan) {
            List<ItemStack> scanned = new ArrayList<>();
            for (Item item : BuiltInRegistries.ITEM) {
                if (item == Items.AIR || item instanceof TippedArrowItem) continue;
                ItemStack st = new ItemStack(item);
                if (!st.isEmpty() && matchesCategory(st, def)) {
                    scanned.add(st);
                }
            }
            scanned.sort(Comparator.comparing(st -> BuiltInRegistries.ITEM.getKey(st.getItem()).toString()));
            for (ItemStack st : scanned) {
                addUnique(registries, out, seen, st);
            }

            if (def.includeBuiltins.contains(CategoryDefinition.BUILTIN_ARROW_ITEM)) {
                List<Holder.Reference<Potion>> potions = BuiltInRegistries.POTION.holders()
                        .sorted(Comparator.comparing(h -> h.key().location().toString()))
                        .toList();
                for (Holder.Reference<Potion> holder : potions) {
                    if ("minecraft:empty".equals(holder.key().location().toString())) continue;
                    ItemStack st = PotionContents.createItemStack(Items.TIPPED_ARROW, holder);
                    if (matchesCategory(st, def)) addUnique(registries, out, seen, st);
                }
            }
        }
        return Collections.unmodifiableList(out);
    }

    private static void addUnique(HolderLookup.Provider registries, List<ItemStack> out, Set<VariantKey> seen, ItemStack st) {
        VariantKey k = keyOf(registries, st);
        if (k != null && seen.add(k)) {
            out.add(st);
        }
    }

    public static ItemStack resolveCategoryIcon(CategoryDefinition def) {
        if (def == null) return new ItemStack(Items.CHEST);
        if (CategoryDefinition.isValidResourceId(def.iconItemId)) {
            ResourceLocation rl = ResourceLocation.tryParse(def.iconItemId);
            if (rl != null) {
                Item item = BuiltInRegistries.ITEM.get(rl);
                if (item != Items.AIR) return new ItemStack(item);
            }
        }
        return new ItemStack(Items.CHEST);
    }

    public static Component resolveCategoryTitle(CategoryDefinition def) {
        if (def == null) return Component.literal("?");
        if (def.displayName != null && !def.displayName.isEmpty()) {
            return Component.literal(def.displayName);
        }
        if (def.translationKey != null && !def.translationKey.isEmpty()) {
            return Component.translatable(def.translationKey);
        }
        return Component.literal(def.id);
    }

    public static Component formatStackDisplayName(ItemStack stack, String fallbackItemId) {
        if (stack == null || stack.isEmpty()) {
            return Component.literal(fallbackItemId == null ? "?" : fallbackItemId);
        }
        Component base = stack.getHoverName();
        if (stack.getItem() instanceof TippedArrowItem) {
            PotionContents pc = stack.get(DataComponents.POTION_CONTENTS);
            if (pc != null) {
                for (MobEffectInstance eff : pc.getAllEffects()) {
                    Component effName = Component.translatable(eff.getDescriptionId());
                    int lvl = eff.getAmplifier() + 1;
                    if (lvl > 1) {
                        return base.copy().append(" (").append(effName).append(" ").append(Integer.toString(lvl)).append(")");
                    }
                    return base.copy().append(" (").append(effName).append(")");
                }
            }
        }
        return base;
    }

    public static String buildSearchBlob(ItemStack stack, String itemId) {
        StringBuilder sb = new StringBuilder(160);
        String name = stack.getHoverName().getString();
        sb.append(name).append(' ');
        if (itemId != null) sb.append(itemId).append(' ');
        ItemEnchantments stored = stack.get(DataComponents.STORED_ENCHANTMENTS);
        if (stored != null && !stored.isEmpty()) {
            appendEnchantments(sb, stored);
        }
        ItemEnchantments enchs = stack.get(DataComponents.ENCHANTMENTS);
        if (enchs != null && !enchs.isEmpty()) {
            appendEnchantments(sb, enchs);
        }
        PotionContents pc = stack.get(DataComponents.POTION_CONTENTS);
        if (pc != null) {
            pc.potion().flatMap(Holder::unwrapKey).ifPresent(k -> sb.append(k.location()).append(' '));
            for (MobEffectInstance eff : pc.getAllEffects()) {
                sb.append(Component.translatable(eff.getDescriptionId()).getString()).append(' ');
            }
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    private static void appendEnchantments(StringBuilder sb, ItemEnchantments enchs) {
        for (var entry : enchs.entrySet()) {
            Holder<Enchantment> h = entry.getKey();
            int lvl = entry.getIntValue();
            sb.append(Enchantment.getFullname(h, lvl).getString()).append(' ');
            h.unwrapKey().ifPresent(k -> sb.append(k.location()).append(' '));
            sb.append(lvl).append(' ');
        }
    }

    public static Set<String> collectAllItemTagIds(ItemStack stack) {
        Set<String> out = new TreeSet<>();
        if (stack == null || stack.isEmpty()) return out;
        stack.getTags().forEach(tk -> out.add(tk.location().toString()));
        return out;
    }
}
