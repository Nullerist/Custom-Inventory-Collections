package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Isolated MC 1.21.1 NBT, DataComponents schema, V4 isolation, chunk sync & dedicated-server
 * bytecode safety test suite (runs without requiring FML LoadingModList bootstrap).
 *
 * <p>Full FML lifecycle (AttachmentType, CustomPacketPayload, Commands, ModConfigSpec, Registries)
 * is additionally verified via isolated {@code ./gradlew runServer}.</p>
 */
class NeoForge1211IntegrationTests {

    @Test
    void dataComponentsNormalizationAndKeyOrderInvariance() {
        CompoundTag bare = new CompoundTag();
        bare.putString("id", "minecraft:arrow");
        bare.putInt("count", 64);

        CompoundTag emptyComp = new CompoundTag();
        emptyComp.putString("id", "minecraft:arrow");
        emptyComp.putInt("count", 1);
        emptyComp.put("components", new CompoundTag());

        VariantKey k1 = NbtVariantCanonicalizer.keyOfSerializedTag(bare);
        VariantKey k2 = NbtVariantCanonicalizer.keyOfSerializedTag(emptyComp);
        assertNotNull(k1);
        assertEquals(k1, k2);
        assertEquals(1, NbtVariantCanonicalizer.normalizeSingleStackTag(bare).getInt("count"));

        CompoundTag orderA = new CompoundTag();
        orderA.putString("id", "minecraft:diamond_sword");
        CompoundTag ca = new CompoundTag();
        ca.putInt("minecraft:damage", 10);
        CompoundTag cda = new CompoundTag();
        cda.putString("b", "2");
        cda.putString("a", "1");
        ca.put("minecraft:custom_data", cda);
        orderA.put("components", ca);

        CompoundTag orderB = new CompoundTag();
        orderB.putString("id", "minecraft:diamond_sword");
        CompoundTag cb = new CompoundTag();
        CompoundTag cdb = new CompoundTag();
        cdb.putString("a", "1");
        cdb.putString("b", "2");
        cb.put("minecraft:custom_data", cdb);
        cb.putInt("minecraft:damage", 10);
        orderB.put("components", cb);

        assertEquals(NbtVariantCanonicalizer.keyOfSerializedTag(orderA), NbtVariantCanonicalizer.keyOfSerializedTag(orderB));
    }

