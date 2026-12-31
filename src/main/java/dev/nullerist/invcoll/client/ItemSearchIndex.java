package dev.nullerist.invcoll.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.nullerist.invcoll.CollectionCatalog;
import dev.nullerist.invcoll.core.ItemPickerClassifier;
import dev.nullerist.invcoll.core.PinyinEngine;
import dev.nullerist.invcoll.core.SearchMatcher;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.CompassItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.DiggerItem;
import net.minecraft.world.item.ElytraItem;
import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.ExperienceBottleItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.FlintAndSteelItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PotionItem;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.IModInfo;

import java.io.BufferedReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Lazy-cached bilingual item & tag search index for MC 1.21.1 NeoForge.
 */
public final class ItemSearchIndex {
    public static final class ItemEntry {
        public final Item item;
        public final ItemStack iconStack;
        public final String itemId;
        public final String namespace;
        public final String modDisplayName;
        public final String localizedName;
        public final String englishName;
        public final Set<String> tags;
        public final Set<ItemPickerClassifier.PickerCategory> categories;
        public final PinyinEngine.PinyinProfile pinyinProfile;

        public ItemEntry(Item item, ItemStack iconStack, String itemId, String namespace, String modDisplayName,
                         String localizedName, String englishName, Set<String> tags,
                         Set<ItemPickerClassifier.PickerCategory> categories, PinyinEngine.PinyinProfile pinyinProfile) {
            this.item = item;
            this.iconStack = iconStack;
            this.itemId = itemId;
            this.namespace = namespace;
            this.modDisplayName = (modDisplayName == null || modDisplayName.trim().isEmpty()) ? namespace : modDisplayName;
            this.localizedName = localizedName;
            this.englishName = englishName;
            this.tags = tags;
            this.categories = categories == null ? Collections.emptySet() : categories;
            this.pinyinProfile = pinyinProfile;
        }
    }

    public static final class TagEntry {
        public final String tagId;
        public final String namespace;
        public final ItemStack iconStack;
        public final int memberCount;

        public TagEntry(String tagId, ItemStack iconStack, int memberCount) {
            this.tagId = tagId;
            int colon = tagId.indexOf(':');
            this.namespace = colon > 0 ? tagId.substring(0, colon) : "";
            this.iconStack = iconStack;
            this.memberCount = memberCount;
        }
    }

    private static List<ItemEntry> cachedItems = null;
    private static List<TagEntry> cachedTags = null;
    private static List<ItemPickerClassifier.ModFacet> cachedMods = null;
    private static Map<ItemPickerClassifier.PickerCategory, Integer> cachedCategoryCounts = null;
    private static int indexVersion = 0;
    private static final Object LOCK = new Object();

    private ItemSearchIndex() {}

    public static void invalidate() {
        synchronized (LOCK) {
            cachedItems = null;
            cachedTags = null;
            cachedMods = null;
            cachedCategoryCounts = null;
            indexVersion++;
        }
    }

    public static int getIndexVersion() {
        synchronized (LOCK) { return indexVersion; }
    }

    public static boolean matchesStack(ItemStack stack, String itemId, String rawQuery) {
        if (rawQuery == null || rawQuery.trim().isEmpty()) return true;
        String blob = CollectionCatalog.buildSearchBlob(stack, itemId);
        String hoverName = stack.getHoverName().getString();
        String[] tokens = rawQuery.trim().toLowerCase(Locale.ROOT).split("\\s+");
        for (String tok : tokens) {
            if (tok.isEmpty()) continue;
            if (!blob.contains(tok) && !PinyinEngine.matchesText(hoverName, tok)) return false;
        }
        return true;
    }

    public static List<ItemEntry> getAllItems() {
        synchronized (LOCK) {
            if (cachedItems == null) rebuild();
            return cachedItems;
        }
    }

    public static List<TagEntry> getAllTags() {
        synchronized (LOCK) {
            if (cachedTags == null) rebuild();
            return cachedTags;
        }
    }

    public static List<ItemPickerClassifier.ModFacet> getAvailableMods() {
        synchronized (LOCK) {
            if (cachedMods == null) rebuild();
            return cachedMods;
        }
    }

    public static Map<ItemPickerClassifier.PickerCategory, Integer> getCategoryCounts() {
        synchronized (LOCK) {
            if (cachedCategoryCounts == null) rebuild();
            return cachedCategoryCounts;
        }
    }

