package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.QuiverAmmoMode;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Server-authoritative common configuration ({@code config/inventorycollections-common.toml}) for NeoForge 1.21.1.
 */
public final class InventoryCollectionsServerConfig {
    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.LongValue DEFAULT_VARIANT_CAP;
    public static final ModConfigSpec.LongValue SERVER_HARD_CAP;
    public static final ModConfigSpec.IntValue MAX_TOTAL_VARIANTS;
    public static final ModConfigSpec.IntValue MAX_ENTRY_NBT_BYTES;
    public static final ModConfigSpec.IntValue MAX_CATEGORIES_PER_PLAYER;
    public static final ModConfigSpec.BooleanValue ALLOW_PLAYER_CUSTOM_CATEGORIES;
    public static final ModConfigSpec.BooleanValue ALLOW_PLAYER_CAPACITY_OVERRIDE;
    public static final ModConfigSpec.BooleanValue BLOCK_NESTED_CONTAINERS;
    public static final ModConfigSpec.EnumValue<QuiverAmmoMode> QUIVER_AMMO_MODE;

    public static final ModConfigSpec.ConfigValue<List<? extends String>> WALLET_EXTRA_ITEMS;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> WALLET_EXTRA_TAGS;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> CUSTOM_PRESET_CATEGORIES;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> CATEGORY_CAPACITY_OVERRIDES;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> VARIANT_CAPACITY_OVERRIDES;
    public static final ModConfigSpec.BooleanValue DEBUG_SYNC_LOGGING;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();

        b.translation("config.inventorycollections.common.capacity")
                .comment(
                        "Custom Inventory Collections 1.0.1 server-authoritative configuration.",
                        "Lowering a cap NEVER truncates existing stored stock; overlapping views enforce strictest cap."
                ).push("capacity");

        DEFAULT_VARIANT_CAP = b.translation("config.inventorycollections.common.defaultVariantCap")
                .defineInRange("defaultVariantCap", CapacityPolicy.DEFAULT_VARIANT_CAP, CapacityPolicy.MIN_CAP, CapacityPolicy.ABSOLUTE_HARD_CAP);

        SERVER_HARD_CAP = b.translation("config.inventorycollections.common.serverHardCap")
                .defineInRange("serverHardCap", CapacityPolicy.ABSOLUTE_HARD_CAP, CapacityPolicy.MIN_CAP, CapacityPolicy.ABSOLUTE_HARD_CAP);

        MAX_TOTAL_VARIANTS = b.translation("config.inventorycollections.common.maxTotalVariantsPerPlayer")
                .defineInRange("maxTotalVariantsPerPlayer", CapacityPolicy.DEFAULT_MAX_VARIANTS, 64, 32768);

        MAX_ENTRY_NBT_BYTES = b.translation("config.inventorycollections.common.maxEntryNbtBytes")
                .defineInRange("maxEntryNbtBytes", SyncChunkProtocol.MAX_ENTRY_BYTES, 1024, 65536);

        CATEGORY_CAPACITY_OVERRIDES = b.translation("config.inventorycollections.common.categoryCapacityOverrides")
                .defineListAllowEmpty("categoryCapacityOverrides", Collections.emptyList(), () -> "", o -> o instanceof String);

        VARIANT_CAPACITY_OVERRIDES = b.translation("config.inventorycollections.common.variantCapacityOverrides")
                .defineListAllowEmpty("variantCapacityOverrides", Collections.emptyList(), () -> "", o -> o instanceof String);
        b.pop();

        b.translation("config.inventorycollections.common.rules").push("rules");
        BLOCK_NESTED_CONTAINERS = b.translation("config.inventorycollections.common.blockNestedContainers")
                .define("blockNestedContainers", true);
        ALLOW_PLAYER_CUSTOM_CATEGORIES = b.translation("config.inventorycollections.common.allowPlayerCustomCategories")
                .define("allowPlayerCustomCategories", true);
        ALLOW_PLAYER_CAPACITY_OVERRIDE = b.translation("config.inventorycollections.common.allowPlayerCapacityOverride")
                .define("allowPlayerCapacityOverride", true);
        MAX_CATEGORIES_PER_PLAYER = b.translation("config.inventorycollections.common.maxCategoriesPerPlayer")
                .defineInRange("maxCategoriesPerPlayer", CapacityPolicy.DEFAULT_MAX_CUSTOM_CATEGORIES, 0, 56);
        QUIVER_AMMO_MODE = b.translation("config.inventorycollections.common.quiverAmmoMode")
                .defineEnum("quiverAmmoMode", QuiverAmmoMode.QUIVER_FIRST);
        b.pop();

        b.translation("config.inventorycollections.common.categories").push("categories");
        WALLET_EXTRA_ITEMS = b.translation("config.inventorycollections.common.walletExtraItems")
                .defineListAllowEmpty("walletExtraItems", Collections.emptyList(), () -> "", o -> o instanceof String);
        WALLET_EXTRA_TAGS = b.translation("config.inventorycollections.common.walletExtraTags")
                .defineListAllowEmpty("walletExtraTags", Collections.emptyList(), () -> "", o -> o instanceof String);
        CUSTOM_PRESET_CATEGORIES = b.translation("config.inventorycollections.common.customPresetCategories")
                .defineListAllowEmpty("customPresetCategories", Collections.emptyList(), () -> "", o -> o instanceof String);
        b.pop();

        b.translation("config.inventorycollections.common.debug").push("debug");
        DEBUG_SYNC_LOGGING = b.translation("config.inventorycollections.common.debugSyncLogging")
                .define("debugSyncLogging", false);
        b.pop();

