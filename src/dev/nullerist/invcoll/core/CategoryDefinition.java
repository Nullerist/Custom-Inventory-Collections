package dev.nullerist.invcoll.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Data-driven, extensible category view definition for Custom Inventory Collections 0.3.0-alpha.
 * Categories are VIEWS over the single unified {@link VaultLedger} — overlapping categories
 * NEVER duplicate stored items or counts.
 *
 * Stable IDs match {@code [a-z0-9_]{1,48}} and are generated independently of display names.
 */
public final class CategoryDefinition {
    public static final String RECOVERY_ID = "_recovery";
    public static final String BUILTIN_RECORD_ITEM = "RECORD_ITEM";
    public static final String BUILTIN_ENCHANTED_BOOK = "ENCHANTED_BOOK";
    public static final String BUILTIN_POTION_ITEM = "POTION_ITEM";
    public static final String BUILTIN_ARROW_ITEM = "ARROW_ITEM";

    public static final int MAX_DISPLAY_NAME_LEN = 48;
    public static final int MAX_RULES_PER_LIST = 128;
    public static final int MAX_TOTAL_RULES = 256;
    public static final int MAX_CATEGORIES_CAP = 64;

    private static final Pattern VALID_ID = Pattern.compile("[a-z0-9_]{1,48}");
    private static final Pattern VALID_RL = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    public final String id;
    public final String displayName;
    public final String translationKey;
    public final String iconItemId;
    public final int order;
    public final boolean enabled;
    public final String requiredMod;
    public final long capacityOverride; // <= 0 inherits default cap
    public final List<String> includeItems;
    public final List<String> includeTags;
    public final List<String> includeBuiltins;
    public final List<String> excludeItems;
    public final List<String> excludeTags;
    public final boolean builtinPreset;

    public CategoryDefinition(
            String id,
            String displayName,
            String translationKey,
            String iconItemId,
            int order,
            boolean enabled,
            String requiredMod,
            long capacityOverride,
            List<String> includeItems,
            List<String> includeTags,
            List<String> includeBuiltins,
            List<String> excludeItems,
            List<String> excludeTags,
            boolean builtinPreset
    ) {
        if (!isValidCategoryId(id) && !RECOVERY_ID.equals(id)) {
            throw new IllegalArgumentException("Invalid category id: " + id);
        }
        this.id = id;
        this.displayName = clampName(displayName);
        this.translationKey = translationKey == null ? "" : translationKey.trim();
        this.iconItemId = isValidResourceId(iconItemId) ? iconItemId.trim().toLowerCase(Locale.ROOT) : "minecraft:chest";
        this.order = order;
        this.enabled = enabled;
        this.requiredMod = requiredMod == null ? "" : requiredMod.trim();
        this.capacityOverride = Math.max(0L, Math.min(CapacityPolicy.ABSOLUTE_HARD_CAP, capacityOverride));
        this.includeItems = normalizeIdList(includeItems, false);
        this.includeTags = normalizeIdList(includeTags, true);
        this.includeBuiltins = normalizeBuiltins(includeBuiltins);
        this.excludeItems = normalizeIdList(excludeItems, false);
        this.excludeTags = normalizeIdList(excludeTags, true);
        this.builtinPreset = builtinPreset;
    }

    public static String clampName(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim().replace('\r', ' ').replace('\n', ' ');
        if (trimmed.length() > MAX_DISPLAY_NAME_LEN) {
            return trimmed.substring(0, MAX_DISPLAY_NAME_LEN);
        }
        return trimmed;
    }

    public static boolean isValidCategoryId(String id) {
        return id != null && !RECOVERY_ID.equals(id) && !id.startsWith("_") && VALID_ID.matcher(id).matches();
    }

    public static boolean isValidResourceId(String id) {
        if (id == null) return false;
        String s = id.trim();
        if (s.startsWith("#")) s = s.substring(1);
        return s.length() <= 128 && VALID_RL.matcher(s).matches();
    }