    @Test
    void distinctDataComponentsAndRemovalPatchesNeverMerge() throws Exception {
        // Damage 10 vs 11
        CompoundTag e10 = stackWithComponent("minecraft:elytra", "minecraft:damage", 10);
        CompoundTag e11 = stackWithComponent("minecraft:elytra", "minecraft:damage", 11);
        assertNotEquals(NbtVariantCanonicalizer.keyOfSerializedTag(e10), NbtVariantCanonicalizer.keyOfSerializedTag(e11));

        // Tipped arrow potion contents distinction
        CompoundTag swift = new CompoundTag();
        swift.putString("id", "minecraft:tipped_arrow");
        swift.putInt("count", 1);
        CompoundTag sComp = new CompoundTag();
        CompoundTag sPot = new CompoundTag();
        sPot.putString("potion", "minecraft:swiftness");
        sComp.put("minecraft:potion_contents", sPot);
        swift.put("components", sComp);

        CompoundTag poison = swift.copy();
        poison.getCompound("components").getCompound("minecraft:potion_contents").putString("potion", "minecraft:poison");
        assertNotEquals(NbtVariantCanonicalizer.keyOfSerializedTag(swift), NbtVariantCanonicalizer.keyOfSerializedTag(poison));

        // Component removal patch (!minecraft:attribute_modifiers)
        CompoundTag bareSword = new CompoundTag();
        bareSword.putString("id", "minecraft:iron_sword");
        bareSword.putInt("count", 1);
        CompoundTag patchedSword = bareSword.copy();
        CompoundTag patchComp = new CompoundTag();
        patchComp.put("!minecraft:attribute_modifiers", new CompoundTag());
        patchedSword.put("components", patchComp);
        assertNotEquals(NbtVariantCanonicalizer.keyOfSerializedTag(bareSword), NbtVariantCanonicalizer.keyOfSerializedTag(patchedSword));

        // Modded custom component distinction
        CompoundTag modA = new CompoundTag();
        modA.putString("id", "somemod:blade");
        modA.putInt("count", 1);
        CompoundTag mca = new CompoundTag();
        mca.putInt("somemod:kills", 100);
        modA.put("components", mca);
        CompoundTag modB = modA.copy();
        modB.getCompound("components").putInt("somemod:kills", 101);
        assertNotEquals(NbtVariantCanonicalizer.keyOfSerializedTag(modA), NbtVariantCanonicalizer.keyOfSerializedTag(modB));

        // Binary NbtIo roundtrip preserves exact variantId
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) { NbtIo.write(swift, dos); }
        CompoundTag roundtrip;
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
            roundtrip = NbtIo.read(dis);
        }
        assertEquals(NbtVariantCanonicalizer.keyOfSerializedTag(swift), NbtVariantCanonicalizer.keyOfSerializedTag(roundtrip));
    }

    @Test
    void legacyVersion3AndFutureVersionRefusedVerbatimWithoutOverwrite() {
        CompoundTag legacyV3 = new CompoundTag();
        legacyV3.putInt("Version", 3);
        legacyV3.putString("Marker", "do_not_touch_v3");
        ListTag oldEntries = new ListTag();
        CompoundTag e = new CompoundTag();
        e.putString("ItemId", "minecraft:diamond");
        e.putLong("Count", 123L);
        oldEntries.add(e);
        legacyV3.put("Entries", oldEntries);

        VaultAttachment.PlayerVault refusedV3 = new VaultAttachment.PlayerVault();
        refusedV3.deserializeNBT(null, legacyV3);
        assertTrue(refusedV3.wasLegacySaveRefused());
        assertEquals(0, refusedV3.getLedger().totalVariants());
        CompoundTag reserialized = refusedV3.serializeNBT(null);
        assertEquals(3, reserialized.getInt("Version"));
        assertEquals("do_not_touch_v3", reserialized.getString("Marker"));

        CompoundTag futureV9 = new CompoundTag();
        futureV9.putInt("Version", 9);
        futureV9.putString("FutureTag", "keep_me");
        VaultAttachment.PlayerVault refusedV9 = new VaultAttachment.PlayerVault();
        refusedV9.deserializeNBT(null, futureV9);
        assertTrue(refusedV9.wasLegacySaveRefused());
        assertEquals("keep_me", refusedV9.serializeNBT(null).getString("FutureTag"));
    }

    @Test
    void over64VirtualStockAndChunkedSyncOutOfOrderRace() throws Exception {
        VaultAttachment.PlayerVault vault = new VaultAttachment.PlayerVault();
        CompoundTag arrow = new CompoundTag();
        arrow.putString("id", "minecraft:arrow");
        arrow.putInt("count", 1);
        VariantKey key = NbtVariantCanonicalizer.keyOfSerializedTag(arrow);
        assertNotNull(key);

        for (int i = 0; i < 100; i++) {
            vault.getLedger().deposit(key, arrow, 64L, 1024L, 4096, "quiver");
            VaultLedger.WithdrawResult<CompoundTag> w = vault.getLedger().withdraw(key, 64L, 64L);
            assertEquals(64L, w.taken);
            assertEquals(0L, vault.getLedger().totalItems());
        }
        vault.getLedger().deposit(key, arrow, 5000L, CapacityPolicy.ABSOLUTE_HARD_CAP, 4096, "quiver");
        assertEquals(5000L, vault.getLedger().totalItems());
        assertEquals(64, VaultLedger.splitBoundedBatch(5000L, 64, 64).get(0));

        // Out-of-order chunk reassembly & generation race checks
        CompoundTag syncTag = vault.serializeForNetworkSync(
                CategoryDefinition.builtinPresets(),
                new CapacityPolicy(1024L, CapacityPolicy.ABSOLUTE_HARD_CAP, Map.of(), Map.of()),
                SyncChunkProtocol.MAX_ENTRY_BYTES);
        assertEquals(4, syncTag.getInt("Version"));
        byte[] bytes = VaultAttachment.serializeNbtToBytes(syncTag);
        List<SyncChunkProtocol.Chunk> chunks = SyncChunkProtocol.split(1, bytes);
        SyncChunkProtocol.Assembler asm = new SyncChunkProtocol.Assembler();
        SyncChunkProtocol.Result res = null;
        for (int i = chunks.size() - 1; i >= 0; i--) {
            res = asm.acceptStaged(chunks.get(i), 1000L);
        }
        assertNotNull(res);
        assertTrue(res.isComplete());
        asm.commitSnapshotGeneration(res.generation);
        assertEquals(1, asm.getLastCompletedGeneration());
        assertFalse(asm.canAcceptDelta(0, 1));
        assertTrue(asm.canAcceptDelta(1, 2));
        // Duplicate/stale chunk rejected
        assertEquals(SyncChunkProtocol.Status.REJECTED_STALE_GEN, asm.acceptStaged(chunks.get(0), 1100L).status);
    }

    @Test
    void dedicatedServerBytecodeHasZeroClientReferences() throws Exception {
        Path classesDir = Path.of("build/classes/java/main/dev/nullerist/invcoll");
        assertTrue(Files.isDirectory(classesDir), "Compiled classes dir must exist");
        try (Stream<Path> walk = Files.walk(classesDir)) {
            List<Path> serverClasses = walk
                    .filter(p -> p.toString().endsWith(".class"))
                    .filter(p -> !p.toString().contains("\\client\\") && !p.toString().contains("/client/"))
                    .toList();
            assertFalse(serverClasses.isEmpty());
            for (Path cls : serverClasses) {
                String ascii = new String(Files.readAllBytes(cls), StandardCharsets.ISO_8859_1);
                assertFalse(ascii.contains("net/minecraft/client/"),
                        "Server-reachable class references net.minecraft.client: " + cls);
                assertFalse(ascii.contains("net/neoforged/neoforge/client/"),
                        "Server-reachable class references neoforge.client: " + cls);
                assertFalse(ascii.contains("dev/nullerist/invcoll/client/"),
                        "Server-reachable class references mod client package: " + cls);
            }
        }
    }

    @Test
    void invalidOrAirTagsRejectedByCanonicalizer() {
        assertNull(NbtVariantCanonicalizer.normalizeSingleStackTag(null));
        assertNull(NbtVariantCanonicalizer.normalizeSingleStackTag(new CompoundTag()));
        CompoundTag air = new CompoundTag();
        air.putString("id", "minecraft:air");
        air.putInt("count", 1);
        assertNull(NbtVariantCanonicalizer.normalizeSingleStackTag(air));
        assertNull(NbtVariantCanonicalizer.keyOfSerializedTag(air));
    }

    private static CompoundTag stackWithComponent(String itemId, String compKey, int intVal) {
        CompoundTag st = new CompoundTag();
        st.putString("id", itemId);
        st.putInt("count", 1);
        CompoundTag c = new CompoundTag();
        c.putInt(compKey, intVal);
        st.put("components", c);
        return st;
    }
}
