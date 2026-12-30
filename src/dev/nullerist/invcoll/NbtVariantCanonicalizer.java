package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.VariantKey;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.TreeSet;

/**
 * Registry-free canonicalization and {@link VariantKey} derivation for serialized single-item
 * Minecraft {@link CompoundTag} snapshots.
 *
 * <p>Kept independent of {@code Registries} / {@code ForgeRegistries} so server deposit,
 * server reload, client full snapshot, client delta, and isolated JVM {@code CompoundTag}/{@code NbtIo}
 * roundtrip tests all share the exact same canonicalization logic.</p>
 */
public final class NbtVariantCanonicalizer {
    private NbtVariantCanonicalizer() {}

    /**
     * Returns a normalized deep copy of a serialized single-item {@link CompoundTag}:
     * forces {@code Count: 1b} and removes empty {@code tag: {}} / {@code ForgeCaps: {}}
     * compounds so semantically identical items always produce the exact same canonical key.
     */
    public static CompoundTag normalizeSingleStackTag(CompoundTag raw) {
        if (raw == null || raw.m_128456_()) return null;
        CompoundTag copy = raw.m_6426_();
        copy.m_128344_("Count", (byte) 1);
        if (copy.m_128425_("tag", 10) && copy.m_128469_("tag").m_128456_()) {
            copy.m_128473_("tag");
        }
        if (copy.m_128425_("ForgeCaps", 10) && copy.m_128469_("ForgeCaps").m_128456_()) {
            copy.m_128473_("ForgeCaps");
        }
        return copy;
    }

    /**
     * Computes {@link VariantKey} purely from a serialized single-item {@link CompoundTag}
     * without invoking {@code ItemStack.of()} or {@code AttachCapabilitiesEvent}.
     */
    public static VariantKey keyOfSerializedTag(CompoundTag singleTag) {
        CompoundTag norm = normalizeSingleStackTag(singleTag);
        if (norm == null) return null;
        String id = norm.m_128461_("id");
        if (id == null || id.isEmpty() || "minecraft:air".equals(id)) return null;
        CompoundTag extra = new CompoundTag();
        if (norm.m_128425_("tag", 10)) {
            CompoundTag t = norm.m_128469_("tag");
            if (!t.m_128456_()) extra.m_128365_("tag", t);
        }
        if (norm.m_128425_("ForgeCaps", 10)) {
            CompoundTag caps = norm.m_128469_("ForgeCaps");
            if (!caps.m_128456_()) extra.m_128365_("ForgeCaps", caps);
        }
        String canonical = extra.m_128456_() ? "" : canonicalizeTag(extra);
        return new VariantKey(id, canonical);
    }

    public static String canonicalizeTag(Tag tag) {
        if (tag == null) return "";
        if (tag instanceof CompoundTag) {
            CompoundTag ct = (CompoundTag) tag;
            TreeSet<String> sortedKeys = new TreeSet<>(ct.m_128431_());
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (String k : sortedKeys) {
                if (!first) sb.append(',');
                first = false;
                sb.append(quoteKey(k)).append(':').append(canonicalizeTag(ct.m_128423_(k)));
            }
            sb.append('}');
            return sb.toString();
        }
        if (tag instanceof ListTag) {
            ListTag lt = (ListTag) tag;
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
