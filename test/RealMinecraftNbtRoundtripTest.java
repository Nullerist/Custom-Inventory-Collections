import dev.nullerist.invcoll.NbtVariantCanonicalizer;
import dev.nullerist.invcoll.core.VariantIdMigration;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;

/**
 * Isolated real-Minecraft NBT roundtrip verification test (runs against actual MC 1.20.1 CompoundTag & NbtIo
 * classes from the read-only Forge/client SRG jars — no game launch required).
 *
 * Tests:
 * 1. Empty tag:{} and empty ForgeCaps:{} normalization matches bare item identically.
 * 2. Key insertion order independence across nested tag & ForgeCaps compounds.
 * 3. Distinct variant isolation (Potion, StoredEnchantments, Damage, SlashBlade ForgeCaps).
 * 4. 100-round real NbtIo byte serialization -> VaultCapability.deserializeNbtFromBytes -> keyOfSerializedTag stability.
 * 5. Clear-to-0 & re-deposit using real CompoundTag payloads inside VaultLedger.
 */
public class RealMinecraftNbtRoundtripTest {
    private static int passed = 0;

    private static void ok(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
        passed++;
        System.out.println("  PASS: " + msg);
    }

    private static CompoundTag baseItem(String id, byte count) {
        CompoundTag t = new CompoundTag();
        t.m_128359_("id", id);
        t.m_128344_("Count", count);
        return t;
    }

