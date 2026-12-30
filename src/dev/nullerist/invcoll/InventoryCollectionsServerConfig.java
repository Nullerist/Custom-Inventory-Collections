package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.QuiverAmmoMode;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import net.minecraftforge.common.ForgeConfigSpec;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Server-authoritative common configuration (auto-generated as
 * {@code config/inventorycollections-common.toml}).
 * 0.3.0-alpha: adds full bilingual {@code .translation(...)} keys for Forge's config GUI.
 */
public final class InventoryCollectionsServerConfig {
    public static final ForgeConfigSpec SPEC;

    public static final ForgeConfigSpec.LongValue DEFAULT_VARIANT_CAP;
    public static final ForgeConfigSpec.LongValue SERVER_HARD_CAP;
    public static final ForgeConfigSpec.IntValue MAX_TOTAL_VARIANTS;
    public static final ForgeConfigSpec.IntValue MAX_ENTRY_NBT_BYTES;
    public static final ForgeConfigSpec.IntValue MAX_CATEGORIES_PER_PLAYER;
    public static final ForgeConfigSpec.BooleanValue ALLOW_PLAYER_CUSTOM_CATEGORIES;
    public static final ForgeConfigSpec.BooleanValue ALLOW_PLAYER_CAPACITY_OVERRIDE;
    public static final ForgeConfigSpec.BooleanValue BLOCK_NESTED_CONTAINERS;
    public static final ForgeConfigSpec.EnumValue<QuiverAmmoMode> QUIVER_AMMO_MODE;

    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> WALLET_EXTRA_ITEMS;
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> WALLET_EXTRA_TAGS;
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> CUSTOM_PRESET_CATEGORIES;
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> CATEGORY_CAPACITY_OVERRIDES;
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> VARIANT_CAPACITY_OVERRIDES;
    public static final ForgeConfigSpec.BooleanValue DEBUG_SYNC_LOGGING;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();

        b.translation("config.inventorycollections.common.capacity")
                .comment(
                        "Custom Inventory Collections 1.0.0 server-authoritative configuration.",
                        "Lowering a cap NEVER truncates existing stored stock; it only blocks new deposits until below the cap.",
                        "Overlapping categories enforce the STRICTEST (minimum) matching category cap."
                ).push("capacity");

        DEFAULT_VARIANT_CAP = b
                .translation("config.inventorycollections.common.defaultVariantCap")
                .comment("Default virtual storage cap per exact item variant (item ID + NBT + ForgeCaps).")
                .defineInRange("defaultVariantCap", CapacityPolicy.DEFAULT_VARIANT_CAP, CapacityPolicy.MIN_CAP, CapacityPolicy.ABSOLUTE_HARD_CAP);

        SERVER_HARD_CAP = b
                .translation("config.inventorycollections.common.serverHardCap")
                .comment("Global server hard cap ceiling (max 1,000,000,000). All category/variant/player caps are clamped to this.")
                .defineInRange("serverHardCap", CapacityPolicy.ABSOLUTE_HARD_CAP, CapacityPolicy.MIN_CAP, CapacityPolicy.ABSOLUTE_HARD_CAP);

        MAX_TOTAL_VARIANTS = b
                .translation("config.inventorycollections.common.maxTotalVariantsPerPlayer")
                .comment("Maximum distinct variants stored per player (prevents unbounded save/sync growth).")
                .defineInRange("maxTotalVariantsPerPlayer", CapacityPolicy.DEFAULT_MAX_VARIANTS, 64, 32768);

        MAX_ENTRY_NBT_BYTES = b
                .translation("config.inventorycollections.common.maxEntryNbtBytes")
                .comment("Maximum serialized NBT bytes allowed for a single deposited item entry (clamped to protocol 32 KiB safety cap).")
                .defineInRange("maxEntryNbtBytes", SyncChunkProtocol.MAX_ENTRY_BYTES, 1024, 65536);

        CATEGORY_CAPACITY_OVERRIDES = b
                .translation("config.inventorycollections.common.categoryCapacityOverrides")
                .comment("Per-category cap overrides in 'categoryId=cap' format, e.g. 'quiver=65536', 'wallet=1000000'.")
                .defineListAllowEmpty("categoryCapacityOverrides", Collections.emptyList(), o -> o instanceof String);

