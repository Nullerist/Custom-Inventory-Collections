package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.SyncChunkProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Bounded S2C single-variant O(1) delta sync payload for NeoForge 1.21.1 (Protocol {@code nf2}).
 */
public record S2CVaultDeltaPayload(
        int baseGeneration,
        int newGeneration,
        String variantId,
        long newCount,
        String itemId,
        String categoryHint,
        byte[] stackNbtBytes
) implements CustomPacketPayload {
    public static final Type<S2CVaultDeltaPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(InventoryCollectionsMod.MOD_ID, "vault_delta"));

    public static final StreamCodec<RegistryFriendlyByteBuf, S2CVaultDeltaPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, p) -> {
                        byte[] safe = p.stackNbtBytes == null ? new byte[0] : p.stackNbtBytes;
                        if (safe.length > SyncChunkProtocol.MAX_ENTRY_BYTES) {
                            throw new IllegalArgumentException("delta payload exceeds MAX_ENTRY_BYTES: " + safe.length);
                        }
                        buf.writeVarInt(p.baseGeneration);
                        buf.writeVarInt(p.newGeneration);
                        buf.writeUtf(p.variantId == null ? "" : p.variantId, 96);
                        buf.writeVarLong(Math.max(0L, p.newCount));
                        buf.writeUtf(p.itemId == null ? "" : p.itemId, 128);
                        buf.writeUtf(p.categoryHint == null ? "" : p.categoryHint, 64);
                        buf.writeByteArray(safe);
                    },
                    buf -> new S2CVaultDeltaPayload(
                            buf.readVarInt(),
                            buf.readVarInt(),
                            buf.readUtf(96),
                            buf.readVarLong(),
                            buf.readUtf(128),
                            buf.readUtf(64),
                            buf.readByteArray(SyncChunkProtocol.MAX_ENTRY_BYTES)
                    )
            );

    public SyncChunkProtocol.Delta toDelta() {
        return new SyncChunkProtocol.Delta(baseGeneration, newGeneration, variantId, newCount, itemId, categoryHint, stackNbtBytes);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