    public static void main(String[] args) throws Exception {
        // 1. Plain vs empty tag:{} vs empty ForgeCaps:{} vs different Count
        CompoundTag bareArrow = baseItem("minecraft:arrow", (byte) 1);
        CompoundTag stack64Arrow = baseItem("minecraft:arrow", (byte) 64);
        CompoundTag emptyTagArrow = baseItem("minecraft:arrow", (byte) 1);
        emptyTagArrow.m_128365_("tag", new CompoundTag());
        CompoundTag emptyCapsArrow = baseItem("minecraft:arrow", (byte) 1);
        emptyCapsArrow.m_128365_("ForgeCaps", new CompoundTag());
        CompoundTag bothEmptyArrow = baseItem("minecraft:arrow", (byte) 32);
        bothEmptyArrow.m_128365_("tag", new CompoundTag());
        bothEmptyArrow.m_128365_("ForgeCaps", new CompoundTag());

        VariantKey kBare = NbtVariantCanonicalizer.keyOfSerializedTag(bareArrow);
        VariantKey k64 = NbtVariantCanonicalizer.keyOfSerializedTag(stack64Arrow);
        VariantKey kEmptyTag = NbtVariantCanonicalizer.keyOfSerializedTag(emptyTagArrow);
        VariantKey kEmptyCaps = NbtVariantCanonicalizer.keyOfSerializedTag(emptyCapsArrow);
        VariantKey kBoth = NbtVariantCanonicalizer.keyOfSerializedTag(bothEmptyArrow);

        ok(kBare != null, "bare arrow key non-null");
        ok(kBare.equals(k64) && kBare.variantId().equals(k64.variantId()), "Count 1 vs 64 produce identical variantId");
        ok(kBare.equals(kEmptyTag) && kBare.variantId().equals(kEmptyTag.variantId()), "empty tag:{} normalized to bare arrow");
        ok(kBare.equals(kEmptyCaps) && kBare.variantId().equals(kEmptyCaps.variantId()), "empty ForgeCaps:{} normalized to bare arrow");
        ok(kBare.equals(kBoth) && kBare.variantId().equals(kBoth.variantId()), "both empty tag:{} & ForgeCaps:{} normalized to bare arrow");

        // Verify normalized CompoundTag actually strips empty compounds
        CompoundTag normBoth = NbtVariantCanonicalizer.normalizeSingleStackTag(bothEmptyArrow);
        ok(!normBoth.m_128441_("tag") && !normBoth.m_128441_("ForgeCaps") && normBoth.m_128445_("Count") == 1,
                "normalizeSingleStackTag strips empty tag/ForgeCaps and forces Count=1b");

        // 2. Non-empty tag & ForgeCaps key insertion order independence
        CompoundTag a = baseItem("minecraft:tipped_arrow", (byte) 1);
        CompoundTag ta = new CompoundTag();
        ta.m_128359_("Potion", "minecraft:healing");
        ta.m_128405_("CustomPotionColor", 16711680);
        a.m_128365_("tag", ta);
        CompoundTag ca = new CompoundTag();
        CompoundTag capInnerA = new CompoundTag();
        capInnerA.m_128405_("z", 2);
        capInnerA.m_128405_("a", 1);
        ca.m_128365_("mod:cap", capInnerA);
        a.m_128365_("ForgeCaps", ca);

        CompoundTag b = baseItem("minecraft:tipped_arrow", (byte) 12);
        CompoundTag cb = new CompoundTag();
        CompoundTag capInnerB = new CompoundTag();
        capInnerB.m_128405_("a", 1);
        capInnerB.m_128405_("z", 2);
        cb.m_128365_("mod:cap", capInnerB);
        b.m_128365_("ForgeCaps", cb);
        CompoundTag tb = new CompoundTag();
        tb.m_128405_("CustomPotionColor", 16711680);
        tb.m_128359_("Potion", "minecraft:healing");
        b.m_128365_("tag", tb);

        VariantKey ka = NbtVariantCanonicalizer.keyOfSerializedTag(a);
        VariantKey kb = NbtVariantCanonicalizer.keyOfSerializedTag(b);
        ok(ka.equals(kb) && ka.variantId().equals(kb.variantId()), "reordered tag + ForgeCaps produce identical variantId");

        // 3. Distinct variants stay isolated
        CompoundTag elytra1 = baseItem("minecraft:elytra", (byte) 1);
        CompoundTag et1 = new CompoundTag(); et1.m_128405_("Damage", 10); elytra1.m_128365_("tag", et1);
        CompoundTag elytra2 = baseItem("minecraft:elytra", (byte) 1);
        CompoundTag et2 = new CompoundTag(); et2.m_128405_("Damage", 11); elytra2.m_128365_("tag", et2);
        ok(!NbtVariantCanonicalizer.keyOfSerializedTag(elytra1).variantId().equals(NbtVariantCanonicalizer.keyOfSerializedTag(elytra2).variantId()),
                "Elytra Damage 10 vs 11 produce distinct variantIds");

        CompoundTag book1 = baseItem("minecraft:enchanted_book", (byte) 1);
        ListTag enchList = new ListTag();
        CompoundTag e1 = new CompoundTag(); e1.m_128359_("id", "minecraft:sharpness"); e1.m_128376_("lvl", (short) 5);
        enchList.add(e1);
        CompoundTag bt1 = new CompoundTag(); bt1.m_128365_("StoredEnchantments", enchList); book1.m_128365_("tag", bt1);
        CompoundTag bookPlain = baseItem("minecraft:enchanted_book", (byte) 1);
        ok(!NbtVariantCanonicalizer.keyOfSerializedTag(book1).variantId().equals(NbtVariantCanonicalizer.keyOfSerializedTag(bookPlain).variantId()),
                "Enchanted book Sharpness V vs bare book produce distinct variantIds");

        CompoundTag sb1 = baseItem("slashblade:slashblade", (byte) 1);
        CompoundTag sbc1 = new CompoundTag();
        CompoundTag parent1 = new CompoundTag();
        parent1.m_128405_("killCount", 100);
        parent1.m_128359_("translationKey", "item.sblegends.kongowood");
        sbc1.m_128365_("Parent", parent1);
        sb1.m_128365_("ForgeCaps", sbc1);

        CompoundTag sb2 = sb1.m_6426_();
        sb2.m_128469_("ForgeCaps").m_128469_("Parent").m_128405_("killCount", 101);
        ok(!NbtVariantCanonicalizer.keyOfSerializedTag(sb1).variantId().equals(NbtVariantCanonicalizer.keyOfSerializedTag(sb2).variantId()),
                "SlashBlade ForgeCaps killCount 100 vs 101 produce distinct variantIds");

        // 4. 100-round real NbtIo byte stream roundtrip + VaultLedger clear-to-0 / re-deposit
        VaultLedger<CompoundTag> ledger = new VaultLedger<>();
        CompoundTag[] samples = new CompoundTag[] { bareArrow, emptyTagArrow, a, elytra1, book1, sb1 };
        String[] refIds = new String[samples.length];
        for (int i = 0; i < samples.length; i++) {
            refIds[i] = NbtVariantCanonicalizer.keyOfSerializedTag(samples[i]).variantId();
        }
        for (int r = 0; r < 100; r++) {
            for (int i = 0; i < samples.length; i++) {
                byte[] wire = serializeWithNbtIo(samples[i]);
                CompoundTag decoded = deserializeWithNbtIo(wire);
                VariantKey dk = NbtVariantCanonicalizer.keyOfSerializedTag(decoded);
                if (dk == null || !dk.variantId().equals(refIds[i])) {
                    throw new AssertionError("round " + r + " NbtIo roundtrip drifted for sample " + i);
                }
                ledger.deposit(dk, NbtVariantCanonicalizer.normalizeSingleStackTag(decoded), 16L, 1024L, 100, "test");
            }
            if (!ledger.isIndexConsistent()) {
                throw new AssertionError("index inconsistent after round " + r);
            }
            for (String vid : refIds) {
                VariantKey k = ledger.findKeyByVariantId(vid);
                if (k != null) {
                    ledger.withdraw(k, 1024L, 1024L);
                }
            }
            if (ledger.totalVariants() != 0 || !ledger.isIndexConsistent()) {
                throw new AssertionError("ledger not cleanly emptied on round " + r);
            }
        }
        ok(true, "100-round real NbtIo CompoundTag roundtrip + VaultLedger clear-to-0/re-deposit stable");

        // 5. Verify exact entry wrapping shape (Category + ItemId + Count + normalized Stack)
        CompoundTag entryTag = new CompoundTag();
        entryTag.m_128359_("Category", "quiver");
        entryTag.m_128359_("ItemId", "minecraft:arrow");
        entryTag.m_128356_("Count", 64L);
        CompoundTag normStack = NbtVariantCanonicalizer.normalizeSingleStackTag(bothEmptyArrow);
        entryTag.m_128365_("Stack", normStack);
        CompoundTag decodedEntry = deserializeWithNbtIo(serializeWithNbtIo(entryTag));
        CompoundTag inner = decodedEntry.m_128469_("Stack");
        ok(!inner.m_128441_("tag") && !inner.m_128441_("ForgeCaps") && inner.m_128445_("Count") == 1,
                "wrapped entry Stack payload stays normalized across NbtIo wire roundtrip");
        ok(NbtVariantCanonicalizer.keyOfSerializedTag(inner).variantId().equals(kBare.variantId()),
                "wrapped entry Stack roundtrip matches bare arrow variantId exactly");

        // 6. Verify ListTag ordering preserved (order matters for lists, e.g. lore/enchants)
        CompoundTag l1 = baseItem("minecraft:paper", (byte) 1);
        CompoundTag lt1 = new CompoundTag();
        ListTag list1 = new ListTag(); list1.add(StringTag.m_129297_("a")); list1.add(StringTag.m_129297_("b"));
        lt1.m_128365_("Lore", list1); l1.m_128365_("tag", lt1);

        CompoundTag l2 = baseItem("minecraft:paper", (byte) 1);
        CompoundTag lt2 = new CompoundTag();
        ListTag list2 = new ListTag(); list2.add(StringTag.m_129297_("b")); list2.add(StringTag.m_129297_("a"));
        lt2.m_128365_("Lore", list2); l2.m_128365_("tag", lt2);
        ok(!NbtVariantCanonicalizer.keyOfSerializedTag(l1).variantId().equals(NbtVariantCanonicalizer.keyOfSerializedTag(l2).variantId()),
                "ListTag element order differences remain distinct");

        // 7. Real MC CompoundTag legacy empty-tag -> canonical VariantIdMigration roundtrip
        String legacyArrowHash = VariantKey.computeVariantId("minecraft:arrow", NbtVariantCanonicalizer.canonicalizeTag(wrapExtraEmptyTag()));
        VariantKey canonicalArrowKey = NbtVariantCanonicalizer.keyOfSerializedTag(bareArrow);
        java.util.Map<String, String> migMap = VariantIdMigration.buildLegacyToCanonicalMap(java.util.Collections.singletonList(canonicalArrowKey));
        ok(canonicalArrowKey.variantId().equals(migMap.get(legacyArrowHash)),
                "real CompoundTag empty-tag legacy hash remaps cleanly to canonical arrow variantId");

        System.out.println("ALL " + passed + " REAL-MC NBT ROUNDTRIP TESTS PASSED!");
    }

    private static CompoundTag wrapExtraEmptyTag() {
        CompoundTag extra = new CompoundTag();
        extra.m_128365_("tag", new CompoundTag());
        return extra;
    }

    private static byte[] serializeWithNbtIo(CompoundTag tag) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(256);
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            NbtIo.m_128941_(tag, dos);
        }
        return baos.toByteArray();
    }

    private static CompoundTag deserializeWithNbtIo(byte[] bytes) throws Exception {
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(bytes))) {
            return NbtIo.m_128934_(dis, new net.minecraft.nbt.NbtAccounter(32768L));
        }
    }
}