    public static String normalizeTagId(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("#")) s = s.substring(1);
        return s;
    }

    /**
     * Generates a stable, unique ASCII category ID independent of display name changes.
     * - Pure non-ASCII (e.g., Chinese) names produce {@code cat_<8-hex-sha256>}.
     * - ASCII names produce a clean lowercase slug (never starting with {@code _}).
     * - Collisions deterministically append {@code _2}, {@code _3}, ...
     */
    public static String generateStableId(String displayName, Set<String> existingIds) {
        String raw = displayName == null ? "" : displayName.trim();
        StringBuilder slug = new StringBuilder();
        boolean prevUnderscore = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                slug.append(c);
                prevUnderscore = false;
            } else if (c >= 'A' && c <= 'Z') {
                slug.append((char) (c - 'A' + 'a'));
                prevUnderscore = false;
            } else if ((c == ' ' || c == '-' || c == '_') && slug.length() > 0 && !prevUnderscore) {
                slug.append('_');
                prevUnderscore = true;
            }
        }
        while (slug.length() > 0 && slug.charAt(slug.length() - 1) == '_') {
            slug.deleteCharAt(slug.length() - 1);
        }

        String base;
        if (slug.length() >= 2 && !slug.toString().startsWith("_")) {
            base = slug.length() > 36 ? slug.substring(0, 36) : slug.toString();
        } else {
            base = "cat_" + shortHash(raw.isEmpty() ? "custom" : raw);
        }
        if (RECOVERY_ID.equals(base) || base.startsWith("_")) {
            base = "cat_" + shortHash(base);
        }
        if (!isValidCategoryId(base)) {
            base = "cat_" + shortHash(raw.isEmpty() ? "custom" : raw);
        }

        if (existingIds == null || !existingIds.contains(base)) {
            return base;
        }
        for (int n = 2; n <= 9999; n++) {
            String suffix = "_" + n;
            String prefix = base.length() + suffix.length() > 48 ? base.substring(0, 48 - suffix.length()) : base;
            String candidate = prefix + suffix;
            if (!existingIds.contains(candidate) && isValidCategoryId(candidate)) {
                return candidate;
            }
        }
        return "cat_" + shortHash(raw + System.nanoTime());
    }

    private static String shortHash(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            final char[] hex = "0123456789abcdef".toCharArray();
            char[] out = new char[8];
            for (int i = 0; i < 4; i++) {
                int v = digest[i] & 0xFF;
                out[i * 2] = hex[v >>> 4];
                out[i * 2 + 1] = hex[v & 0x0F];
            }
            return new String(out);
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(input.hashCode());
        }
    }

    public int totalRuleCount() {
        return includeItems.size() + includeTags.size() + excludeItems.size() + excludeTags.size();
    }

    public boolean isRecoveryView() {
        return RECOVERY_ID.equals(id);
    }

    public boolean matches(String itemId, Set<String> itemTags, Set<String> itemBuiltins) {
        if (!enabled || isRecoveryView() || itemId == null || itemId.isEmpty()) {
            return false;
        }
        String normItem = itemId.toLowerCase(Locale.ROOT);
        if (excludeItems.contains(normItem)) {
            return false;
        }
        if (itemTags != null && !excludeTags.isEmpty()) {
            for (String et : excludeTags) {
                if (itemTags.contains(et)) {
                    return false;
                }
            }
        }
        if (includeItems.contains(normItem)) {
            return true;
        }
        if (itemTags != null && !includeTags.isEmpty()) {
            for (String it : includeTags) {
                if (itemTags.contains(it)) {
                    return true;
                }
            }
        }
        if (itemBuiltins != null && !includeBuiltins.isEmpty()) {
            for (String b : includeBuiltins) {
                if (itemBuiltins.contains(b)) {
                    return true;
                }
            }
        }
        return false;
    }

    public String ruleSignature() {
        StringBuilder sb = new StringBuilder();
        sb.append(id).append('|').append(enabled).append('|').append(iconItemId).append('|')
          .append(capacityOverride).append('|')
          .append(String.join(",", includeItems)).append('|')
          .append(String.join(",", includeTags)).append('|')
          .append(String.join(",", includeBuiltins)).append('|')
          .append(String.join(",", excludeItems)).append('|')
          .append(String.join(",", excludeTags));
        return sb.toString();
    }

    public CategoryDefinition withOrder(int newOrder) {
        return new CategoryDefinition(
                id, displayName, translationKey, iconItemId, newOrder, enabled, requiredMod, capacityOverride,
                includeItems, includeTags, includeBuiltins, excludeItems, excludeTags, builtinPreset
        );
    }

    public CategoryDefinition withUpdatedFields(
            String newDisplayName,
            String newIconItemId,
            int newOrder,
            boolean newEnabled,
            long newCapOverride,
            List<String> newIncItems,
            List<String> newIncTags,
            List<String> newExcItems,
            List<String> newExcTags
    ) {
        return new CategoryDefinition(
                id, newDisplayName, translationKey, newIconItemId, newOrder, newEnabled, requiredMod, newCapOverride,
                newIncItems, newIncTags, includeBuiltins, newExcItems, newExcTags, builtinPreset
        );
    }

    public CategoryDefinition withAddedRules(
            List<String> extraIncludeItems,
            List<String> extraIncludeTags,
            List<String> extraExcludeItems,
            List<String> extraExcludeTags
    ) {
        return new CategoryDefinition(
                id, displayName, translationKey, iconItemId, order, enabled, requiredMod, capacityOverride,
                concat(includeItems, extraIncludeItems),
                concat(includeTags, extraIncludeTags),
                includeBuiltins,
                concat(excludeItems, extraExcludeItems),
                concat(excludeTags, extraExcludeTags),
                builtinPreset
        );
    }

    public CategoryDefinition withCapacityOverride(long newCap) {
        return new CategoryDefinition(
                id, displayName, translationKey, iconItemId, order, enabled, requiredMod, newCap,
                includeItems, includeTags, includeBuiltins, excludeItems, excludeTags, builtinPreset
        );
    }

    public CategoryDefinition withEnabled(boolean newEnabled) {
        return new CategoryDefinition(
                id, displayName, translationKey, iconItemId, order, newEnabled, requiredMod, capacityOverride,
                includeItems, includeTags, includeBuiltins, excludeItems, excludeTags, builtinPreset
        );
    }

    public static CategoryDefinition recoveryView() {
        return new CategoryDefinition(
                RECOVERY_ID,
                "",
                "gui.inventorycollections.category.recovery",
                "minecraft:ender_chest",
                Integer.MAX_VALUE,
                true,
                "",
                0L,
                Collections.emptyList(),
                Collections.emptyList(),
                Collections.emptyList(),
                Collections.emptyList(),
                Collections.emptyList(),
                true
        );
    }

    public static List<CategoryDefinition> builtinPresets() {
        List<CategoryDefinition> list = new ArrayList<>();
        list.add(new CategoryDefinition(
                "music_discs", "", "gui.inventorycollections.category.music_discs",
                "minecraft:music_disc_cat", 10, true, "", 0L,
                Collections.emptyList(),
                Collections.singletonList("minecraft:music_discs"),
                Collections.singletonList(BUILTIN_RECORD_ITEM),
                Collections.emptyList(), Collections.emptyList(), true
        ));
        list.add(new CategoryDefinition(
                "enchanted_books", "", "gui.inventorycollections.category.enchanted_books",
                "minecraft:enchanted_book", 20, true, "", 0L,
                Collections.emptyList(), Collections.emptyList(),
                Collections.singletonList(BUILTIN_ENCHANTED_BOOK),
                Collections.emptyList(), Collections.emptyList(), true
        ));
        list.add(new CategoryDefinition(
                "potions", "", "gui.inventorycollections.category.potions",
                "minecraft:potion", 30, true, "", 0L,
                Collections.emptyList(), Collections.emptyList(),
                Collections.singletonList(BUILTIN_POTION_ITEM),
                Collections.emptyList(), Collections.emptyList(), true
        ));
        list.add(new CategoryDefinition(
                "proud_souls", "", "gui.inventorycollections.category.proud_souls",
                "slashblade:proudsoul", 40, true, "slashblade", 0L,
                Arrays.asList(
                        "slashblade:proudsoul",
                        "slashblade:proudsoul_tiny",
                        "slashblade:proudsoul_ingot",
                        "slashblade:proudsoul_sphere",
                        "slashblade:proudsoul_crystal",
                        "slashblade:proudsoul_trapezohedron",
                        "slashblade_useful_addon:soul_crystal",
                        "slashblade_useful_addon:god_soul_crystal",
                        "slashblade_useful_addon:lazy_soul_crystal",
                        "yakumoblade:star_soul_crystal"
                ),
                Collections.singletonList("slashblade:proudsouls"),
                Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), true
        ));
        list.add(new CategoryDefinition(
                "quiver", "", "gui.inventorycollections.category.quiver",
                "minecraft:arrow", 50, true, "", 0L,
                Collections.emptyList(),
                Collections.singletonList("minecraft:arrows"),
                Collections.singletonList(BUILTIN_ARROW_ITEM),
                Collections.emptyList(), Collections.emptyList(), true
        ));
        list.add(new CategoryDefinition(
                "wallet", "", "gui.inventorycollections.category.wallet",
                "minecraft:gold_ingot", 60, true, "", 0L,
                Arrays.asList(
                        "minecraft:gold_ingot",
                        "minecraft:diamond",
                        "minecraft:emerald",
                        "minecraft:netherite_ingot"
                ),
                Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), true
        ));
        return Collections.unmodifiableList(list);
    }

    /**
     * Backward-compatible pipe-delimited config format (server TOML & Version 2 saves).
     * Personal saves in Version 3 use structured CompoundTag NBT so display names may safely contain '|' or ';'.
     */
    public static CategoryDefinition parseConfigSpec(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        String[] parts = raw.split("\\|", -1);
        if (parts.length < 3) return null;
        String id = parts[0].trim().toLowerCase(Locale.ROOT);
        if (!isValidCategoryId(id)) return null;
        String name = parts[1].trim();
        String icon = parts[2].trim();
        int order = parts.length > 3 ? parseInt(parts[3].trim(), 100) : 100;
        long cap = parts.length > 4 ? parseLong(parts[4].trim(), 0L) : 0L;
        List<String> incItems = parts.length > 5 ? splitSemi(parts[5]) : Collections.emptyList();
        List<String> incTags = parts.length > 6 ? splitSemi(parts[6]) : Collections.emptyList();
        List<String> excItems = parts.length > 7 ? splitSemi(parts[7]) : Collections.emptyList();
        List<String> excTags = parts.length > 8 ? splitSemi(parts[8]) : Collections.emptyList();
        return new CategoryDefinition(
                id, name, "", icon, order, true, "", cap,
                incItems, incTags, Collections.emptyList(), excItems, excTags, false
        );
    }

    public String toConfigSpec() {
        return id + "|" + displayName.replace("|", " ").replace(";", " ") + "|" + iconItemId + "|" + order + "|" + capacityOverride
                + "|" + String.join(";", includeItems)
                + "|" + String.join(";", includeTags)
                + "|" + String.join(";", excludeItems)
                + "|" + String.join(";", excludeTags);
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>();
        if (a != null) out.addAll(a);
        if (b != null) out.addAll(b);
        return out;
    }

    private static List<String> splitSemi(String s) {
        if (s == null || s.trim().isEmpty()) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (String tok : s.split(";")) {
            String t = tok.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    private static List<String> normalizeIdList(List<String> raw, boolean stripHash) {
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        Set<String> set = new LinkedHashSet<>();
        for (String item : raw) {
            if (set.size() >= MAX_RULES_PER_LIST) break;
            if (item == null) continue;
            String s = item.trim().toLowerCase(Locale.ROOT);
            if (stripHash && s.startsWith("#")) s = s.substring(1);
            if (isValidResourceId(s)) {
                set.add(s);
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(set));
    }

    private static List<String> normalizeBuiltins(List<String> raw) {
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        Set<String> set = new LinkedHashSet<>();
        for (String b : raw) {
            if (b == null) continue;
            String u = b.trim().toUpperCase(Locale.ROOT);
            if (BUILTIN_RECORD_ITEM.equals(u)
                    || BUILTIN_ENCHANTED_BOOK.equals(u)
                    || BUILTIN_POTION_ITEM.equals(u)
                    || BUILTIN_ARROW_ITEM.equals(u)) {
                set.add(u);
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(set));
    }

    private static int parseInt(String s, int fallback) {
        try { return Integer.parseInt(s); } catch (Exception e) { return fallback; }
    }

    private static long parseLong(String s, long fallback) {
        try { return Long.parseLong(s); } catch (Exception e) { return fallback; }
    }
}
