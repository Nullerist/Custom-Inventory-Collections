package dev.nullerist.invcoll;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Bounded S2C acknowledgement for correlated {@link C2SConfigMutationPayload} requests (Protocol {@code nf2}).
 * Dedicated-server safe: zero client class imports.
 */
public record S2CConfigMutationAckPayload(
        int requestId,
        int opCode,
        boolean ok,
        String categoryId,
        String messageKey,
        List<String> messageArgs,
        int syncGeneration
) implements CustomPacketPayload {
    public static final int MAX_MESSAGE_ARGS = 4;
    public static final int MAX_ARG_LEN = 128;

    public static final Type<S2CConfigMutationAckPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(InventoryCollectionsMod.MOD_ID, "config_mutation_ack"));

    public static final StreamCodec<RegistryFriendlyByteBuf, S2CConfigMutationAckPayload> STREAM_CODEC =
            StreamCodec.of(S2CConfigMutationAckPayload::encode, S2CConfigMutationAckPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, S2CConfigMutationAckPayload p) {
        buf.writeVarInt(p.requestId);
        buf.writeVarInt(p.opCode);
        buf.writeBoolean(p.ok);
        buf.writeUtf(p.categoryId == null ? "" : p.categoryId, MAX_ARG_LEN);
        buf.writeUtf(p.messageKey == null ? "" : p.messageKey, MAX_ARG_LEN);
        List<String> args = p.messageArgs == null ? Collections.emptyList() : p.messageArgs;
        int n = Math.min(MAX_MESSAGE_ARGS, args.size());
        buf.writeVarInt(n);
        for (int i = 0; i < n; i++) {
            String a = args.get(i) == null ? "" : args.get(i);
            if (a.length() > MAX_ARG_LEN) a = a.substring(0, MAX_ARG_LEN);
            buf.writeUtf(a, MAX_ARG_LEN);
        }
        buf.writeVarInt(p.syncGeneration);
    }

    private static S2CConfigMutationAckPayload decode(RegistryFriendlyByteBuf buf) {
        int reqId = buf.readVarInt();
        int op = buf.readVarInt();
        boolean ok = buf.readBoolean();
        String cid = buf.readUtf(MAX_ARG_LEN);
        String msgKey = buf.readUtf(MAX_ARG_LEN);
        int argCount = buf.readVarInt();
        if (argCount < 0 || argCount > MAX_MESSAGE_ARGS) {
            throw new IllegalArgumentException("ack messageArgs count out of bounds: " + argCount);
        }
        List<String> args = new ArrayList<>(argCount);
        for (int i = 0; i < argCount; i++) {
            args.add(buf.readUtf(MAX_ARG_LEN));
        }
        int syncGen = buf.readVarInt();
        return new S2CConfigMutationAckPayload(reqId, op, ok, cid, msgKey, args, syncGen);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
