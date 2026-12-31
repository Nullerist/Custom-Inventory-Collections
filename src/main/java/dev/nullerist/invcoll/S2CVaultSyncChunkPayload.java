package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.SyncChunkProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Bounded S2C chunked full-snapshot sync payload for NeoForge 1.21.1 (Protocol {@code nf2}).
 */
public record S2CVaultSyncChunkPayload(
        int generation,
        int chunkIndex,
        int totalChunks,
        int totalBytes,
        byte[] payload
) implements CustomPacketPayload {
    public static final Type<S2CVaultSyncChunkPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(InventoryCollectionsMod.MOD_ID, "vault_sync_chunk"));

    public static final StreamCodec<RegistryFriendlyByteBuf, S2CVaultSyncChunkPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, p) -> {
                        byte[] safe = p.payload == null ? new byte[0] : p.payload;
                        if (safe.length > SyncChunkProtocol.MAX_CHUNK_BYTES) {
                            throw new IllegalArgumentException("chunk payload exceeds MAX_CHUNK_BYTES: " + safe.length);
                        }
                        buf.writeVarInt(p.generation);
                        buf.writeVarInt(p.chunkIndex);
                        buf.writeVarInt(p.totalChunks);
                        buf.writeVarInt(p.totalBytes);
                        buf.writeByteArray(safe);
                    },
                    buf -> {
                        int gen = buf.readVarInt();
                        int idx = buf.readVarInt();
                        int totalChunks = buf.readVarInt();
                        int totalBytes = buf.readVarInt();
                        byte[] data = buf.readByteArray(SyncChunkProtocol.MAX_CHUNK_BYTES);
                        return new S2CVaultSyncChunkPayload(gen, idx, totalChunks, totalBytes, data);
                    }
            );

    public SyncChunkProtocol.Chunk toChunk() {
        return new SyncChunkProtocol.Chunk(generation, chunkIndex, totalChunks, totalBytes, payload);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
