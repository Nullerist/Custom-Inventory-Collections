package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.ContainerSafetyPolicy;
import dev.nullerist.invcoll.core.PinyinEngine;
import dev.nullerist.invcoll.core.VariantKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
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
import net.minecraft.world.item.RecordItem;
import net.minecraft.world.item.TippedArrowItem;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Data-driven, tag/registry-based catalog for Custom Inventory Collections 0.3.0-alpha.
 *
 * P0 FIX: Removed wrong {@code ItemTags.f_13158_} reference (which is {@code music_discs}, NOT {@code arrows}).
 * All tags are now resolved uniformly via {@code ResourceLocation} + {@code TagKey.create(Registries.ITEM, rl)}
 * with zero hardcoded {@code ItemTags.f_*} SRG fields!
 */
public final class CollectionCatalog {
    public static final TagKey<Item> ARROWS_TAG =
            TagKey.m_203882_(Registries.f_256913_, new ResourceLocation("minecraft", "arrows"));
    public static final TagKey<Item> MUSIC_DISCS_TAG =
            TagKey.m_203882_(Registries.f_256913_, new ResourceLocation("minecraft", "music_discs"));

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
                // Keep server/common safe if client cache fails to clear
            }
        }
    }

    public static boolean isDangerousContainer(ItemStack stack, boolean blockNestedContainers) {
        if (stack == null || stack.m_41619_() || !blockNestedContainers) {
            return false;
        }
        Item item = stack.m_41720_();
        boolean isShulker = (item instanceof BlockItem) && (((BlockItem) item).m_40614_() instanceof ShulkerBoxBlock);
        boolean isBundle = item instanceof BundleItem;
        boolean hasItemHandler = false;
        try {
            hasItemHandler = stack.getCapability(ForgeCapabilities.ITEM_HANDLER).isPresent();
        } catch (Throwable ignored) {
            // Safe fallback
        }
        boolean hasNestedNbt = hasNonEmptyNestedInventoryNbt(stack);
        return ContainerSafetyPolicy.isBlocked(isShulker, isBundle, hasItemHandler, hasNestedNbt, blockNestedContainers);
    }

    private static boolean hasNonEmptyNestedInventoryNbt(ItemStack stack) {
        CompoundTag tag = stack.m_41783_();
        if (tag == null || tag.m_128456_()) return false;
        if (tag.m_128425_("BlockEntityTag", 10)) {
            CompoundTag bet = tag.m_128469_("BlockEntityTag");
            if (hasNonEmptyList(bet, "Items") || hasNonEmptyList(bet, "inventory") || hasNonEmptyList(bet, "Inventory")) {
                return true;
            }
        }
        return hasNonEmptyList(tag, "Items")
                || hasNonEmptyList(tag, "Inventory")
                || hasNonEmptyList(tag, "contents")
                || hasNonEmptyList(tag, "Contents");
    }

    private static boolean hasNonEmptyList(CompoundTag ct, String key) {
        return ct.m_128425_(key, 9) && !ct.m_128437_(key, 10).isEmpty();
    }

    private static Set<String> extractBuiltins(ItemStack stack) {
        Item item = stack.m_41720_();
        Set<String> out = new HashSet<>(2);
        if (item instanceof RecordItem) out.add(CategoryDefinition.BUILTIN_RECORD_ITEM);
        if (item instanceof EnchantedBookItem) out.add(CategoryDefinition.BUILTIN_ENCHANTED_BOOK);
        if (item instanceof PotionItem) out.add(CategoryDefinition.BUILTIN_POTION_ITEM);
        if (item instanceof ArrowItem) out.add(CategoryDefinition.BUILTIN_ARROW_ITEM);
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

    /**
     * Uniform ResourceLocation + TagKey lookup with ZERO hardcoded {@code ItemTags.f_*} constants.
     */
    public static boolean hasTag(ItemStack stack, String rawTagId) {
        String tagId = CategoryDefinition.normalizeTagId(rawTagId);
        if (!CategoryDefinition.isValidResourceId(tagId)) return false;
        TagKey<Item> key;
        if ("minecraft:arrows".equals(tagId)) {
            key = ARROWS_TAG;
        } else if ("minecraft:music_discs".equals(tagId)) {
            key = MUSIC_DISCS_TAG;
        } else {
            key = TAG_KEY_CACHE.computeIfAbsent(tagId,
                    id -> TagKey.m_203882_(Registries.f_256913_, new ResourceLocation(id)));
        }
        return stack.m_204117_(key);
    }

    public static boolean matchesCategory(ItemStack stack, CategoryDefinition def) {
        if (stack == null || stack.m_41619_() || def == null || !def.enabled || def.isRecoveryView()) {
            return false;
        }
        if (!def.requiredMod.isEmpty() && !isModLoaded(def.requiredMod)) {
            return false;
        }
        ResourceLocation rl = ForgeRegistries.ITEMS.getKey(stack.m_41720_());
        if (rl == null) return false;
        Set<String> tags = extractMatchingTags(stack, def);
        Set<String> builtins = extractBuiltins(stack);
        return def.matches(rl.toString(), tags, builtins);
    }

    public static List<CategoryDefinition> findMatchingCategories(ItemStack stack, List<CategoryDefinition> activeCategories) {
        List<CategoryDefinition> out = new ArrayList<>();
        if (stack == null || stack.m_41619_() || activeCategories == null) return out;
        for (CategoryDefinition def : activeCategories) {
            if (matchesCategory(stack, def)) {
                out.add(def);
            }
        }
        return out;
    }

    /**
     * Correct arrow check using {@link ArrowItem} subclass OR real {@code minecraft:arrows} tag.
     */
    public static boolean isArrowStack(ItemStack stack) {
        if (stack == null || stack.m_41619_()) return false;
        return stack.m_41720_() instanceof ArrowItem || stack.m_204117_(ARROWS_TAG);
    }

    public static CompoundTag normalizeSingleStackTag(CompoundTag raw) {
        return NbtVariantCanonicalizer.normalizeSingleStackTag(raw);
    }

    public static VariantKey keyOfSerializedTag(CompoundTag singleTag) {
        return NbtVariantCanonicalizer.keyOfSerializedTag(singleTag);
    }

    public static VariantKey keyOf(ItemStack stack) {
        if (stack == null || stack.m_41619_()) return null;
        return keyOfSerializedTag(serializeSingleStack(stack));
    }

    public static boolean isExactSameVariant(ItemStack a, ItemStack b) {
        if (a == null || b == null || a.m_41619_() || b.m_41619_()) return false;
        if (!ItemStack.m_150942_(a, b)) return false;
        VariantKey ka = keyOf(a);
        VariantKey kb = keyOf(b);
        return ka != null && ka.equals(kb);
    }

    public static CompoundTag serializeSingleStack(ItemStack stack) {
        ItemStack one = stack.m_41777_();
        one.m_41764_(1);
        CompoundTag tag = new CompoundTag();
        one.m_41739_(tag);
        CompoundTag norm = normalizeSingleStackTag(tag);
        return norm == null ? tag : norm;
    }

    public static ItemStack deserializeSingleStack(CompoundTag tag) {
        if (tag == null || tag.m_128456_()) return ItemStack.f_41583_;
        ItemStack st = ItemStack.m_41712_(tag.m_6426_());
        if (!st.m_41619_()) {
            st.m_41764_(1);
        }
        return st;
    }

    public static List<ItemStack> getBasePreviews(CategoryDefinition def) {
        if (def == null || def.isRecoveryView() || !def.enabled) {
            return Collections.emptyList();
        }
        if (!def.requiredMod.isEmpty() && !isModLoaded(def.requiredMod)) {
            return Collections.emptyList();
        }
        String sig = def.ruleSignature();
        synchronized (CACHE_LOCK) {
            List<ItemStack> cached = PREVIEW_CACHE.get(sig);
            if (cached != null) return cached;
            List<ItemStack> built = buildBasePreviews(def);
            PREVIEW_CACHE.put(sig, built);
            return built;
        }
    }

    private static List<ItemStack> buildBasePreviews(CategoryDefinition def) {
        List<ItemStack> out = new ArrayList<>();
        Set<VariantKey> seen = new HashSet<>();

        // Enchanted book single-enchant levels (avoids combinatorial explosion)
        if (def.includeBuiltins.contains(CategoryDefinition.BUILTIN_ENCHANTED_BOOK)) {
            Item bookItem = ForgeRegistries.ITEMS.getValue(new ResourceLocation("minecraft", "enchanted_book"));
            if (bookItem == null) bookItem = Items.f_42694_;
            List<Enchantment> enchants = new ArrayList<>(ForgeRegistries.ENCHANTMENTS.getValues());
            enchants.sort(Comparator.comparing(e -> String.valueOf(ForgeRegistries.ENCHANTMENTS.getKey(e))));
            for (Enchantment ench : enchants) {
                int maxLvl = Math.max(1, ench.m_6586_());
                for (int lvl = 1; lvl <= maxLvl; lvl++) {
                    ItemStack book = new ItemStack(bookItem);
                    EnchantedBookItem.m_41153_(book, new EnchantmentInstance(ench, lvl));
                    if (matchesCategory(book, def)) addUnique(out, seen, book);
                }
            }
        }

        // Normal / splash / lingering potions
        if (def.includeBuiltins.contains(CategoryDefinition.BUILTIN_POTION_ITEM)) {
            Item[] potionItems = new Item[] {
                    ForgeRegistries.ITEMS.getValue(new ResourceLocation("minecraft", "potion")),
                    ForgeRegistries.ITEMS.getValue(new ResourceLocation("minecraft", "splash_potion")),
                    ForgeRegistries.ITEMS.getValue(new ResourceLocation("minecraft", "lingering_potion"))
            };
            List<Potion> potions = new ArrayList<>(ForgeRegistries.POTIONS.getValues());
            potions.sort(Comparator.comparing(p -> String.valueOf(ForgeRegistries.POTIONS.getKey(p))));
            for (Item pItem : potionItems) {
                if (pItem == null || pItem == Items.f_41852_) continue;
                for (Potion p : potions) {
                    if (p == Potions.f_43598_) continue;
                    ItemStack st = new ItemStack(pItem);
                    PotionUtils.m_43549_(st, p);
                    if (matchesCategory(st, def)) addUnique(out, seen, st);
                }
            }
        }

        // Explicit includeItems first (preserves preset order, e.g. wallet currencies)
        for (String id : def.includeItems) {
            if (!CategoryDefinition.isValidResourceId(id)) continue;
            Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(id));
            if (item == null || item == Items.f_41852_) continue;
            ItemStack st = new ItemStack(item);
            if (matchesCategory(st, def)) addUnique(out, seen, st);
        }

        // Registry scan for discs, arrows (incl. tipped arrows), and ALL matching tags (NO arbitrary 512 silent cap!)
        boolean needsScan = !def.includeTags.isEmpty()
                || def.includeBuiltins.contains(CategoryDefinition.BUILTIN_RECORD_ITEM)
                || def.includeBuiltins.contains(CategoryDefinition.BUILTIN_ARROW_ITEM);
        if (needsScan) {
            List<ItemStack> scanned = new ArrayList<>();
            for (Item item : ForgeRegistries.ITEMS.getValues()) {
                if (item == Items.f_41852_) continue;
                if (item instanceof TippedArrowItem) continue;
                ItemStack st = new ItemStack(item);
                if (!st.m_41619_() && matchesCategory(st, def)) {
                    scanned.add(st);
                }
            }
            sortByRegistryId(scanned);
            for (ItemStack st : scanned) {
                addUnique(out, seen, st);
            }

            if (def.includeBuiltins.contains(CategoryDefinition.BUILTIN_ARROW_ITEM)) {
                Item tipped = ForgeRegistries.ITEMS.getValue(new ResourceLocation("minecraft", "tipped_arrow"));
                if (tipped != null && tipped != Items.f_41852_) {
                    List<Potion> potions = new ArrayList<>(ForgeRegistries.POTIONS.getValues());
                    potions.sort(Comparator.comparing(p -> String.valueOf(ForgeRegistries.POTIONS.getKey(p))));
                    for (Potion p : potions) {
                        if (p == Potions.f_43598_) continue;
                        ItemStack st = new ItemStack(tipped);
                        PotionUtils.m_43549_(st, p);
                        if (matchesCategory(st, def)) addUnique(out, seen, st);
                    }
                }
            }
        }
        return Collections.unmodifiableList(out);
    }

    private static void addUnique(List<ItemStack> out, Set<VariantKey> seen, ItemStack st) {
        VariantKey k = keyOf(st);
        if (k != null && seen.add(k)) {
            out.add(st);
        }
    }

    private static void sortByRegistryId(List<ItemStack> stacks) {
        stacks.sort(Comparator.comparing(st -> String.valueOf(ForgeRegistries.ITEMS.getKey(st.m_41720_()))));
    }

    public static ItemStack resolveCategoryIcon(CategoryDefinition def) {
        if (def == null) return new ItemStack(Items.f_42694_);
        if (CategoryDefinition.isValidResourceId(def.iconItemId)) {
            Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(def.iconItemId));
            if (item != null && item != Items.f_41852_) {
                return new ItemStack(item);
            }
        }
        return new ItemStack(Items.f_42694_);
    }

    public static Component resolveCategoryTitle(CategoryDefinition def) {
        if (def == null) return Component.m_237113_("?");
        if (def.displayName != null && !def.displayName.isEmpty()) {
            return Component.m_237113_(def.displayName);
        }
        if (def.translationKey != null && !def.translationKey.isEmpty()) {
            return Component.m_237115_(def.translationKey);
        }
        return Component.m_237113_(def.id);
    }

    /**
     * Formats a real localized item display name for user-facing feedback (e.g. quiver priority notices).
     * Distinguishes tipped arrows / potion levels and modded arrows cleanly. NEVER returns an internal hash!
     */
    public static Component formatStackDisplayName(ItemStack stack, String fallbackItemId) {
        if (stack == null || stack.m_41619_()) {
            return Component.m_237113_(fallbackItemId == null || fallbackItemId.isEmpty() ? "?" : fallbackItemId);
        }
        Component base = stack.m_41786_();
        List<MobEffectInstance> effects = PotionUtils.m_43547_(stack);
        if (effects.size() > 1) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < effects.size(); i++) {
                if (i > 0) sb.append(", ");
                MobEffectInstance eff = effects.get(i);
                sb.append(eff.m_19544_().m_19482_().getString());
                int lvl = eff.m_19564_() + 1;
                if (lvl > 1) sb.append(' ').append(lvl);
            }
            return base.m_6881_().m_130946_(" (" + sb + ")");
        }
        if (effects.size() == 1 && effects.get(0).m_19564_() > 0) {
            String baseStr = base.getString();
            int lvl = effects.get(0).m_19564_() + 1;
            if (!baseStr.contains("II") && !baseStr.contains(" " + lvl)) {
                return base.m_6881_().m_130946_(" " + lvl);
            }
        }
        return base;
    }

    public static boolean matchesSearch(ItemStack stack, String rawQuery) {
        if (rawQuery == null) return true;
        String q = rawQuery.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return true;

        String hover = stack.m_41786_().getString();
        if (hover.toLowerCase(Locale.ROOT).contains(q)) return true;

        ResourceLocation rl = ForgeRegistries.ITEMS.getKey(stack.m_41720_());
        if (rl != null && rl.toString().toLowerCase(Locale.ROOT).contains(q)) return true;

        // Pinyin full/initials fallback on localized item name (supports multi-token queries!)
        if (matchesPinyinTokens(hover, q)) return true;

        Map<Enchantment, Integer> enchs = EnchantmentHelper.m_44831_(stack);
        for (Map.Entry<Enchantment, Integer> e : enchs.entrySet()) {
            String fullRaw = e.getKey().m_44700_(e.getValue()).getString();
            String full = fullRaw.toLowerCase(Locale.ROOT);
            if (full.contains(q)) return true;
            if (matchesPinyinTokens(fullRaw, q)) return true;
            ResourceLocation erl = ForgeRegistries.ENCHANTMENTS.getKey(e.getKey());
            if (erl != null && (erl.toString() + " " + e.getValue()).toLowerCase(Locale.ROOT).contains(q)) return true;
            if (full.replaceAll("\\s+", "").contains(q.replaceAll("\\s+", ""))) return true;
        }

        Potion potion = PotionUtils.m_43579_(stack);
        if (potion != null && potion != Potions.f_43598_) {
            ResourceLocation prl = ForgeRegistries.POTIONS.getKey(potion);
            if (prl != null && prl.toString().toLowerCase(Locale.ROOT).contains(q)) return true;
        }
        for (MobEffectInstance inst : PotionUtils.m_43547_(stack)) {
            Component name = inst.m_19544_().m_19482_();
            String effRaw = name.getString();
            String eff = effRaw.toLowerCase(Locale.ROOT);
            if (eff.contains(q)) return true;
            if (matchesPinyinTokens(effRaw, q)) return true;
            int lvl = inst.m_19564_() + 1;
            if ((eff + " " + lvl).contains(q)) return true;
        }
        return false;
    }

    private static boolean matchesPinyinTokens(String rawText, String lowerQuery) {
        if (rawText == null || rawText.isEmpty() || lowerQuery == null || lowerQuery.isEmpty()) return false;
        String[] tokens = lowerQuery.split("\\s+");
        for (String tok : tokens) {
            if (tok.isEmpty()) continue;
            if (!rawText.toLowerCase(Locale.ROOT).contains(tok) && !PinyinEngine.matchesText(rawText, tok)) {
                return false;
            }
        }
        return true;
    }

    public static String canonicalizeTag(Tag tag) {
        return NbtVariantCanonicalizer.canonicalizeTag(tag);
    }
}
