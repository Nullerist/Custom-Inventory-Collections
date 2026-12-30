package dev.nullerist.invcoll.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java, registry-independent item type & mod facet classifier for the Category Editor item picker.
 *
 * <p>Uses real Minecraft Creative Mode tab memberships, real item class hierarchy flags, and
 * well-known item tags (ZERO hardcoded SRG fields, ZERO name guessing, ZERO third-party dependencies).
 * Supports multi-category membership and guarantees every item without a match falls into
 * {@link PickerCategory#UNCATEGORIZED} so nothing is ever lost or hidden.</p>
 */
public final class ItemPickerClassifier {
    public enum PickerCategory {
        ALL("all", "gui.inventorycollections.picker.cat.all"),
        BUILDING_BLOCKS("building_blocks", "gui.inventorycollections.picker.cat.building_blocks"),
        NATURAL_BLOCKS("natural_blocks", "gui.inventorycollections.picker.cat.natural_blocks"),
        TOOLS("tools", "gui.inventorycollections.picker.cat.tools"),
        WEAPONS("weapons", "gui.inventorycollections.picker.cat.weapons"),
        ARMOR("armor", "gui.inventorycollections.picker.cat.armor"),
        FOOD("food", "gui.inventorycollections.picker.cat.food"),
        ORES_MATERIALS("ores_materials", "gui.inventorycollections.picker.cat.ores_materials"),
        REDSTONE("redstone", "gui.inventorycollections.picker.cat.redstone"),
        POTIONS_MAGIC("potions_magic", "gui.inventorycollections.picker.cat.potions_magic"),
        CURIOS_ACCESSORIES("accessories", "gui.inventorycollections.picker.cat.accessories"),
        UNCATEGORIZED("uncategorized", "gui.inventorycollections.picker.cat.uncategorized");

        public final String id;
        public final String translationKey;

        PickerCategory(String id, String translationKey) {
            this.id = id;
            this.translationKey = translationKey;
        }

        public PickerCategory next() {
            PickerCategory[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    public enum PickerSortMode {
        DEFAULT("default", "gui.inventorycollections.picker.sort.default"),
        BY_NAME("name", "gui.inventorycollections.picker.sort.name"),
        BY_MOD("mod", "gui.inventorycollections.picker.sort.mod");

        public final String id;
        public final String translationKey;

        PickerSortMode(String id, String translationKey) {
            this.id = id;
            this.translationKey = translationKey;
        }

        public PickerSortMode next() {
            PickerSortMode[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    public static final class ItemSignals {
        public final String itemId;
        public final String namespace;
        public final Set<String> creativeTabIds;
        public final Set<String> tags;
        public final boolean isBlockItem;
        public final boolean isEdible;
        public final boolean isArmor;
        public final boolean isWeapon;
        public final boolean isTool;
        public final boolean isPotionOrMagic;
        public final boolean isArrowOrAmmo;
        public final boolean isMusicDisc;

        public ItemSignals(
                String itemId,
                String namespace,
                Set<String> creativeTabIds,
                Set<String> tags,
                boolean isBlockItem,
                boolean isEdible,
                boolean isArmor,
                boolean isWeapon,
                boolean isTool,
                boolean isPotionOrMagic,
                boolean isArrowOrAmmo,
                boolean isMusicDisc
        ) {
            this.itemId = itemId == null ? "" : itemId;
            this.namespace = namespace == null ? "" : namespace;
            this.creativeTabIds = creativeTabIds == null ? Collections.emptySet() : creativeTabIds;
            this.tags = tags == null ? Collections.emptySet() : tags;
            this.isBlockItem = isBlockItem;
            this.isEdible = isEdible;
            this.isArmor = isArmor;
            this.isWeapon = isWeapon;
            this.isTool = isTool;
            this.isPotionOrMagic = isPotionOrMagic;
            this.isArrowOrAmmo = isArrowOrAmmo;
            this.isMusicDisc = isMusicDisc;
        }
    }

    public static final class ModFacet {
        public final String namespace;
        public final String displayName;
        public final int itemCount;

        public ModFacet(String namespace, String displayName, int itemCount) {
            this.namespace = namespace == null ? "" : namespace;
            this.displayName = (displayName == null || displayName.trim().isEmpty()) ? this.namespace : displayName.trim();
            this.itemCount = itemCount;
        }
    }

    private ItemPickerClassifier() {}

    /**
     * Deterministically assigns one or more {@link PickerCategory} values based on real signals.
     * Always returns a non-empty unmodifiable set (falling back to {@link PickerCategory#UNCATEGORIZED}).
     */
    public static Set<PickerCategory> classify(ItemSignals s) {
        if (s == null) {
            return Collections.unmodifiableSet(EnumSet.of(PickerCategory.UNCATEGORIZED));
        }
        EnumSet<PickerCategory> out = EnumSet.noneOf(PickerCategory.class);

        // 1. Real Minecraft Creative Mode tab memberships
        for (String tab : s.creativeTabIds) {
            if (tab == null) continue;
            switch (tab) {
                case "minecraft:building_blocks":
                case "minecraft:colored_blocks":
                case "minecraft:functional_blocks":
                    out.add(PickerCategory.BUILDING_BLOCKS);
                    break;
                case "minecraft:natural_blocks":
                    out.add(PickerCategory.NATURAL_BLOCKS);
                    break;
                case "minecraft:redstone_blocks":
                    out.add(PickerCategory.REDSTONE);
                    break;
                case "minecraft:tools_and_utilities":
                    if (s.isMusicDisc) {
                        // Still accessible under Tools & Utilities OR Uncategorized; keep Tools only if tool-like
                        out.add(PickerCategory.TOOLS);
                    } else {
                        out.add(PickerCategory.TOOLS);
                    }
                    break;
                case "minecraft:combat":
                    if (s.isArmor) out.add(PickerCategory.ARMOR);
                    else out.add(PickerCategory.WEAPONS);
                    break;
                case "minecraft:food_and_drinks":
                    if (s.isPotionOrMagic && !s.isEdible) out.add(PickerCategory.POTIONS_MAGIC);
                    else out.add(PickerCategory.FOOD);
                    break;
                case "minecraft:ingredients":
                    out.add(PickerCategory.ORES_MATERIALS);
                    break;
                default:
                    break;
            }
        }

        // 2. Real Item class hierarchy signals (covers modded items & items absent from vanilla tabs)
        if (s.isEdible) out.add(PickerCategory.FOOD);
        if (s.isArmor) out.add(PickerCategory.ARMOR);
        if (s.isWeapon || s.isArrowOrAmmo) out.add(PickerCategory.WEAPONS);
        if (s.isTool) out.add(PickerCategory.TOOLS);
        if (s.isPotionOrMagic) out.add(PickerCategory.POTIONS_MAGIC);

        // 3. Well-known standard Forge / Vanilla / Curios tags (NO hard dependency on Curios!)
        for (String tag : s.tags) {
            if (tag == null) continue;
            if (tag.startsWith("curios:") || tag.startsWith("trinkets:") || tag.startsWith("accessories:")) {
                out.add(PickerCategory.CURIOS_ACCESSORIES);
            } else if (tag.equals("minecraft:arrows") || tag.equals("forge:weapons")
                    || tag.startsWith("forge:tools/swords") || tag.startsWith("forge:tools/bows")
                    || tag.startsWith("forge:tools/crossbows") || tag.startsWith("forge:tools/tridents")
                    || tag.equals("minecraft:swords")) {
                out.add(PickerCategory.WEAPONS);
            } else if (tag.startsWith("forge:armors") || tag.startsWith("forge:armor")
                    || tag.equals("minecraft:trimmable_armor")) {
                out.add(PickerCategory.ARMOR);
            } else if (tag.startsWith("forge:tools") || tag.startsWith("minecraft:pickaxes")
                    || tag.startsWith("minecraft:axes") || tag.startsWith("minecraft:shovels")
                    || tag.startsWith("minecraft:hoes")) {
                out.add(PickerCategory.TOOLS);
            } else if (tag.startsWith("forge:ores") || tag.startsWith("forge:ingots")
                    || tag.startsWith("forge:gems") || tag.startsWith("forge:nuggets")
                    || tag.startsWith("forge:dusts") || tag.startsWith("forge:raw_materials")
                    || tag.startsWith("forge:storage_blocks") || tag.startsWith("forge:rods")
                    || tag.startsWith("forge:plates") || tag.startsWith("forge:gears")
                    || tag.startsWith("minecraft:coals") || tag.startsWith("minecraft:trim_materials")) {
                out.add(PickerCategory.ORES_MATERIALS);
            } else if (tag.startsWith("forge:foods") || tag.startsWith("forge:food")
                    || tag.startsWith("forge:crops") || tag.startsWith("forge:fruits")
                    || tag.startsWith("forge:vegetables") || tag.startsWith("forge:bread")
                    || tag.startsWith("forge:raw_meats") || tag.startsWith("forge:cooked_meats")) {
                out.add(PickerCategory.FOOD);
            } else if (tag.equals("minecraft:logs") || tag.equals("minecraft:leaves")
                    || tag.equals("minecraft:saplings") || tag.equals("minecraft:flowers")
                    || tag.equals("minecraft:dirt") || tag.equals("minecraft:sand")
                    || tag.equals("minecraft:stones") || tag.equals("forge:stone")
                    || tag.equals("forge:cobblestone") || tag.equals("forge:seeds")) {
                out.add(PickerCategory.NATURAL_BLOCKS);
            } else if (tag.equals("minecraft:planks") || tag.equals("minecraft:slabs")
                    || tag.equals("minecraft:stairs") || tag.equals("minecraft:walls")
                    || tag.equals("minecraft:fences") || tag.equals("minecraft:wool")
                    || tag.equals("forge:glass") || tag.equals("minecraft:terracotta")
                    || tag.equals("minecraft:doors") || tag.equals("minecraft:trapdoors")) {
                out.add(PickerCategory.BUILDING_BLOCKS);
            } else if (tag.equals("minecraft:buttons") || tag.equals("minecraft:pressure_plates")
                    || tag.equals("minecraft:rails") || tag.equals("forge:dusts/redstone")
                    || tag.equals("forge:storage_blocks/redstone")) {
                out.add(PickerCategory.REDSTONE);
            }
        }

        // 4. Conservative fallback: generic BlockItems not classified elsewhere land in Building Blocks
        //    so mod blocks aren't dumped into Uncategorized unnecessarily.
        if (out.isEmpty() && s.isBlockItem) {
            out.add(PickerCategory.BUILDING_BLOCKS);
        }

        if (out.isEmpty()) {
            out.add(PickerCategory.UNCATEGORIZED);
        }
        return Collections.unmodifiableSet(out);
    }

    public static boolean matchesFilters(
            Set<PickerCategory> itemCategories,
            String itemNamespace,
            PickerCategory selectedCategory,
            String selectedModNamespace
    ) {
        if (selectedCategory != null && selectedCategory != PickerCategory.ALL) {
            if (itemCategories == null || !itemCategories.contains(selectedCategory)) {
                return false;
            }
        }
        if (selectedModNamespace != null && !selectedModNamespace.isEmpty()) {
            if (!selectedModNamespace.equalsIgnoreCase(itemNamespace)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Builds a deterministic sorted list of {@link ModFacet} entries ({@code minecraft} always first,
     * remaining mods sorted case-insensitively by display name then namespace).
     */
    public static List<ModFacet> buildModFacets(
            Map<String, Integer> namespaceCounts,
            Map<String, String> modDisplayNames
    ) {
        if (namespaceCounts == null || namespaceCounts.isEmpty()) {
            return Collections.emptyList();
        }
        List<ModFacet> facets = new ArrayList<>(namespaceCounts.size());
        for (Map.Entry<String, Integer> e : namespaceCounts.entrySet()) {
            String ns = e.getKey();
            int count = e.getValue() == null ? 0 : e.getValue();
            if (ns == null || ns.isEmpty() || count <= 0) continue;
            String disp = modDisplayNames == null ? null : modDisplayNames.get(ns);
            if ("minecraft".equals(ns) && (disp == null || disp.trim().isEmpty())) {
                disp = "Minecraft";
            }
            facets.add(new ModFacet(ns, disp, count));
        }
        facets.sort((a, b) -> {
            boolean am = "minecraft".equals(a.namespace);
            boolean bm = "minecraft".equals(b.namespace);
            if (am != bm) return am ? -1 : 1;
            int cmp = a.displayName.toLowerCase(Locale.ROOT).compareTo(b.displayName.toLowerCase(Locale.ROOT));
            return cmp != 0 ? cmp : a.namespace.compareTo(b.namespace);
        });
        return Collections.unmodifiableList(facets);
    }

    /**
     * Counts how many items belong to each {@link PickerCategory} (respecting an optional mod filter).
     */
    public static Map<PickerCategory, Integer> countByCategory(
            Collection<Set<PickerCategory>> allCategorySets
    ) {
        Map<PickerCategory, Integer> counts = new LinkedHashMap<>();
        for (PickerCategory c : PickerCategory.values()) {
            counts.put(c, 0);
        }
        if (allCategorySets != null) {
            counts.put(PickerCategory.ALL, allCategorySets.size());
            for (Set<PickerCategory> set : allCategorySets) {
                if (set == null) continue;
                for (PickerCategory c : set) {
                    if (c == PickerCategory.ALL) continue;
                    counts.put(c, counts.getOrDefault(c, 0) + 1);
                }
            }
        }
        return counts;
    }

    public static <T> Comparator<T> buildComparator(
            PickerSortMode mode,
            java.util.function.Function<T, String> idFn,
            java.util.function.Function<T, String> nameFn,
            java.util.function.Function<T, String> modNameFn
    ) {
        PickerSortMode safe = mode == null ? PickerSortMode.DEFAULT : mode;
        switch (safe) {
            case BY_NAME:
                return Comparator
                        .comparing((T t) -> safeLower(nameFn.apply(t)))
                        .thenComparing(t -> safeLower(idFn.apply(t)));
            case BY_MOD:
                return Comparator
                        .comparing((T t) -> "minecraft".equalsIgnoreCase(namespaceOf(idFn.apply(t))) ? 0 : 1)
                        .thenComparing(t -> safeLower(modNameFn.apply(t)))
                        .thenComparing(t -> safeLower(idFn.apply(t)));
            case DEFAULT:
            default:
                return Comparator.comparing(t -> safeLower(idFn.apply(t)));
        }
    }

    private static String safeLower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    private static String namespaceOf(String itemId) {
        if (itemId == null) return "";
        int colon = itemId.indexOf(':');
        return colon > 0 ? itemId.substring(0, colon) : "";
    }
}
