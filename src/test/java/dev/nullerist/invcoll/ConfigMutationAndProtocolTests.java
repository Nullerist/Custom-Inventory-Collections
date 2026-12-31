package dev.nullerist.invcoll;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.ConfigMutationClientState;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import dev.nullerist.invcoll.core.VaultRateLimiter;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real NeoForge 1.21.1 StreamCodec wire tests, end-to-end VaultActionHandler.executeConfigMutation
 * tests, ConfigMutationClientState tests, and bilingual / Screen.render static audit tests.
 */
class ConfigMutationAndProtocolTests {

    private static RegistryFriendlyByteBuf newBuf() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
    }

    private static CategoryMutationService.MutationPolicy defaultPolicy(boolean slashBladeLoaded) {
        return new CategoryMutationService.MutationPolicy(
                CategoryDefinition.builtinPresets(),
                CapacityPolicy.defaults(),
                true,
                true,
                16,
                CapacityPolicy.ABSOLUTE_HARD_CAP,
                SyncChunkProtocol.MAX_ENTRY_BYTES,
                mod -> "slashblade".equals(mod) && slashBladeLoaded
        );
    }

    private static C2SConfigMutationPayload wireRoundtrip(C2SConfigMutationPayload in) {
        RegistryFriendlyByteBuf buf = newBuf();
        C2SConfigMutationPayload.STREAM_CODEC.encode(buf, in);
        C2SConfigMutationPayload out = C2SConfigMutationPayload.STREAM_CODEC.decode(buf);
        assertEquals(0, buf.readableBytes(), "C2SConfigMutationPayload must consume all bytes");
        buf.release();
        return out;
    }

    private static S2CConfigMutationAckPayload wireRoundtrip(S2CConfigMutationAckPayload in) {
        RegistryFriendlyByteBuf buf = newBuf();
        S2CConfigMutationAckPayload.STREAM_CODEC.encode(buf, in);
        S2CConfigMutationAckPayload out = S2CConfigMutationAckPayload.STREAM_CODEC.decode(buf);
        assertEquals(0, buf.readableBytes(), "S2CConfigMutationAckPayload must consume all bytes");
        buf.release();
        return out;
    }

    // ---------------- 1. Real StreamCodec wire roundtrip & bounds tests ----------------

    @Test
    void streamCodecRoundtripForAllPayloads() {
        // C2SConfigMutationPayload: empty ID create with Chinese display name
        C2SConfigMutationPayload createCn = C2SConfigMutationPayload.createOrUpdate(
                42, true, "", "矿石收藏", "minecraft:diamond", 0, true, 2048L,
                List.of("minecraft:diamond", "minecraft:iron_ingot"),
                List.of("c:ores"),
                List.of("minecraft:dirt"),
                List.of("minecraft:logs")
        );
        C2SConfigMutationPayload decodedCreate = wireRoundtrip(createCn);
        assertEquals(42, decodedCreate.requestId());
        assertEquals(C2SConfigMutationPayload.OP_CREATE_CATEGORY, decodedCreate.opCode());
        assertEquals("", decodedCreate.categoryId());
        assertEquals("矿石收藏", decodedCreate.displayName());
        assertEquals("minecraft:diamond", decodedCreate.iconItemId());
        assertEquals(2048L, decodedCreate.capValue());
        assertEquals(List.of("minecraft:diamond", "minecraft:iron_ingot"), decodedCreate.incItems());
        assertEquals(List.of("c:ores"), decodedCreate.incTags());
        assertEquals(List.of("minecraft:dirt"), decodedCreate.excItems());
        assertEquals(List.of("minecraft:logs"), decodedCreate.excTags());

        // C2SConfigMutationPayload: 128-char item ID on OP_SET_VARIANT_CAP
        String longId = "modid:" + "a".repeat(122);
        assertEquals(128, longId.length());
        C2SConfigMutationPayload decodedCap = wireRoundtrip(C2SConfigMutationPayload.setVariantCap(7, longId, 999L));
        assertEquals(longId, decodedCap.categoryId());
        assertEquals(999L, decodedCap.capValue());

        // C2SConfigMutationPayload: batchCaps preserves empty keys & negative values for strict handler rejection
        Map<String, Long> badBatch = new LinkedHashMap<>();
        badBatch.put("", 10L);
        badBatch.put("minecraft:diamond", -5L);
        C2SConfigMutationPayload decodedBatch = wireRoundtrip(C2SConfigMutationPayload.batchCaps(8, badBatch));
        assertEquals(2, decodedBatch.batchCaps().size());
        assertTrue(decodedBatch.batchCaps().containsKey(""));
        assertEquals(-5L, decodedBatch.batchCaps().get("minecraft:diamond"));

        // C2SConfigMutationPayload: quiverPriority uses requestId == 0
        String vid = "a".repeat(64);
        C2SConfigMutationPayload decodedQuiver = wireRoundtrip(C2SConfigMutationPayload.quiverPriority(vid, 1, true));
        assertEquals(0, decodedQuiver.requestId());
        assertEquals(vid, decodedQuiver.categoryId());
        assertTrue(decodedQuiver.enabled());

        // S2CConfigMutationAckPayload: ok & failure
        S2CConfigMutationAckPayload ackOk = wireRoundtrip(new S2CConfigMutationAckPayload(
                42, C2SConfigMutationPayload.OP_CREATE_CATEGORY, true, "cat_12345678",
                "cmd.inventorycollections.cat.added", List.of("cat_12345678"), 3));
        assertEquals(42, ackOk.requestId());
        assertTrue(ackOk.ok());
        assertEquals("cat_12345678", ackOk.categoryId());
        assertEquals(List.of("cat_12345678"), ackOk.messageArgs());
        assertEquals(3, ackOk.syncGeneration());

        S2CConfigMutationAckPayload ackFail = wireRoundtrip(new S2CConfigMutationAckPayload(
                43, C2SConfigMutationPayload.OP_UPDATE_CATEGORY, false, "",
                "cmd.inventorycollections.cat.not_found", List.of("missing_id"), 3));
        assertFalse(ackFail.ok());
        assertEquals("cmd.inventorycollections.cat.not_found", ackFail.messageKey());

        // C2SVaultActionPayload
        RegistryFriendlyByteBuf b1 = newBuf();
        C2SVaultActionPayload act = new C2SVaultActionPayload(1, 5, "wallet", vid, 12, true);
        C2SVaultActionPayload.STREAM_CODEC.encode(b1, act);
        assertEquals(act, C2SVaultActionPayload.STREAM_CODEC.decode(b1));
        b1.release();

        // S2CVaultSyncChunkPayload
        RegistryFriendlyByteBuf b2 = newBuf();
        byte[] chunkBytes = new byte[]{1, 2, 3, 4, 5};
        S2CVaultSyncChunkPayload chunk = new S2CVaultSyncChunkPayload(2, 0, 1, 5, chunkBytes);
        S2CVaultSyncChunkPayload.STREAM_CODEC.encode(b2, chunk);
        S2CVaultSyncChunkPayload chunkOut = S2CVaultSyncChunkPayload.STREAM_CODEC.decode(b2);
        assertEquals(2, chunkOut.generation());
        assertArrayEquals(chunkBytes, chunkOut.payload());
        b2.release();

        // S2CVaultDeltaPayload
        RegistryFriendlyByteBuf b3 = newBuf();
        byte[] nbtBytes = new byte[]{10, 0, 0};
        S2CVaultDeltaPayload delta = new S2CVaultDeltaPayload(2, 3, vid, 64L, "minecraft:arrow", "quiver", nbtBytes);
        S2CVaultDeltaPayload.STREAM_CODEC.encode(b3, delta);
        S2CVaultDeltaPayload deltaOut = S2CVaultDeltaPayload.STREAM_CODEC.decode(b3);
        assertEquals(64L, deltaOut.newCount());
        assertArrayEquals(nbtBytes, deltaOut.stackNbtBytes());
        b3.release();
    }

    @Test
    void streamCodecStrictlyRejectsOversizedOrNegativeBounds() {
        // Negative & oversized rule list length
        for (int badN : new int[]{-1, CategoryDefinition.MAX_RULES_PER_LIST + 1}) {
            RegistryFriendlyByteBuf buf = newBuf();
            buf.writeVarInt(1); // reqId
            buf.writeVarInt(C2SConfigMutationPayload.OP_CREATE_CATEGORY);
            buf.writeUtf("", C2SConfigMutationPayload.MAX_ID_LEN);
            buf.writeUtf("Test", C2SConfigMutationPayload.MAX_NAME_WIRE_LEN);
            buf.writeUtf("minecraft:chest", C2SConfigMutationPayload.MAX_ID_LEN);
            buf.writeVarInt(0);
            buf.writeBoolean(true);
            buf.writeVarLong(0L);
            buf.writeVarInt(badN); // bad incItems length
            assertThrows(IllegalArgumentException.class, () -> C2SConfigMutationPayload.STREAM_CODEC.decode(buf));
            buf.release();
        }

        // Oversized batchCaps count
        RegistryFriendlyByteBuf badCapBuf = newBuf();
        badCapBuf.writeVarInt(1);
        badCapBuf.writeVarInt(C2SConfigMutationPayload.OP_BATCH_SET_VARIANT_CAPS);
        badCapBuf.writeUtf("", C2SConfigMutationPayload.MAX_ID_LEN);
        badCapBuf.writeUtf("", C2SConfigMutationPayload.MAX_NAME_WIRE_LEN);
        badCapBuf.writeUtf("minecraft:chest", C2SConfigMutationPayload.MAX_ID_LEN);
        badCapBuf.writeVarInt(0);
        badCapBuf.writeBoolean(true);
        badCapBuf.writeVarLong(0L);
        badCapBuf.writeVarInt(0);
        badCapBuf.writeVarInt(0);
        badCapBuf.writeVarInt(0);
        badCapBuf.writeVarInt(0);
        badCapBuf.writeVarInt(CapacityPolicy.MAX_PLAYER_VARIANT_CAPS + 1);
        assertThrows(IllegalArgumentException.class, () -> C2SConfigMutationPayload.STREAM_CODEC.decode(badCapBuf));
        badCapBuf.release();

        // Oversized ack messageArgs (> 4)
        RegistryFriendlyByteBuf badAckBuf = newBuf();
        badAckBuf.writeVarInt(1);
        badAckBuf.writeVarInt(1);
        badAckBuf.writeBoolean(true);
        badAckBuf.writeUtf("", S2CConfigMutationAckPayload.MAX_ARG_LEN);
        badAckBuf.writeUtf("key", S2CConfigMutationAckPayload.MAX_ARG_LEN);
        badAckBuf.writeVarInt(S2CConfigMutationAckPayload.MAX_MESSAGE_ARGS + 1);
        assertThrows(IllegalArgumentException.class, () -> S2CConfigMutationAckPayload.STREAM_CODEC.decode(badAckBuf));
        badAckBuf.release();

        // Oversized sync chunk (> MAX_CHUNK_BYTES)
        RegistryFriendlyByteBuf badChunkBuf = newBuf();
        S2CVaultSyncChunkPayload huge = new S2CVaultSyncChunkPayload(1, 0, 1,
                SyncChunkProtocol.MAX_CHUNK_BYTES + 1, new byte[SyncChunkProtocol.MAX_CHUNK_BYTES + 1]);
        assertThrows(IllegalArgumentException.class, () -> S2CVaultSyncChunkPayload.STREAM_CODEC.encode(badChunkBuf, huge));
        badChunkBuf.release();
    }

    // ---------------- 2. End-to-end VaultActionHandler.executeConfigMutation tests ----------------

    private record DispatchResult(
            CategoryMutationService.MutationResult result,
            S2CConfigMutationAckPayload ack,
            int syncCount
    ) {}

    private static DispatchResult dispatch(
            UUID pid,
            boolean aliveAndNonSpec,
            VaultAttachment.PlayerVault vault,
            CategoryMutationService.MutationPolicy policy,
            C2SConfigMutationPayload rawPkt,
            VaultRateLimiter rl,
            long nowMs,
            AtomicInteger gen
    ) {
        // Real wire encode/decode before calling handler
        C2SConfigMutationPayload pkt = wireRoundtrip(rawPkt);
        int[] syncs = {0};
        S2CConfigMutationAckPayload[] ackHolder = new S2CConfigMutationAckPayload[1];
        CategoryMutationService.MutationResult res = VaultActionHandler.executeConfigMutation(
                pid, aliveAndNonSpec, vault, policy, pkt, nowMs, rl,
                () -> { syncs[0]++; gen.incrementAndGet(); },
                gen::get,
                k -> Component.literal(k == null ? "?" : k.itemId()),
                r -> {},
                ack -> ackHolder[0] = wireRoundtrip(ack)
        );
        return new DispatchResult(res, ackHolder[0], syncs[0]);
    }

    @Test
    void emptyCreateIdGeneratesUniqueStableIdsWithoutOverwrite() {
        UUID pid = UUID.randomUUID();
        VaultAttachment.PlayerVault vault = new VaultAttachment.PlayerVault();
        CategoryMutationService.MutationPolicy policy = defaultPolicy(false);
        VaultRateLimiter rl = new VaultRateLimiter();
        AtomicInteger gen = new AtomicInteger(0);

        // English name
        var d1 = dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.createOrUpdate(1, true, "", "Building Blocks", "minecraft:stone", 0, true, 0L,
                        List.of("minecraft:stone"), List.of(), List.of(), List.of()), rl, 1000L, gen);
        assertTrue(d1.result.ok);
        assertEquals("building_blocks", d1.result.resolvedCategoryId);
        assertNotEquals("custom_tmp", d1.result.resolvedCategoryId);
        assertEquals(1, d1.ack.requestId());
        assertTrue(d1.ack.ok());
        assertEquals(1, d1.syncCount);

        // Duplicate English name -> _2 without overwrite
        var d2 = dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.createOrUpdate(2, true, "", "Building Blocks", "minecraft:oak_planks", 0, true, 0L,
                        List.of("minecraft:oak_planks"), List.of(), List.of(), List.of()), rl, 1050L, gen);
        assertTrue(d2.result.ok);
        assertEquals("building_blocks_2", d2.result.resolvedCategoryId);
        assertEquals("minecraft:stone", vault.getCustomCategory("building_blocks").iconItemId);
        assertEquals("minecraft:oak_planks", vault.getCustomCategory("building_blocks_2").iconItemId);

        // Chinese name -> cat_<8hex>
        var cn1 = dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.createOrUpdate(3, true, "", "矿石收藏", "minecraft:diamond", 0, true, 0L,
                        List.of("minecraft:diamond"), List.of(), List.of(), List.of()), rl, 1100L, gen);
        assertTrue(cn1.result.ok);
        String cnId1 = cn1.result.resolvedCategoryId;
        assertTrue(cnId1.matches("cat_[0-9a-f]{8}"), "Expected cat_<8hex>, got: " + cnId1);
        assertEquals("矿石收藏", vault.getCustomCategory(cnId1).displayName);

        // Duplicate Chinese name -> _2 without overwrite
        var cn2 = dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.createOrUpdate(4, true, "", "矿石收藏", "minecraft:emerald", 0, true, 0L,
                        List.of("minecraft:emerald"), List.of(), List.of(), List.of()), rl, 1150L, gen);
        assertTrue(cn2.result.ok);
        assertEquals(cnId1 + "_2", cn2.result.resolvedCategoryId);
        assertEquals("minecraft:diamond", vault.getCustomCategory(cnId1).iconItemId);
        assertEquals("minecraft:emerald", vault.getCustomCategory(cnId1 + "_2").iconItemId);

        // Name colliding with preset "Quiver" -> quiver_2; preset untouched
        var qDup = dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.createOrUpdate(5, true, "", "Quiver", "minecraft:bow", 0, true, 0L,
                        List.of("minecraft:bow"), List.of(), List.of(), List.of()), rl, 1200L, gen);
        assertTrue(qDup.result.ok);
        assertEquals("quiver_2", qDup.result.resolvedCategoryId);
        assertNull(vault.getCustomCategory("quiver"));

        // Explicit CREATE with existing custom ID generates unique suffix instead of overwriting
        var exDup = dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.createOrUpdate(6, true, "building_blocks", "Building Copy", "minecraft:cobblestone", 0, true, 0L,
                        List.of("minecraft:cobblestone"), List.of(), List.of(), List.of()), rl, 1250L, gen);
        assertTrue(exDup.result.ok);
        assertNotEquals("building_blocks", exDup.result.resolvedCategoryId);
        assertEquals("minecraft:stone", vault.getCustomCategory("building_blocks").iconItemId);
    }

    @Test
    void createAndUpdateStrictlyRejectInvalidRecoveryPresetAndNonExistentIds() {
        UUID pid = UUID.randomUUID();
        VaultAttachment.PlayerVault vault = new VaultAttachment.PlayerVault();
        CategoryMutationService.MutationPolicy policy = defaultPolicy(false);
        VaultRateLimiter rl = new VaultRateLimiter();
        AtomicInteger gen = new AtomicInteger(0);

        // Rejected CREATEs
        String[][] badCreates = {
                {"_recovery", "Rec", "cmd.inventorycollections.cat.bad_id"},
                {"quiver", "Steal Quiver", "cmd.inventorycollections.cat.bad_id"},
                {"BAD!", "Invalid", "cmd.inventorycollections.cat.bad_id"},
                {"", "   ", "gui.inventorycollections.editor.need_name"}
        };
        int req = 10;
        for (String[] tc : badCreates) {
            var d = dispatch(pid, true, vault, policy,
                    C2SConfigMutationPayload.createOrUpdate(req++, true, tc[0], tc[1], "minecraft:chest", 0, true, 0L,
                            List.of(), List.of(), List.of(), List.of()), rl, 1000L + req * 50L, gen);
            assertFalse(d.result.ok);
            assertEquals(tc[2], d.result.messageKey);
            assertFalse(d.ack.ok());
            assertEquals(0, d.syncCount);
        }
        assertEquals(0, vault.getCustomCategoryMap().size());

        // Rejected UPDATEs
        String[][] badUpdates = {
                {"", "Empty", "cmd.inventorycollections.cat.bad_id"},
                {"_recovery", "Rec", "cmd.inventorycollections.cat.bad_id"},
                {"BAD!", "Bad", "cmd.inventorycollections.cat.bad_id"},
                {"nonexistent_id", "Ghost", "cmd.inventorycollections.cat.not_found"},
                {"proud_souls", "Hidden Preset", "cmd.inventorycollections.cat.not_found"}
        };
        for (String[] tc : badUpdates) {
            var d = dispatch(pid, true, vault, policy,
                    C2SConfigMutationPayload.createOrUpdate(req++, false, tc[0], tc[1], "minecraft:chest", 0, true, 0L,
                            List.of(), List.of(), List.of(), List.of()), rl, 1000L + req * 50L, gen);
            assertFalse(d.result.ok);
            assertEquals(tc[2], d.result.messageKey);
            assertFalse(d.ack.ok());
            assertEquals(0, d.syncCount);
        }
        assertEquals(0, vault.getCustomCategoryMap().size());

        // Legitimate preset UPDATE ("wallet") preserves builtinPreset & translationKey
        var upPreset = dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.createOrUpdate(req++, false, "wallet", "My Wallet", "minecraft:emerald", 60, true, 4096L,
                        List.of("minecraft:diamond", "minecraft:emerald"), List.of(), List.of("minecraft:dirt"), List.of()),
                rl, 3000L, gen);
        assertTrue(upPreset.result.ok);
        assertEquals("wallet", upPreset.result.resolvedCategoryId);
        CategoryDefinition storedWallet = vault.getCustomCategory("wallet");
        assertNotNull(storedWallet);
        assertTrue(storedWallet.builtinPreset);
        assertEquals("gui.inventorycollections.category.wallet", storedWallet.translationKey);
        assertEquals("My Wallet", storedWallet.displayName);
    }

    @Test
    void malformedRequestsPermissionsAndRateLimitsRejectedWithoutExceptionsOrPartialMutations() {
        UUID pid = UUID.randomUUID();
        VaultAttachment.PlayerVault vault = new VaultAttachment.PlayerVault();
        CategoryMutationService.MutationPolicy policy = defaultPolicy(false);
        VaultRateLimiter rl = new VaultRateLimiter();
        AtomicInteger gen = new AtomicInteger(0);

        // Bad iconItemId (#tag or invalid RL)
        assertEquals("cmd.inventorycollections.cat.bad_rl",
                dispatch(pid, true, vault, policy,
                        C2SConfigMutationPayload.createOrUpdate(1, true, "", "IconFail", "#minecraft:logs", 0, true, 0L,
                                List.of(), List.of(), List.of(), List.of()), rl, 1000L, gen).result.messageKey);
        assertEquals("cmd.inventorycollections.cat.bad_rl",
                dispatch(pid, true, vault, policy,
                        C2SConfigMutationPayload.createOrUpdate(2, true, "", "IconFail2", "not_a_rl", 0, true, 0L,
                                List.of(), List.of(), List.of(), List.of()), rl, 1050L, gen).result.messageKey);

        // Bad rule IDs (#tag in incItems, bad format)
        assertEquals("cmd.inventorycollections.cat.bad_rl",
                dispatch(pid, true, vault, policy,
                        C2SConfigMutationPayload.createOrUpdate(3, true, "", "BadRule", "minecraft:chest", 0, true, 0L,
                                List.of("#minecraft:logs"), List.of(), List.of(), List.of()), rl, 1100L, gen).result.messageKey);

        // > MAX_TOTAL_RULES (256)
        List<String> list128a = new ArrayList<>();
        List<String> list128b = new ArrayList<>();
        for (int i = 0; i < 128; i++) {
            list128a.add("minecraft:item_" + i);
            list128b.add("minecraft:tag_" + i);
        }
        assertEquals("cmd.inventorycollections.cat.rule_limit",
                dispatch(pid, true, vault, policy,
                        C2SConfigMutationPayload.createOrUpdate(4, true, "", "TooManyRules", "minecraft:chest", 0, true, 0L,
                                list128a, list128b, List.of("minecraft:extra"), List.of()), rl, 1150L, gen).result.messageKey);

        // Negative capValue
        assertEquals("cmd.inventorycollections.malformed_packet",
                dispatch(pid, true, vault, policy,
                        C2SConfigMutationPayload.createOrUpdate(5, true, "", "NegCap", "minecraft:chest", 0, true, -10L,
                                List.of(), List.of(), List.of(), List.of()), rl, 1200L, gen).result.messageKey);

        // Atomic rejection of batchCaps with one bad entry (zero partial changes)
        Map<String, Long> mixedBatch = new LinkedHashMap<>();
        mixedBatch.put("minecraft:diamond", 500L);
        mixedBatch.put("minecraft:emerald", -1L);
        var bRes = dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.batchCaps(6, mixedBatch), rl, 1250L, gen);
        assertFalse(bRes.result.ok);
        assertEquals("cmd.inventorycollections.malformed_packet", bRes.result.messageKey);
        assertTrue(vault.getPlayerVariantCaps().isEmpty(), "batchCaps failure must not partially mutate vault");

        // Unknown opCode
        assertEquals("cmd.inventorycollections.malformed_packet",
                dispatch(pid, true, vault, policy,
                        new C2SConfigMutationPayload(7, 99, "", "", "minecraft:chest", 0, true, 0L,
                                List.of(), List.of(), List.of(), List.of(), Map.of()), rl, 1300L, gen).result.messageKey);

        // Negative requestId rejected without ack
        var negReq = dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.deleteOrReset(-5, "wallet"), rl, 1350L, gen);
        assertFalse(negReq.result.ok);
        assertNull(negReq.ack);

        // Reorder delta == 0 rejected
        assertEquals("cmd.inventorycollections.cat.bad_id",
                dispatch(pid, true, vault, policy,
                        C2SConfigMutationPayload.reorder(8, "wallet", 0), rl, 1400L, gen).result.messageKey);

        // Dead / spectator player rejected with negative ack
        var dead = dispatch(pid, false, vault, policy,
                C2SConfigMutationPayload.createOrUpdate(9, true, "", "Dead", "minecraft:chest", 0, true, 0L,
                        List.of(), List.of(), List.of(), List.of()), rl, 1450L, gen);
        assertFalse(dead.result.ok);
        assertFalse(dead.ack.ok());

        // Permission disabled
        CategoryMutationService.MutationPolicy noCustom = new CategoryMutationService.MutationPolicy(
                CategoryDefinition.builtinPresets(), CapacityPolicy.defaults(),
                false, false, 0, CapacityPolicy.ABSOLUTE_HARD_CAP, SyncChunkProtocol.MAX_ENTRY_BYTES, m -> false);
        assertEquals("cmd.inventorycollections.cat.disabled",
                dispatch(pid, true, vault, noCustom,
                        C2SConfigMutationPayload.createOrUpdate(10, true, "", "Blocked", "minecraft:chest", 0, true, 0L,
                                List.of(), List.of(), List.of(), List.of()), rl, 1500L, gen).result.messageKey);
        assertEquals("cmd.inventorycollections.cat.cap_disabled",
                dispatch(pid, true, vault, noCustom,
                        C2SConfigMutationPayload.setVariantCap(11, "minecraft:diamond", 100L), rl, 1550L, gen).result.messageKey);

        // maxCategoriesPerPlayer enforced
        CategoryMutationService.MutationPolicy limitOne = new CategoryMutationService.MutationPolicy(
                CategoryDefinition.builtinPresets(), CapacityPolicy.defaults(),
                true, true, 1, CapacityPolicy.ABSOLUTE_HARD_CAP, SyncChunkProtocol.MAX_ENTRY_BYTES, m -> false);
        assertTrue(dispatch(pid, true, vault, limitOne,
                C2SConfigMutationPayload.createOrUpdate(12, true, "", "First", "minecraft:chest", 0, true, 0L,
                        List.of(), List.of(), List.of(), List.of()), rl, 1600L, gen).result.ok);
        assertEquals("cmd.inventorycollections.cat.limit",
                dispatch(pid, true, vault, limitOne,
                        C2SConfigMutationPayload.createOrUpdate(13, true, "", "Second", "minecraft:chest", 0, true, 0L,
                                List.of(), List.of(), List.of(), List.of()), rl, 1650L, gen).result.messageKey);

        // Rate limiter exhaustion
        VaultRateLimiter tightRl = new VaultRateLimiter();
        for (int i = 0; i < 40; i++) tightRl.allowAction(pid, 5000L);
        var limited = dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.createOrUpdate(14, true, "", "Spam", "minecraft:chest", 0, true, 0L,
                        List.of(), List.of(), List.of(), List.of()), tightRl, 5000L, gen);
        assertFalse(limited.result.ok);
        assertEquals("msg.inventorycollections.deposit_all_cooldown", limited.result.messageKey);
        assertFalse(limited.ack.ok());
    }

    @Test
    void deleteKeepsItemsAndV4RoundtripAndBatchOperationsWork() {
        UUID pid = UUID.randomUUID();
        VaultAttachment.PlayerVault vault = new VaultAttachment.PlayerVault();
        CategoryMutationService.MutationPolicy policy = defaultPolicy(false);
        VaultRateLimiter rl = new VaultRateLimiter();
        AtomicInteger gen = new AtomicInteger(0);

        // Create custom category and deposit matching item into ledger
        var created = dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.createOrUpdate(1, true, "", "Gems", "minecraft:amethyst_shard", 0, true, 0L,
                        List.of("minecraft:amethyst_shard"), List.of(), List.of(), List.of()), rl, 1000L, gen);
        assertTrue(created.result.ok);
        String catId = created.result.resolvedCategoryId;

        CompoundTag gemTag = new CompoundTag();
        gemTag.putString("id", "minecraft:amethyst_shard");
        gemTag.putInt("count", 1);
        VariantKey gemKey = NbtVariantCanonicalizer.keyOfSerializedTag(gemTag);
        assertNotNull(gemKey);
        vault.getLedger().deposit(gemKey, gemTag, 128L, 1024L, 4096, catId);

        // Reorder & batchCaps
        assertTrue(dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.reorder(2, catId, -1), rl, 1050L, gen).result.ok);
        assertTrue(dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.batchCaps(3, Map.of("minecraft:amethyst_shard", 2048L)), rl, 1100L, gen).result.ok);
        assertEquals(2048L, vault.getPlayerVariantCaps().get("minecraft:amethyst_shard"));

        // Delete category -> stored items remain safe in ledger
        var deleted = dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.deleteOrReset(4, catId), rl, 1150L, gen);
        assertTrue(deleted.result.ok);
        assertNull(vault.getCustomCategory(catId));
        assertEquals(128L, vault.getLedger().totalItems());

        // V4 serializeNBT check preserves Version=4, items & player caps
        CompoundTag savedV4 = vault.serializeNBT(null);
        assertEquals(VaultAttachment.FORMAT_VERSION, savedV4.getInt("Version"));
        assertEquals(2048L, savedV4.getCompound("PlayerVariantCaps").getLong("minecraft:amethyst_shard"));

        // Recreate category -> matches again
        var recreated = dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.createOrUpdate(5, true, "", "Gems", "minecraft:amethyst_shard", 0, true, 0L,
                        List.of("minecraft:amethyst_shard"), List.of(), List.of(), List.of()), rl, 1200L, gen);
        assertTrue(recreated.result.ok);
        assertEquals(catId, recreated.result.resolvedCategoryId);

        // Quiver priority & QuiverLoan conservation regression
        CompoundTag arrowTag = new CompoundTag();
        arrowTag.putString("id", "minecraft:arrow");
        arrowTag.putInt("count", 1);
        VariantKey arrowKey = NbtVariantCanonicalizer.keyOfSerializedTag(arrowTag);
        vault.getLedger().deposit(arrowKey, arrowTag, 64L, 1024L, 4096, "quiver");
        var qp = dispatch(pid, true, vault, policy,
                C2SConfigMutationPayload.quiverPriority(arrowKey.variantId(), 1, false), rl, 1250L, gen);
        assertTrue(qp.result.ok);
        assertEquals(1, vault.getLedger().getQuiverPriorityRank(arrowKey.variantId()));
        VaultLedger.QuiverLoan loan = new VaultLedger.QuiverLoan(arrowKey, 1);
        assertEquals(1L, loan.reconcile(vault.getLedger(), 0));
        assertEquals(63L, vault.getLedger().getEntry(arrowKey).count());
    }

    // ---------------- 3. Client ConfigMutationClientState tests ----------------

    @Test
    void clientStateEnforcesSingleFlightOrderedStepsWaitSyncTimeoutAndDisconnect() {
        ConfigMutationClientState st = new ConfigMutationClientState();

        // Start UPDATE -> REORDER(x2) -> BATCH_CAPS
        int r1 = st.beginSave(false, "wallet", -2, true, 1000L);
        assertTrue(r1 > 0);
        assertTrue(st.isInFlight());
        // Duplicate submit blocked
        assertEquals(-1, st.beginSave(false, "wallet", 0, false, 1010L));
        // Wrong requestId or opCode ignored
        assertEquals(ConfigMutationClientState.AckAction.IGNORED,
                st.onAck(r1 + 999, ConfigMutationClientState.OP_UPDATE_CATEGORY, true, "wallet", "", List.of(), 1, 0, 1050L).action());
        assertEquals(ConfigMutationClientState.AckAction.IGNORED,
                st.onAck(r1, ConfigMutationClientState.OP_CREATE_CATEGORY, true, "wallet", "", List.of(), 1, 0, 1050L).action());

        // Step 1 ACK -> SEND_NEXT_REORDER (1/2)
        var d1 = st.onAck(r1, ConfigMutationClientState.OP_UPDATE_CATEGORY, true, "wallet", "ok", List.of(), 2, 1, 1100L);
        assertEquals(ConfigMutationClientState.AckAction.SEND_NEXT_REORDER, d1.action());
        assertEquals(-1, d1.reorderDirection());
        assertTrue(d1.upsertJustCommitted());

        // Step 2 ACK -> SEND_NEXT_REORDER (2/2)
        var d2 = st.onAck(d1.nextRequestId(), ConfigMutationClientState.OP_REORDER, true, "wallet", "ok", List.of(), 3, 2, 1150L);
        assertEquals(ConfigMutationClientState.AckAction.SEND_NEXT_REORDER, d2.action());
        assertTrue(d2.completedStepWasReorder());

        // Step 3 ACK -> SEND_BATCH_CAPS
        var d3 = st.onAck(d2.nextRequestId(), ConfigMutationClientState.OP_REORDER, true, "wallet", "ok", List.of(), 4, 3, 1200L);
        assertEquals(ConfigMutationClientState.AckAction.SEND_BATCH_CAPS, d3.action());

        // Step 4 ACK -> WAIT_SYNC (clientCompletedGen=3 < ackSyncGen=5)
        var d4 = st.onAck(d3.nextRequestId(), ConfigMutationClientState.OP_BATCH_SET_VARIANT_CAPS, true, "caps", "ok", List.of(), 5, 3, 1250L);
        assertEquals(ConfigMutationClientState.AckAction.WAIT_SYNC, d4.action());
        assertEquals(ConfigMutationClientState.TickDecision.NONE, st.onTick(4, true, 1300L));
        assertEquals(ConfigMutationClientState.TickDecision.COMPLETE_CLOSE, st.onTick(5, true, 1350L));
        assertFalse(st.isInFlight());

        // Failure on upsert halts follow-up reorder & batchCaps
        int rFail = st.beginSave(true, "", 0, true, 2000L);
        var df = st.onAck(rFail, ConfigMutationClientState.OP_CREATE_CATEGORY, false, "", "cmd.inventorycollections.cat.limit", List.of(), 5, 5, 2050L);
        assertEquals(ConfigMutationClientState.AckAction.FAILED, df.action());
        assertFalse(st.isInFlight());

        // Timeout cancels in-flight tx and late ack is ignored
        int rTime = st.beginSave(true, "", 0, false, 3000L);
        assertEquals(ConfigMutationClientState.TickDecision.TIMED_OUT,
                st.onTick(5, true, 3000L + ConfigMutationClientState.SAVE_TIMEOUT_MS + 1L));
        assertFalse(st.isInFlight());
        assertEquals(ConfigMutationClientState.AckAction.IGNORED,
                st.onAck(rTime, ConfigMutationClientState.OP_CREATE_CATEGORY, true, "late", "ok", List.of(), 6, 6, 15000L).action());

        // Disconnect cancels in-flight tx
        st.beginDelete("wallet", 4000L);
        assertEquals(ConfigMutationClientState.TickDecision.DISCONNECTED, st.onTick(5, false, 4100L));
        assertFalse(st.isInFlight());
    }

    // ---------------- 4. Static Bilingual & Double-Blur Render Audit tests ----------------

    @Test
    void bilingualLangFilesHaveIdenticalKeysAndPlaceholders() throws Exception {
        Path enPath = Path.of("src/main/resources/assets/inventorycollections/lang/en_us.json");
        Path zhPath = Path.of("src/main/resources/assets/inventorycollections/lang/zh_cn.json");
        JsonObject en = JsonParser.parseString(Files.readString(enPath, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject zh = JsonParser.parseString(Files.readString(zhPath, StandardCharsets.UTF_8)).getAsJsonObject();

        Set<String> enKeys = new TreeSet<>();
        for (Map.Entry<String, JsonElement> e : en.entrySet()) enKeys.add(e.getKey());
        Set<String> zhKeys = new TreeSet<>();
        for (Map.Entry<String, JsonElement> e : zh.entrySet()) zhKeys.add(e.getKey());

        assertEquals(enKeys, zhKeys, "en_us.json and zh_cn.json keys must match exactly");
        assertTrue(enKeys.contains("gui.inventorycollections.editor.saving"));
        assertTrue(enKeys.contains("gui.inventorycollections.editor.deleting"));
        assertTrue(enKeys.contains("gui.inventorycollections.editor.save_timeout"));
        assertTrue(enKeys.contains("gui.inventorycollections.editor.disconnected"));

        for (String key : enKeys) {
            assertEquals(countPercentS(en.get(key).getAsString()), countPercentS(zh.get(key).getAsString()),
                    "Placeholder %s count mismatch for key: " + key);
        }
    }

    private static int countPercentS(String s) {
        Matcher m = Pattern.compile("%s").matcher(s);
        int c = 0;
        while (m.find()) c++;
        return c;
    }

    @Test
    void categoryEditorScreenRendersBackgroundOnlyOnce() throws Exception {
        String src = Files.readString(
                Path.of("src/main/java/dev/nullerist/invcoll/client/CategoryEditorScreen.java"),
                StandardCharsets.UTF_8
        );
        assertTrue(src.contains("public void renderBackground(GuiGraphics gfx, int mx, int my, float pt)"),
                "CategoryEditorScreen must override renderBackground");
        assertFalse(src.contains("this.renderBackground("),
                "CategoryEditorScreen.render must NOT call this.renderBackground directly (causes double blur via super.render)");
        assertTrue(src.contains("super.render(gfx, mx, my, pt);"),
                "CategoryEditorScreen.render must call super.render");
        assertTrue(src.contains("public void removed()"),
                "CategoryEditorScreen must clean up ack listener in removed()");
    }
}
