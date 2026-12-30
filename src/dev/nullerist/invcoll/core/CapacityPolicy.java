package dev.nullerist.invcoll.core;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Checked {@code long} virtual capacity policy for Custom Inventory Collections 0.3.0-alpha.
 *
 * Unified Strictest-Overlap Capacity Rule:
 * 1. Across ALL matching active categories for an item, compute each category's effective cap
 *    (server category override caps any player/definition override; if neither is set, use defaultVariantCap),
 *    then take the **minimum (strictest)** value so overlapping categories can NEVER bypass a lower limit.
 * 2. Specific item / variant overrides (variantId > itemId) apply next:
 *    - If server specifies an explicit override, player can tighten it (min) but NEVER exceed it.
 *    - Otherwise player's personal override (if allowed) applies.
 * 3. Final result is ALWAYS clamped into {@code [MIN_CAP, effectiveServerHardCap]}.
 * Lowering a cap NEVER truncates existing stored stock — it only blocks new deposits until below cap.
 */
public final class CapacityPolicy {
    public static final long DEFAULT_VARIANT_CAP = 1_024L;
    public static final long MIN_CAP = 1L;
    public static final long ABSOLUTE_HARD_CAP = 1_000_000_000L; // 1 billion
    public static final int DEFAULT_MAX_VARIANTS = 4_096;
    public static final int DEFAULT_MAX_CUSTOM_CATEGORIES = 16;
    public static final int MAX_PLAYER_VARIANT_CAPS = 256;
    public static final int MAX_EJECT_STACKS_PER_BATCH = 64;

    public final long defaultVariantCap;
    public final long serverHardCap;
    public final Map<String, Long> categoryCaps;
    public final Map<String, Long> variantCaps;

    public CapacityPolicy(
            long defaultVariantCap,
            long serverHardCap,
            Map<String, Long> categoryCaps,
            Map<String, Long> variantCaps
    ) {
        this.serverHardCap = clamp(serverHardCap, MIN_CAP, ABSOLUTE_HARD_CAP);
        this.defaultVariantCap = clamp(defaultVariantCap, MIN_CAP, this.serverHardCap);
        this.categoryCaps = sanitizeMap(categoryCaps);
        this.variantCaps = sanitizeMap(variantCaps);
    }

    public static CapacityPolicy defaults() {
        return new CapacityPolicy(DEFAULT_VARIANT_CAP, ABSOLUTE_HARD_CAP, Collections.emptyMap(), Collections.emptyMap());
    }

    /**
     * Authoritative unified capacity resolution across ALL matching active categories.
     * Shared identically between server validation and client tooltip rendering.
     */
    public long resolveEffectiveCap(
            List<CategoryDefinition> matchingActiveCategories,
            VariantKey key,
            Map<String, Long> playerVariantCaps,
            boolean allowPlayerCapOverride
    ) {
        long chosen;
        if (matchingActiveCategories == null || matchingActiveCategories.isEmpty()) {
            chosen = defaultVariantCap;
        } else {
            long strictest = Long.MAX_VALUE;
            for (CategoryDefinition c : matchingActiveCategories) {
                if (c == null) continue;
                Long sCat = categoryCaps.get(c.id);
                long dCat = (allowPlayerCapOverride && c.capacityOverride > 0L) ? c.capacityOverride : 0L;
                long effectiveCat;
                if (sCat != null && sCat > 0L) {
                    effectiveCat = (dCat > 0L) ? Math.min(sCat, dCat) : sCat;
                } else if (dCat > 0L) {
                    effectiveCat = dCat;
                } else {
                    effectiveCat = defaultVariantCap;
                }
                if (effectiveCat < strictest) {
                    strictest = effectiveCat;
                }
            }
            chosen = strictest == Long.MAX_VALUE ? defaultVariantCap : strictest;
        }

        // Higher-specificity item/variant overrides (variantId > itemId)
        if (key != null) {
            Long sVar = lookupOverride(variantCaps, key);
            Long pVar = (allowPlayerCapOverride && playerVariantCaps != null)
                    ? lookupOverride(playerVariantCaps, key)
                    : null;
            if (sVar != null && sVar > 0L) {
                chosen = (pVar != null && pVar > 0L) ? Math.min(sVar, pVar) : sVar;
            } else if (pVar != null && pVar > 0L) {
                chosen = pVar;
            }
        }
        return clamp(chosen, MIN_CAP, serverHardCap);
    }

    private static Long lookupOverride(Map<String, Long> map, VariantKey key) {
        if (map == null || map.isEmpty() || key == null) return null;
        Long byVid = map.get(key.variantId());
        if (byVid != null && byVid > 0L) return byVid;
        Long byItem = map.get(key.itemId());
        if (byItem != null && byItem > 0L) return byItem;
        return null;
    }

    /**
     * Backward-compatible single-category helper.
     */
    public long resolveCap(String categoryId, VariantKey key, long categoryDefinitionCapOverride) {
        Long chosen = null;
        if (key != null) {
            chosen = lookupOverride(variantCaps, key);
        }
        if (chosen == null && categoryId != null) {
            Long sCat = categoryCaps.get(categoryId);
            if (sCat != null && sCat > 0L) {
                chosen = (categoryDefinitionCapOverride > 0L) ? Math.min(sCat, categoryDefinitionCapOverride) : sCat;
            }
        }
        if (chosen == null && categoryDefinitionCapOverride > 0L) {
            chosen = categoryDefinitionCapOverride;
        }
        if (chosen == null) {
            chosen = defaultVariantCap;
        }
        return clamp(chosen, MIN_CAP, serverHardCap);
    }

    public static long clamp(long val, long min, long max) {
        if (val < min) return min;
        if (val > max) return max;
        return val;
    }

    private static Map<String, Long> sanitizeMap(Map<String, Long> raw) {
        if (raw == null || raw.isEmpty()) return Collections.emptyMap();
        Map<String, Long> out = new LinkedHashMap<>();
        for (Map.Entry<String, Long> e : raw.entrySet()) {
            if (e.getKey() != null && !e.getKey().trim().isEmpty() && e.getValue() != null && e.getValue() > 0L) {
                out.put(e.getKey().trim(), Math.min(ABSOLUTE_HARD_CAP, e.getValue()));
            }
        }
        return Collections.unmodifiableMap(out);
    }

    public static Map<String, Long> parseOverrides(Iterable<? extends String> lines) {
        Map<String, Long> out = new LinkedHashMap<>();
        if (lines == null) return out;
        for (String line : lines) {
            if (line == null) continue;
            int eq = line.indexOf('=');
            if (eq <= 0 || eq >= line.length() - 1) continue;
            String key = line.substring(0, eq).trim();
            String valStr = line.substring(eq + 1).trim();
            try {
                long v = Long.parseLong(valStr);
                if (!key.isEmpty() && v > 0L) {
                    out.put(key, Math.min(ABSOLUTE_HARD_CAP, v));
                }
            } catch (NumberFormatException ignored) {
                // Skip invalid entries safely without crashing server load.
            }
        }
        return out;
    }
}
