package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bounded C2S category & capacity mutation payload for NeoForge 1.21.1 (Protocol {@code nf2}).
 * Includes a correlated {@code requestId} (0 for fire-and-forget quiver priority updates, >0 for acked mutations).
 */
public record C2SConfigMutationPayload(
        int requestId,
        int opCode,
        String categoryId,
        String displayName,
        String iconItemId,
        int orderOrDelta,
        boolean enabled,
        long capValue,
        List<String> incItems,
        List<String> incTags,
        List<String> excItems,
        List<String> excTags,
        Map<String, Long> batchCaps
) implements CustomPacketPayload {
    public static final int OP_CREATE_CATEGORY = 1;
    public static final int OP_UPDATE_CATEGORY = 2;
    public static final int OP_DELETE_OR_RESET = 3;
    public static final int OP_REORDER = 4;
    public static final int OP_SET_VARIANT_CAP = 5;
    public static final int OP_BATCH_SET_VARIANT_CAPS = 6;
    public static final int OP_QUIVER_PRIORITY = 7;

    public static final int MAX_ID_LEN = 128;
    public static final int MAX_NAME_WIRE_LEN = CategoryDefinition.MAX_DISPLAY_NAME_LEN * 2;

    public static final Type<C2SConfigMutationPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(InventoryCollectionsMod.MOD_ID, "config_mutation"));

    public static final StreamCodec<RegistryFriendlyByteBuf, C2SConfigMutationPayload> STREAM_CODEC =
            StreamCodec.of(C2SConfigMutationPayload::encode, C2SConfigMutationPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, C2SConfigMutationPayload p) {
        buf.writeVarInt(p.requestId);
        buf.writeVarInt(p.opCode);
        buf.writeUtf(p.categoryId == null ? "" : p.categoryId, MAX_ID_LEN);
        buf.writeUtf(p.displayName == null ? "" : p.displayName, MAX_NAME_WIRE_LEN);
        buf.writeUtf(p.iconItemId == null ? "" : p.iconItemId, MAX_ID_LEN);
        buf.writeVarInt(p.orderOrDelta);
        buf.writeBoolean(p.enabled);
        buf.writeVarLong(p.capValue);
        writeList(buf, p.incItems);
        writeList(buf, p.incTags);
        writeList(buf, p.excItems);
        writeList(buf, p.excTags);
        Map<String, Long> safeCaps = p.batchCaps == null ? Collections.emptyMap() : p.batchCaps;
        if (safeCaps.size() > CapacityPolicy.MAX_PLAYER_VARIANT_CAPS) {
            throw new IllegalArgumentException("batchCaps count out of bounds: " + safeCaps.size());
        }
        buf.writeVarInt(safeCaps.size());
        for (Map.Entry<String, Long> e : safeCaps.entrySet()) {
            buf.writeUtf(e.getKey() == null ? "" : e.getKey(), MAX_ID_LEN);
            buf.writeVarLong(e.getValue() == null ? 0L : e.getValue());
        }
    }

    private static C2SConfigMutationPayload decode(RegistryFriendlyByteBuf buf) {
        int reqId = buf.readVarInt();
        int op = buf.readVarInt();
        String cid = buf.readUtf(MAX_ID_LEN);
        String name = buf.readUtf(MAX_NAME_WIRE_LEN);
        String icon = buf.readUtf(MAX_ID_LEN);
        int ord = buf.readVarInt();
        boolean en = buf.readBoolean();
        long cap = buf.readVarLong();
        List<String> incI = readList(buf);
        List<String> incT = readList(buf);
        List<String> excI = readList(buf);
        List<String> excT = readList(buf);
        int capN = buf.readVarInt();
        if (capN < 0 || capN > CapacityPolicy.MAX_PLAYER_VARIANT_CAPS) {
            throw new IllegalArgumentException("batchCaps count out of bounds: " + capN);
        }
        Map<String, Long> caps = new LinkedHashMap<>();
        for (int i = 0; i < capN; i++) {
            String k = buf.readUtf(MAX_ID_LEN);
            long v = buf.readVarLong();
            caps.put(k, v);
        }
        return new C2SConfigMutationPayload(reqId, op, cid, name, icon, ord, en, cap, incI, incT, excI, excT, caps);
    }

    private static void writeList(RegistryFriendlyByteBuf buf, List<String> vals) {
        List<String> safe = vals == null ? Collections.emptyList() : vals;
        if (safe.size() > CategoryDefinition.MAX_RULES_PER_LIST) {
            throw new IllegalArgumentException("rule list length out of bounds: " + safe.size());
        }
        buf.writeVarInt(safe.size());
        for (String val : safe) {
            buf.writeUtf(val == null ? "" : val, MAX_ID_LEN);
        }
    }

    private static List<String> readList(RegistryFriendlyByteBuf buf) {
        int n = buf.readVarInt();
        if (n < 0 || n > CategoryDefinition.MAX_RULES_PER_LIST) {
            throw new IllegalArgumentException("rule list length out of bounds: " + n);
        }
        List<String> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(buf.readUtf(MAX_ID_LEN));
        }
        return out;
    }

    public static C2SConfigMutationPayload createOrUpdate(int requestId, boolean create, String id, String name, String icon,
                                                          int order, boolean enabled, long cap,
                                                          List<String> incItems, List<String> incTags,
                                                          List<String> excItems, List<String> excTags) {
        return new C2SConfigMutationPayload(requestId, create ? OP_CREATE_CATEGORY : OP_UPDATE_CATEGORY,
                id, name, icon, order, enabled, cap, incItems, incTags, excItems, excTags, Collections.emptyMap());
    }

    public static C2SConfigMutationPayload deleteOrReset(int requestId, String id) {
        return new C2SConfigMutationPayload(requestId, OP_DELETE_OR_RESET, id, "", "minecraft:chest", 0, true, 0L,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyMap());
    }

    public static C2SConfigMutationPayload reorder(int requestId, String id, int delta) {
        return new C2SConfigMutationPayload(requestId, OP_REORDER, id, "", "minecraft:chest", delta, true, 0L,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyMap());
    }

    public static C2SConfigMutationPayload setVariantCap(int requestId, String targetId, long cap) {
        return new C2SConfigMutationPayload(requestId, OP_SET_VARIANT_CAP, targetId, "", "minecraft:chest", 0, true, cap,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyMap());
    }

    public static C2SConfigMutationPayload batchCaps(int requestId, Map<String, Long> caps) {
        return new C2SConfigMutationPayload(requestId, OP_BATCH_SET_VARIANT_CAPS, "", "", "minecraft:chest", 0, true, 0L,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), caps);
    }

    public static C2SConfigMutationPayload quiverPriority(String variantId, int mode, boolean notifyClient) {
        return new C2SConfigMutationPayload(0, OP_QUIVER_PRIORITY, variantId, "", "minecraft:arrow", mode, notifyClient, 0L,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyMap());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