    public static List<ItemEntry> searchItems(String query, ItemPickerClassifier.PickerCategory catFilter,
                                                String modFilter, ItemPickerClassifier.PickerSortMode sortMode) {
        List<ItemEntry> all = getAllItems();
        boolean hasQuery = (query != null && !query.trim().isEmpty());
        ItemPickerClassifier.PickerCategory safeCat = catFilter == null ? ItemPickerClassifier.PickerCategory.ALL : catFilter;
        String safeMod = modFilter == null ? "" : modFilter.trim().toLowerCase(Locale.ROOT);
        ItemPickerClassifier.PickerSortMode safeSort = sortMode == null ? ItemPickerClassifier.PickerSortMode.DEFAULT : sortMode;
        if (!hasQuery && safeCat == ItemPickerClassifier.PickerCategory.ALL && safeMod.isEmpty()
                && safeSort == ItemPickerClassifier.PickerSortMode.DEFAULT) return all;

        List<ItemEntry> direct = new ArrayList<>();
        List<ItemEntry> pinyin = new ArrayList<>();
        for (ItemEntry e : all) {
            if (!ItemPickerClassifier.matchesFilters(e.categories, e.namespace, safeCat, safeMod)) continue;
            if (!hasQuery) {
                direct.add(e);
            } else {
                int tier = SearchMatcher.scoreMatch(e.localizedName, e.englishName, e.itemId, e.tags, e.pinyinProfile, query);
                if (tier == SearchMatcher.TIER_DIRECT) direct.add(e);
                else if (tier == SearchMatcher.TIER_PINYIN) pinyin.add(e);
            }
        }
        if (safeSort != ItemPickerClassifier.PickerSortMode.DEFAULT) {
            Comparator<ItemEntry> cmp = ItemPickerClassifier.buildComparator(safeSort, e -> e.itemId, e -> e.localizedName, e -> e.modDisplayName);
            direct.sort(cmp);
            pinyin.sort(cmp);
        }
        direct.addAll(pinyin);
        return direct;
    }