        VARIANT_CAPACITY_OVERRIDES = b
                .translation("config.inventorycollections.common.variantCapacityOverrides")
                .comment("Per-item or per-variantId cap overrides in 'id=cap' format (highest priority, clamped to serverHardCap).")
                .defineListAllowEmpty("variantCapacityOverrides", Collections.emptyList(), o -> o instanceof String);

        b.pop();

        b.translation("config.inventorycollections.common.rules")
                .comment("Security, nested container protection, and player customization permissions.")
                .push("rules");

        BLOCK_NESTED_CONTAINERS = b
                .translation("config.inventorycollections.common.blockNestedContainers")
                .comment("Block shulker boxes, bundles, IItemHandler bags, and items with non-empty embedded inventory NBT.")
                .define("blockNestedContainers", true);

        ALLOW_PLAYER_CUSTOM_CATEGORIES = b
                .translation("config.inventorycollections.common.allowPlayerCustomCategories")
                .comment("Allow players to manage personal custom categories via the in-game '+' editor or /invcoll category commands.")
                .define("allowPlayerCustomCategories", true);

        ALLOW_PLAYER_CAPACITY_OVERRIDE = b
                .translation("config.inventorycollections.common.allowPlayerCapacityOverride")
                .comment("Allow players to set personal category/item capacity overrides (never exceeds explicit server limits).")
                .define("allowPlayerCapacityOverride", true);

        MAX_CATEGORIES_PER_PLAYER = b
                .translation("config.inventorycollections.common.maxCategoriesPerPlayer")
                .comment("Maximum number of personal custom categories a player can create (excludes built-in presets).")
                .defineInRange("maxCategoriesPerPlayer", CapacityPolicy.DEFAULT_MAX_CUSTOM_CATEGORIES, 0, CategoryDefinition.MAX_CATEGORIES_CAP);

        QUIVER_AMMO_MODE = b
                .translation("config.inventorycollections.common.quiverAmmoMode")
                .comment("Bow/Crossbow quiver auto-feed mode: QUIVER_FIRST (default), INVENTORY_FIRST, or DISABLED. Held/offhand explicit ammo always wins.")
                .defineEnum("quiverAmmoMode", QuiverAmmoMode.QUIVER_FIRST);

        b.pop();

        b.translation("config.inventorycollections.common.categories")
                .comment(
                        "Preset extensions and server-defined custom categories.",
                        "Modded coins are NOT guessed automatically: explicitly list IDs or tags below."
                ).push("categories");

        WALLET_EXTRA_ITEMS = b
                .translation("config.inventorycollections.common.walletExtraItems")
                .comment("Extra item IDs to include in the built-in 'wallet' category, e.g. 'minecraft:diamond_block'.")
                .defineListAllowEmpty("walletExtraItems", Collections.emptyList(), o -> o instanceof String);

        WALLET_EXTRA_TAGS = b
                .translation("config.inventorycollections.common.walletExtraTags")
                .comment("Extra item tags to include in the built-in 'wallet' category, e.g. 'forge:coins'.")
                .defineListAllowEmpty("walletExtraTags", Collections.emptyList(), o -> o instanceof String);

        CUSTOM_PRESET_CATEGORIES = b
                .translation("config.inventorycollections.common.customPresetCategories")
                .comment(
                        "Server-defined custom categories. Pipe-delimited format:",
                        "id|displayName|iconItemId|order|capacityOverride|incItems;...|incTags;...|excItems;...|excTags;..."
                )
                .defineListAllowEmpty("customPresetCategories", Collections.emptyList(), o -> o instanceof String);

        b.pop();

        b.translation("config.inventorycollections.common.debug")
                .comment("Optional bounded diagnostic logging (default OFF; rate-limited).")
                .push("debug");

        DEBUG_SYNC_LOGGING = b
                .translation("config.inventorycollections.common.debugSyncLogging")
                .comment("Enable bounded diagnostic logs for sync generations, variant IDs, and rejected actions.")
                .define("debugSyncLogging", false);

