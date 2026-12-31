package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.VariantKey;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.TreeSet;

/**
 * Registry-free canonicalization and {@link VariantKey} derivation for serialized single-item
 * Minecraft 1.21.1 {@link CompoundTag} snapshots ({@code {id, count, components}}).
 *
 * <p>Guarantees that distinct {@code DataComponents} (damage, enchantments, stored enchantments,
 * potion contents, custom data, component removals {@code !ns:id}, and modded components) ALWAYS
 * produce distinct {@link VariantKey}s — never merged by item ID.</p>
 */
public final class NbtVariantCanonicalizer {
    private NbtVariantCanonicalizer() {}

    /**
     * Returns a normalized deep copy of a serialized single-item 1.21.1 {@link CompoundTag}:
     * forces {@code count: 1}, rejects empty/air/missing IDs, and removes an empty
     * {@code components: {}} compound so semantically identical stacks always hash identically.
     */
    public static CompoundTag normalizeSingleStackTag(CompoundTag raw) {
        if (raw == null || raw.isEmpty()) return null;
        String id = raw.getString("id");
        if (id == null || id.isEmpty() || "minecraft:air".equals(id)) return null;
        CompoundTag copy = raw.copy();
        copy.putInt("count", 1);
        copy.remove("Count");
        if (copy.contains("components", Tag.TAG_COMPOUND) && copy.getCompound("components").isEmpty()) {
            copy.remove("components");
        }
        return copy;
    }

    /**
     * Computes {@link VariantKey} purely from a serialized 1.21.1 single-item {@link CompoundTag}
     * without invoking registry decoding. Includes {@code components} AND any unexpected extra
     * top-level fields (other than {@code id} and {@code count}) to prevent silent merging.
     */
    public static VariantKey keyOfSerializedTag(CompoundTag singleTag) {
        CompoundTag norm = normalizeSingleStackTag(singleTag);
        if (norm == null) return null;
        String id = norm.getString("id");
        if (id == null || id.isEmpty() || "minecraft:air".equals(id)) return null;

        CompoundTag extra = new CompoundTag();
        for (String key : norm.getAllKeys()) {
            if ("id".equals(key) || "count".equals(key)) continue;
            Tag val = norm.get(key);
            if (val != null) {
                if ("components".equals(key) && val instanceof CompoundTag ct && ct.isEmpty()) {
                    continue;
                }
                extra.put(key, val);
            }
        }
        String canonical = extra.isEmpty() ? "" : canonicalizeTag(extra);
        return new VariantKey(id, canonical);
    }

    public static String canonicalizeTag(Tag tag) {
        if (tag == null) return "";
        if (tag instanceof CompoundTag ct) {
            TreeSet<String> sortedKeys = new TreeSet<>(ct.getAllKeys());
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (String k : sortedKeys) {
                if (!first) sb.append(',');
                first = false;
                sb.append(quoteKey(k)).append(':').append(canonicalizeTag(ct.get(k)));
            }
            sb.append('}');
            return sb.toString();
        }
        if (tag instanceof ListTag lt) {
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < lt.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(canonicalizeTag(lt.get(i)));
            }
            sb.append(']');
            return sb.toString();
        }
        return tag.toString();
    }

    private static String quoteKey(String k) {
        return "\"" + k.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
