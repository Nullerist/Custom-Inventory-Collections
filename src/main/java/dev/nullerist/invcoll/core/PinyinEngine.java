package dev.nullerist.invcoll.core;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Offline, zero-external-dependency Pinyin matching engine for Custom Inventory Collections 0.4.0-alpha.
 * - Loads bundled {@code assets/inventorycollections/pinyin/han_pinyin.txt} (derived offline from
 *   Unicode / ICU4J 71.1 Han-Latin data + curated polyphone/ü->v overrides; see THIRD_PARTY_NOTICES.txt).
 * - Unlisted characters are NEVER guessed; they remain safely skipped/matched by original text.
 * - Polyphone matching uses polynomial bounded DP: {@code O(hanLen * queryLen * maxReadings)} —
 *   ZERO combinatorial explosion even on long strings of polyphones.
 */
public final class PinyinEngine {
    public static final String RESOURCE_PATH = "assets/inventorycollections/pinyin/han_pinyin.txt";
    private static final int CJK_START = 0x4E00;
    private static final int CJK_END = 0x9FFF;
    private static final int CJK_LEN = CJK_END - CJK_START + 1;

    private static volatile String[][] TABLE = null;
    private static volatile int coveredChars = 0;
    private static volatile long lastLoadTimeMs = 0L;
    private static final Object LOCK = new Object();

    public static final class PinyinProfile {
        public final String[][] syllables;
        public final boolean hasHan;

        public PinyinProfile(String[][] syllables, boolean hasHan) {
            this.syllables = syllables;
            this.hasHan = hasHan;
        }
    }

    private PinyinEngine() {}

    public static void ensureLoaded() {
        if (TABLE != null) return;
        synchronized (LOCK) {
            if (TABLE != null) return;
            long t0 = System.nanoTime();
            String[][] table = new String[CJK_LEN][];
            int count = 0;
            try (InputStream is = PinyinEngine.class.getClassLoader().getResourceAsStream(RESOURCE_PATH)) {
                if (is != null) {
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            int eq = line.indexOf('=');
                            if (eq <= 0 || eq >= line.length() - 1) continue;
                            int cp = Integer.parseInt(line.substring(0, eq).trim(), 16);
                            if (cp < CJK_START || cp > CJK_END) continue;
                            String[] readings = line.substring(eq + 1).trim().split(",");
                            if (readings.length > 0 && !readings[0].isEmpty()) {
                                table[cp - CJK_START] = readings;
                                count++;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                // Leave partial/empty table safely without crashing client
            }
            TABLE = table;
            coveredChars = count;
            lastLoadTimeMs = (System.nanoTime() - t0) / 1_000_000L;
        }
    }

    public static void reload() {
        synchronized (LOCK) {
            TABLE = null;
            coveredChars = 0;
        }
        ensureLoaded();
    }

    public static int coveredCharCount() {
        ensureLoaded();
        return coveredChars;
    }

    public static long lastLoadTimeMs() {
        ensureLoaded();
        return lastLoadTimeMs;
    }

    public static PinyinProfile compile(String text) {
        ensureLoaded();
        if (text == null || text.isEmpty()) {
            return new PinyinProfile(new String[0][], false);
        }
        String[][] tbl = TABLE;
        int len = text.length();
        // Count Han characters first to keep memory compact.
        int hanCount = 0;
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c >= CJK_START && c <= CJK_END && tbl[c - CJK_START] != null) {
                hanCount++;
            }
        }
        if (hanCount == 0) {
            return new PinyinProfile(new String[0][], false);
        }
        String[][] syls = new String[hanCount][];
        int p = 0;
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c >= CJK_START && c <= CJK_END) {
                String[] r = tbl[c - CJK_START];
                if (r != null) {
                    syls[p++] = r;
                }
            }
        }
        return new PinyinProfile(syls, true);
    }

    public static boolean matchesText(String text, String rawToken) {
        if (text == null || text.isEmpty() || !isPinyinQueryToken(rawToken)) {
            return false;
        }
        return matches(compile(text), rawToken);
    }

    public static boolean isPinyinQueryToken(String rawToken) {
        if (rawToken == null) return false;
        String q = rawToken.trim().toLowerCase(Locale.ROOT);
        if (q.length() < 2) return false;
        for (int i = 0; i < q.length(); i++) {
            char c = q.charAt(i);
            if (c < 'a' || c > 'z') return false;
        }
        return true;
    }

    /**
     * Bounded polynomial DP matching full pinyin, syllable initials, or prefix completion
     * starting at ANY Han character position in {@code profile}.
     * Handles polyphones cleanly with ZERO exponential backtracking!
     */
    public static boolean matches(PinyinProfile profile, String rawToken) {
        if (profile == null || !profile.hasHan || !isPinyinQueryToken(rawToken)) {
            return false;
        }
        String q = rawToken.trim().toLowerCase(Locale.ROOT);
        String[][] syls = profile.syllables;
        int n = syls.length;
        int m = q.length();

        for (int start = 0; start < n; start++) {
            // Quick first-char check before allocating DP state.
            if (!anyStartsWith(syls[start], q.charAt(0))) continue;
            boolean[][] visited = new boolean[n - start + 1][m + 1];
            if (dpMatch(syls, start, q, 0, visited)) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyStartsWith(String[] readings, char ch) {
        for (String r : readings) {
            if (!r.isEmpty() && r.charAt(0) == ch) return true;
        }
        return false;
    }

    private static boolean dpMatch(String[][] syls, int idx, String q, int pos, boolean[][] visited) {
        if (pos >= q.length()) {
            return true;
        }
        if (idx >= syls.length) {
            return false;
        }
        int baseIdx = visited.length - 1 - (syls.length - idx);
        if (baseIdx < 0 || baseIdx >= visited.length || visited[baseIdx][pos]) {
            return false;
        }
        visited[baseIdx][pos] = true;

        int remLen = q.length() - pos;
        for (String r : syls[idx]) {
            if (r.isEmpty()) continue;
            // 1. Complete prefix match at end of query (e.g. "qiao" matches "qiaochi", "zuan" matches "zuanshi")
            if (remLen <= r.length() && r.startsWith(q.substring(pos))) {
                return true;
            }
            // 2. Full syllable match (e.g. "qiao" -> advance 4)
            if (remLen >= r.length() && q.startsWith(r, pos)) {
                if (dpMatch(syls, idx + 1, q, pos + r.length(), visited)) {
                    return true;
                }
            }
            // 3. Initial letter match (e.g. "q" -> advance 1)
            if (q.charAt(pos) == r.charAt(0)) {
                if (dpMatch(syls, idx + 1, q, pos + 1, visited)) {
                    return true;
                }
            }
        }
        return false;
    }
}