        b.pop();
        SPEC = b.build();
    }

    private InventoryCollectionsServerConfig() {}

    public static long getDefaultVariantCap() {
        try { return DEFAULT_VARIANT_CAP.get(); } catch (Throwable t) { return CapacityPolicy.DEFAULT_VARIANT_CAP; }
    }

    public static long getServerHardCap() {
        try { return SERVER_HARD_CAP.get(); } catch (Throwable t) { return CapacityPolicy.ABSOLUTE_HARD_CAP; }
    }

    public static int getMaxTotalVariants() {
        try { return MAX_TOTAL_VARIANTS.get(); } catch (Throwable t) { return CapacityPolicy.DEFAULT_MAX_VARIANTS; }
    }

    public static int getMaxEntryNbtBytes() {
        try {
            return Math.min(SyncChunkProtocol.MAX_ENTRY_BYTES, MAX_ENTRY_NBT_BYTES.get());
        } catch (Throwable t) {
            return SyncChunkProtocol.MAX_ENTRY_BYTES;
        }
    }

    public static int getMaxCategoriesPerPlayer() {
        try { return MAX_CATEGORIES_PER_PLAYER.get(); } catch (Throwable t) { return CapacityPolicy.DEFAULT_MAX_CUSTOM_CATEGORIES; }
    }

    public static boolean isAllowPlayerCustomCategories() {
        try { return Boolean.TRUE.equals(ALLOW_PLAYER_CUSTOM_CATEGORIES.get()); } catch (Throwable t) { return true; }
    }

    public static boolean isAllowPlayerCapacityOverride() {
        try { return Boolean.TRUE.equals(ALLOW_PLAYER_CAPACITY_OVERRIDE.get()); } catch (Throwable t) { return true; }
    }

    public static boolean isBlockNestedContainers() {
        try { return Boolean.TRUE.equals(BLOCK_NESTED_CONTAINERS.get()); } catch (Throwable t) { return true; }
    }

    public static boolean isDebugSyncLogging() {
        try { return Boolean.TRUE.equals(DEBUG_SYNC_LOGGING.get()); } catch (Throwable t) { return false; }
    }

    public static QuiverAmmoMode getQuiverAmmoMode() {
        try {
            QuiverAmmoMode m = QUIVER_AMMO_MODE.get();
            return m == null ? QuiverAmmoMode.QUIVER_FIRST : m;
        } catch (Throwable t) {
            return QuiverAmmoMode.QUIVER_FIRST;
        }
    }

    public static CapacityPolicy buildCapacityPolicy() {
        try {
            Map<String, Long> catCaps = CapacityPolicy.parseOverrides(CATEGORY_CAPACITY_OVERRIDES.get());
            Map<String, Long> varCaps = CapacityPolicy.parseOverrides(VARIANT_CAPACITY_OVERRIDES.get());
            return new CapacityPolicy(getDefaultVariantCap(), getServerHardCap(), catCaps, varCaps);
        } catch (Throwable t) {
            return CapacityPolicy.defaults();
        }
    }

    public static List<CategoryDefinition> buildServerPresets() {
        Map<String, CategoryDefinition> map = new LinkedHashMap<>();
        List<String> extraWalletItems = safeStringList(WALLET_EXTRA_ITEMS);
        List<String> extraWalletTags = safeStringList(WALLET_EXTRA_TAGS);

        for (CategoryDefinition preset : CategoryDefinition.builtinPresets()) {
            if ("wallet".equals(preset.id) && (!extraWalletItems.isEmpty() || !extraWalletTags.isEmpty())) {
                preset = preset.withAddedRules(extraWalletItems, extraWalletTags, Collections.emptyList(), Collections.emptyList());
            }
            map.put(preset.id, preset);
        }

        for (String spec : safeStringList(CUSTOM_PRESET_CATEGORIES)) {
            CategoryDefinition custom = CategoryDefinition.parseConfigSpec(spec);
            if (custom != null) {
                map.put(custom.id, custom);
            }
        }
        return new ArrayList<>(map.values());
    }

    private static List<String> safeStringList(ForgeConfigSpec.ConfigValue<List<? extends String>> cv) {
        try {
            List<? extends String> raw = cv.get();
            if (raw == null || raw.isEmpty()) return Collections.emptyList();
            List<String> out = new ArrayList<>(raw.size());
            for (String s : raw) {
                if (s != null && !s.trim().isEmpty()) out.add(s.trim());
            }
            return out;
        } catch (Throwable t) {
            return Collections.emptyList();
        }
    }
}
