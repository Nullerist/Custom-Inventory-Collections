package dev.nullerist.invcoll.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java deterministic migration helper for legacy pre-0.4.1 {@code variantId} references
 * inside {@code QuiverPriority} and {@code PlayerVariantCaps}.
 *
 * <p>Pre-0.4.1 builds did not strip empty {@code tag: {}} or empty {@code ForgeCaps: {}} compounds
 * before hashing {@code VariantKey#variantId()}. This helper builds an exact, collision-free
 * mapping from known empty-compound legacy IDs to the canonical normalized ID for each loaded
 * entry. Unmapped entries (e.g. offline/zero-count items or raw {@code itemId} cap rules) are
 * ALWAYS preserved verbatim so no user configuration is silently lost.</p>
 */
public final class VariantIdMigration {
    public static final class MigrationResult<T> {
        public final T value;
        public final int remappedCount;
        public final int preservedUnmappedCount;

        public MigrationResult(T value, int remappedCount, int preservedUnmappedCount) {
            this.value = value;
            this.remappedCount = remappedCount;
            this.preservedUnmappedCount = preservedUnmappedCount;
        }
    }

    private VariantIdMigration() {}

    /**
     * Builds a mapping {@code legacyVariantId -> canonicalVariantId} for every canonical key
     * in {@code canonicalKeys}.
     */
    public static Map<String, String> buildLegacyToCanonicalMap(Collection<VariantKey> canonicalKeys) {
        if (canonicalKeys == null || canonicalKeys.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> map = new HashMap<>();
        for (VariantKey key : canonicalKeys) {
            if (key == null) continue;
            String itemId = key.itemId();
            String nbt = key.canonicalNbt();
            String canonicalId = key.variantId();

            if (nbt.isEmpty()) {
                putLegacy(map, itemId, "{\"tag\":{}}", canonicalId);
                putLegacy(map, itemId, "{\"ForgeCaps\":{}}", canonicalId);
                putLegacy(map, itemId, "{\"ForgeCaps\":{},\"tag\":{}}", canonicalId);
            } else if (nbt.startsWith("{\"tag\":") && !nbt.contains("\"ForgeCaps\":")) {
                String legacyWithEmptyCaps = "{\"ForgeCaps\":{},\"tag\":" + nbt.substring(7);
                putLegacy(map, itemId, legacyWithEmptyCaps, canonicalId);
            } else if (nbt.startsWith("{\"ForgeCaps\":") && !nbt.contains(",\"tag\":") && nbt.endsWith("}")) {
                String legacyWithEmptyTag = nbt.substring(0, nbt.length() - 1) + ",\"tag\":{}}";
                putLegacy(map, itemId, legacyWithEmptyTag, canonicalId);
            }
        }
        return map;
    }

    private static void putLegacy(Map<String, String> map, String itemId, String legacyCanonicalNbt, String canonicalId) {
        String legacyId = VariantKey.computeVariantId(itemId, legacyCanonicalNbt);
        if (!legacyId.equals(canonicalId)) {
            map.putIfAbsent(legacyId, canonicalId);
        }
    }

    /**
     * Returns {@code true} if {@code s} is a 64-character lowercase SHA-256 hex digest.
     */
    public static boolean isVariantIdHash(String s) {
        if (s == null || s.length() != 64) return false;
        for (int i = 0; i < 64; i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) return false;
        }
        return true;
    }

    /**
     * Remaps legacy empty-compound {@code variantId} entries in {@code quiverPriority},
     * preserving relative order, deduplicating collisions, and retaining unmapped IDs verbatim.
     */
    public static MigrationResult<List<String>> migrateQuiverPriority(
            List<String> existing,
            Map<String, String> legacyToCanonical
    ) {
        return migrateQuiverPriority(existing, legacyToCanonical, null);
    }

    public static MigrationResult<List<String>> migrateQuiverPriority(
            List<String> existing,
            Map<String, String> legacyToCanonical,
            Set<String> knownCanonicalIds
    ) {
        if (existing == null || existing.isEmpty()) {
            return new MigrationResult<>(Collections.emptyList(), 0, 0);
        }
        Set<String> out = new LinkedHashSet<>();
        int remapped = 0;
        int unmapped = 0;
        for (String raw : existing) {
            if (raw == null || raw.trim().isEmpty()) continue;
            String id = raw.trim();
            String mapped = (legacyToCanonical == null) ? null : legacyToCanonical.get(id);
            if (mapped != null && !mapped.equals(id)) {
                out.add(mapped);
                remapped++;
            } else {
                out.add(id);
                if (isVariantIdHash(id) && (knownCanonicalIds == null || !knownCanonicalIds.contains(id))) {
                    unmapped++;
                }
            }
        }
        return new MigrationResult<>(new ArrayList<>(out), remapped, unmapped);
    }

    public static MigrationResult<Map<String, Long>> migratePlayerVariantCaps(
            Map<String, Long> existing,
            Map<String, String> legacyToCanonical
    ) {
        return migratePlayerVariantCaps(existing, legacyToCanonical, null);
    }

    /**
     * Remaps legacy empty-compound {@code variantId} keys in {@code playerVariantCaps}.
     * When the canonical key already has a cap, retains {@code Math.min(existingCap, migratedCap)}
     * so stricter user limits are never weakened. Item-ID keys and unmapped hashes are preserved verbatim.
     */
    public static MigrationResult<Map<String, Long>> migratePlayerVariantCaps(
            Map<String, Long> existing,
            Map<String, String> legacyToCanonical,
            Set<String> knownCanonicalIds
    ) {
        if (existing == null || existing.isEmpty()) {
            return new MigrationResult<>(Collections.emptyMap(), 0, 0);
        }
        Map<String, Long> out = new LinkedHashMap<>();
        int remapped = 0;
        int unmapped = 0;
        for (Map.Entry<String, Long> entry : existing.entrySet()) {
            String key = entry.getKey();
            Long val = entry.getValue();
            if (key == null || key.trim().isEmpty() || val == null || val <= 0L) continue;
            String trimmed = key.trim();
            String mapped = (legacyToCanonical == null) ? null : legacyToCanonical.get(trimmed);
            String targetKey = (mapped != null && !mapped.equals(trimmed)) ? mapped : trimmed;
            if (!targetKey.equals(trimmed)) {
                remapped++;
            } else if (isVariantIdHash(trimmed) && (knownCanonicalIds == null || !knownCanonicalIds.contains(trimmed))) {
                unmapped++;
            }
            Long prev = out.get(targetKey);
            out.put(targetKey, prev == null ? val : Math.min(prev, val));
        }
        return new MigrationResult<>(out, remapped, unmapped);
    }
}
