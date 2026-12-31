package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.SyncChunkProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Bounded C2S action payload for NeoForge 1.21.1 (Protocol {@code nf2}).
 */
public record C2SVaultActionPayload(
        int actionCode,
        int containerId,
        String categoryId,
        String variantId,
        int slotIndex,
        boolean flag
) implements CustomPacketPayload {
    public static final Type<C2SVaultActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(InventoryCollectionsMod.MOD_ID, "vault_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, C2SVaultActionPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, pkt) -> {
                        buf.writeVarInt(pkt.actionCode);
                        buf.writeVarInt(pkt.containerId);
                        buf.writeUtf(pkt.categoryId == null ? "" : pkt.categoryId, 64);
                        buf.writeUtf(pkt.variantId == null ? "" : pkt.variantId, 96);
                        buf.writeVarInt(pkt.slotIndex);
                        buf.writeBoolean(pkt.flag);
                    },
                    buf -> new C2SVaultActionPayload(
                            buf.readVarInt(),
                            buf.readVarInt(),
                            buf.readUtf(64),
                            buf.readUtf(96),
                            buf.readVarInt(),
                            buf.readBoolean()
                    )
            );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static final class SafeDefaults {
        private SafeDefaults() {}
        public static String protocolVersion() { return SyncChunkProtocol.PROTOCOL_VERSION; }
    }
}
