package dev.nullerist.invcoll.core;

import java.util.Locale;
import java.util.Set;

/**
 * Pure-Java multi-token bilingual + Pinyin search matcher shared across client
 * {@code ItemSearchIndex}, {@code CollectionCatalog}, and offline unit tests.
 *
 * Match priority tiers:
 * - {@link #TIER_DIRECT} (2): ALL tokens matched localized name, English name, ID, mod namespace, or #tag directly.
 * - {@link #TIER_PINYIN} (1): ALL tokens matched, with at least one via Pinyin full/initials fallback.
 * - {@link #TIER_NONE} (0): Did not match.
 */
public final class SearchMatcher {
    public static final int TIER_NONE = 0;
    public static final int TIER_PINYIN = 1;
    public static final int TIER_DIRECT = 2;

    private SearchMatcher() {}

    public static boolean matchesTokens(
            String localizedName,
            String englishName,
            String itemId,
            Set<String> tags,
            String rawQuery
    ) {
        return scoreMatch(localizedName, englishName, itemId, tags, null, rawQuery) > TIER_NONE;
    }

    public static int scoreMatch(
            String localizedName,
            String englishName,
            String itemId,
            Set<String> tags,
            PinyinEngine.PinyinProfile pinyinProfileOrNull,
            String rawQuery
    ) {
        if (rawQuery == null) return TIER_DIRECT;
        String trimmed = rawQuery.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) return TIER_DIRECT;

        String loc = localizedName == null ? "" : localizedName.toLowerCase(Locale.ROOT);
        String eng = englishName == null ? "" : englishName.toLowerCase(Locale.ROOT);
        String id = itemId == null ? "" : itemId.toLowerCase(Locale.ROOT);

        boolean usedPinyin = false;
        PinyinEngine.PinyinProfile lazyProfile = pinyinProfileOrNull;
        String[] tokens = trimmed.split("\\s+");

        for (String tok : tokens) {
            if (tok.isEmpty()) continue;
            if (tok.startsWith("#")) {
                String tagQuery = tok.substring(1);
                if (tagQuery.isEmpty()) continue;
                boolean hit = false;
                if (tags != null) {
                    for (String t : tags) {
                        if (t.contains(tagQuery)) { hit = true; break; }
                    }
                }
                if (!hit) return TIER_NONE;
                continue;
            }

            // 1. Direct localized / English / ID / namespace / colon-tag match first!
            boolean directHit = loc.contains(tok) || eng.contains(tok) || id.contains(tok);
            if (!directHit && tags != null && tok.contains(":")) {
                for (String t : tags) {
                    if (t.contains(tok)) { directHit = true; break; }
                }
            }
            if (directHit) {
                continue;
            }

            // 2. Pinyin fallback (full pinyin / syllable initials) when token is ASCII alpha >= 2 chars
            if (PinyinEngine.isPinyinQueryToken(tok)) {
                if (lazyProfile == null) {
                    lazyProfile = PinyinEngine.compile(localizedName);
                }
                if (PinyinEngine.matches(lazyProfile, tok)) {
                    usedPinyin = true;
                    continue;
                }
            }
            return TIER_NONE;
        }
        return usedPinyin ? TIER_PINYIN : TIER_DIRECT;
    }
}