    public static List<TagEntry> searchTags(String query, String modFilter) {
        List<TagEntry> all = getAllTags();
        String safeMod = modFilter == null ? "" : modFilter.trim().toLowerCase(Locale.ROOT);
        String q = (query == null) ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.startsWith("#")) q = q.substring(1);
        if (q.isEmpty() && safeMod.isEmpty()) return all;
        List<TagEntry> out = new ArrayList<>();
        for (TagEntry t : all) {
            if (!safeMod.isEmpty() && !safeMod.equalsIgnoreCase(t.namespace)) continue;
            if (q.isEmpty() || t.tagId.contains(q)) out.add(t);
        }
        return out;
    }

    private static void rebuild() {
        Map<String, String> enUs = loadEnUsTranslations();
        Map<String, String> modDisplayNames = loadModDisplayNames();
        Map<Item, Set<String>> itemToCreativeTabs = loadCreativeTabMemberships();
        Map<Item, Set<String>> itemToTags = new HashMap<>();
        List<TagEntry> tagEntries = new ArrayList<>();

        List<TagKey<Item>> keys = BuiltInRegistries.ITEM.getTagNames()
                .sorted(Comparator.comparing(k -> k.location().toString()))
                .toList();
        for (TagKey<Item> tk : keys) {
            String tid = tk.location().toString().toLowerCase(Locale.ROOT);
            ItemStack icon = new ItemStack(Items.CHEST);
            int count = 0;
            var tagOpt = BuiltInRegistries.ITEM.getTag(tk);
            if (tagOpt.isPresent()) {
                for (var holder : tagOpt.get()) {
                    Item item = holder.value();
                    if (item == Items.AIR) continue;
                    if (count == 0) icon = new ItemStack(item);
                    count++;
                    itemToTags.computeIfAbsent(item, x -> new HashSet<>()).add(tid);
                }
            }
            if (count > 0) tagEntries.add(new TagEntry(tid, icon, count));
        }

        List<ItemEntry> itemEntries = new ArrayList<>();
        Map<String, Integer> nsCounts = new HashMap<>();
        List<Set<ItemPickerClassifier.PickerCategory>> allCatSets = new ArrayList<>();

        for (Item item : BuiltInRegistries.ITEM) {
            if (item == null || item == Items.AIR) continue;
            ResourceLocation rl = BuiltInRegistries.ITEM.getKey(item);
            ItemStack st = new ItemStack(item);
            if (st.isEmpty()) continue;
            String id = rl.toString().toLowerCase(Locale.ROOT);
            String ns = rl.getNamespace().toLowerCase(Locale.ROOT);
            String modName = modDisplayNames.getOrDefault(ns, "minecraft".equals(ns) ? "Minecraft" : ns);
            String loc = st.getHoverName().getString();
            String eng = enUs.getOrDefault(item.getDescriptionId(), rl.getPath().replace('_', ' '));
            Set<String> tags = itemToTags.getOrDefault(item, Collections.emptySet());
            Set<String> tabs = itemToCreativeTabs.getOrDefault(item, Collections.emptySet());
            ItemPickerClassifier.ItemSignals sig = new ItemPickerClassifier.ItemSignals(
                    id, ns, tabs, tags,
                    item instanceof BlockItem,
                    st.has(DataComponents.FOOD),
                    (item instanceof ArmorItem) || (item instanceof ElytraItem),
                    (item instanceof SwordItem) || (item instanceof BowItem) || (item instanceof CrossbowItem)
                            || (item instanceof TridentItem) || (item instanceof ShieldItem),
                    (item instanceof DiggerItem) || (item instanceof ShearsItem) || (item instanceof FlintAndSteelItem)
                            || (item instanceof FishingRodItem) || (item instanceof BucketItem) || (item instanceof CompassItem),
                    (item instanceof PotionItem) || (item instanceof EnchantedBookItem) || (item instanceof ExperienceBottleItem),
                    item instanceof ArrowItem,
                    st.has(DataComponents.JUKEBOX_PLAYABLE)
            );
            Set<ItemPickerClassifier.PickerCategory> cats = ItemPickerClassifier.classify(sig);
            itemEntries.add(new ItemEntry(item, st, id, ns, modName, loc, eng, tags, cats, PinyinEngine.compile(loc)));
            nsCounts.put(ns, nsCounts.getOrDefault(ns, 0) + 1);
            allCatSets.add(cats);
        }
        itemEntries.sort(Comparator.comparing(e -> e.itemId));

        cachedItems = Collections.unmodifiableList(itemEntries);
        cachedTags = Collections.unmodifiableList(tagEntries);
        cachedMods = ItemPickerClassifier.buildModFacets(nsCounts, modDisplayNames);
        cachedCategoryCounts = Collections.unmodifiableMap(ItemPickerClassifier.countByCategory(allCatSets));
    }

    private static Map<String, String> loadModDisplayNames() {
        Map<String, String> map = new HashMap<>();
        map.put("minecraft", "Minecraft");
        try {
            if (ModList.get() != null) {
                for (IModInfo info : ModList.get().getMods()) {
                    if (info == null) continue;
                    String modId = info.getModId();
                    String disp = info.getDisplayName();
                    if (modId != null && !modId.trim().isEmpty() && disp != null && !disp.trim().isEmpty()) {
                        map.put(modId.trim().toLowerCase(Locale.ROOT), disp.trim());
                    }
                }
            }
        } catch (Throwable ignored) {}
        return map;
    }

    private static Map<Item, Set<String>> loadCreativeTabMemberships() {
        Map<Item, Set<String>> out = new HashMap<>();
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level != null) {
                CreativeModeTabs.tryRebuildTabContents(mc.level.enabledFeatures(), false, mc.level.registryAccess());
            }
            for (Map.Entry<ResourceKey<CreativeModeTab>, CreativeModeTab> entry : BuiltInRegistries.CREATIVE_MODE_TAB.entrySet()) {
                String tabId = entry.getKey().location().toString().toLowerCase(Locale.ROOT);
                if ("minecraft:search".equals(tabId) || "minecraft:hotbar".equals(tabId)
                        || "minecraft:inventory".equals(tabId) || "minecraft:op_blocks".equals(tabId)) continue;
                for (ItemStack st : entry.getValue().getDisplayItems()) {
                    if (!st.isEmpty()) out.computeIfAbsent(st.getItem(), k -> new HashSet<>()).add(tabId);
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static Map<String, String> loadEnUsTranslations() {
        Map<String, String> map = new HashMap<>(4096);
        try {
            Minecraft mc = Minecraft.getInstance();
            Map<ResourceLocation, Resource> found = mc.getResourceManager().listResources("lang",
                    rl -> rl.getPath().endsWith("/en_us.json"));
            for (Resource res : found.values()) {
                try (BufferedReader reader = res.openAsReader()) {
                    JsonElement el = JsonParser.parseReader(reader);
                    if (el != null && el.isJsonObject()) {
                        JsonObject obj = el.getAsJsonObject();
                        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
                            if (entry.getValue().isJsonPrimitive()) map.put(entry.getKey(), entry.getValue().getAsString());
                        }
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return map;
    }
}