        SPEC = b.build();
    }

    private InventoryCollectionsServerConfig() {}

    public static long getDefaultVariantCap() {
        try { return Math.max(1L, Math.min(getServerHardCap(), DEFAULT_VARIANT_CAP.get())); } catch (Throwable ignored) { return CapacityPolicy.DEFAULT_VARIANT_CAP; }
    }
    public static long getServerHardCap() {
        try { return Math.max(1L, Math.min(CapacityPolicy.ABSOLUTE_HARD_CAP, SERVER_HARD_CAP.get())); } catch (Throwable ignored) { return CapacityPolicy.ABSOLUTE_HARD_CAP; }
    }
    public static int getMaxTotalVariants() {
        try { return MAX_TOTAL_VARIANTS.get(); } catch (Throwable ignored) { return CapacityPolicy.DEFAULT_MAX_VARIANTS; }
    }
    public static int getMaxEntryNbtBytes() {
        try { return Math.min(SyncChunkProtocol.MAX_ENTRY_BYTES, Math.max(1024, MAX_ENTRY_NBT_BYTES.get())); } catch (Throwable ignored) { return SyncChunkProtocol.MAX_ENTRY_BYTES; }
    }
    public static int getMaxCategoriesPerPlayer() {
        try { return MAX_CATEGORIES_PER_PLAYER.get(); } catch (Throwable ignored) { return CapacityPolicy.DEFAULT_MAX_CUSTOM_CATEGORIES; }
    }
    public static boolean isAllowPlayerCustomCategories() {
        try { return Boolean.TRUE.equals(ALLOW_PLAYER_CUSTOM_CATEGORIES.get()); } catch (Throwable ignored) { return true; }
    }
    public static boolean isAllowPlayerCapacityOverride() {
        try { return Boolean.TRUE.equals(ALLOW_PLAYER_CAPACITY_OVERRIDE.get()); } catch (Throwable ignored) { return true; }
    }
    public static boolean isBlockNestedContainers() {
        try { return Boolean.TRUE.equals(BLOCK_NESTED_CONTAINERS.get()); } catch (Throwable ignored) { return true; }
    }
    public static QuiverAmmoMode getQuiverAmmoMode() {
        try {
            QuiverAmmoMode m = QUIVER_AMMO_MODE.get();
            return m == null ? QuiverAmmoMode.QUIVER_FIRST : m;
        } catch (Throwable ignored) { return QuiverAmmoMode.QUIVER_FIRST; }
    }
    public static boolean isDebugSyncLogging() {
        try { return Boolean.TRUE.equals(DEBUG_SYNC_LOGGING.get()); } catch (Throwable ignored) { return false; }
    }

    public static CapacityPolicy buildCapacityPolicy() {
        Map<String, Long> catCaps = safeParseOverrides(CATEGORY_CAPACITY_OVERRIDES);
        Map<String, Long> varCaps = safeParseOverrides(VARIANT_CAPACITY_OVERRIDES);
        return new CapacityPolicy(getDefaultVariantCap(), getServerHardCap(), catCaps, varCaps);
    }

    private static Map<String, Long> safeParseOverrides(ModConfigSpec.ConfigValue<List<? extends String>> specVal) {
        try {
            List<? extends String> raw = specVal.get();
            List<String> lines = new ArrayList<>();
            if (raw != null) for (String s : raw) lines.add(s);
            return CapacityPolicy.parseOverrides(lines);
        } catch (Throwable ignored) {
            return Collections.emptyMap();
        }
    }

    public static List<CategoryDefinition> buildServerPresets() {
        List<CategoryDefinition> out = new ArrayList<>();
        List<String> extraWalletItems = new ArrayList<>();
        List<String> extraWalletTags = new ArrayList<>();
        try {
            if (WALLET_EXTRA_ITEMS.get() != null) extraWalletItems.addAll(WALLET_EXTRA_ITEMS.get());
            if (WALLET_EXTRA_TAGS.get() != null) extraWalletTags.addAll(WALLET_EXTRA_TAGS.get());
        } catch (Throwable ignored) {}

        Map<String, CategoryDefinition> merged = new LinkedHashMap<>();
        for (CategoryDefinition p : CategoryDefinition.builtinPresets()) {
            if ("wallet".equals(p.id) && (!extraWalletItems.isEmpty() || !extraWalletTags.isEmpty())) {
                List<String> items = new ArrayList<>(p.includeItems);
                for (String s : extraWalletItems) if (CategoryDefinition.isValidResourceId(s)) items.add(s.trim().toLowerCase());
                List<String> tags = new ArrayList<>(p.includeTags);
                for (String s : extraWalletTags) {
                    String t = CategoryDefinition.normalizeTagId(s);
                    if (CategoryDefinition.isValidResourceId(t)) tags.add(t);
                }
                merged.put(p.id, new CategoryDefinition(p.id, p.displayName, p.translationKey, p.iconItemId,
                        p.order, p.enabled, p.requiredMod, p.capacityOverride, items, tags, p.includeBuiltins,
                        p.excludeItems, p.excludeTags, p.builtinPreset));
            } else {
                merged.put(p.id, p);
            }
        }
        try {
            List<? extends String> customSpecs = CUSTOM_PRESET_CATEGORIES.get();
            if (customSpecs != null) {
                for (String spec : customSpecs) {
                    CategoryDefinition c = CategoryDefinition.parseConfigSpec(spec);
                    if (c != null && !CategoryDefinition.RECOVERY_ID.equals(c.id)) merged.put(c.id, c);
                }
            }
        } catch (Throwable ignored) {}
        out.addAll(merged.values());
        out.sort((a, b) -> {
            int cmp = Integer.compare(a.order, b.order);
            return cmp != 0 ? cmp : a.id.compareTo(b.id);
        });
        return out;
    }
}
