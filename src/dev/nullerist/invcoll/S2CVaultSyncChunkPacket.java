package dev.nullerist.invcoll;

import dev.nullerist.invcoll.client.ClientVaultCache;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Bounded chunked S2C sync packet (protocol v2).
 * Enforces a hard decode cap of {@link SyncChunkProtocol#MAX_CHUNK_BYTES} bytes per chunk.
 */
public final class S2CVaultSyncChunkPacket {
    private final SyncChunkProtocol.Chunk chunk;

    public S2CVaultSyncChunkPacket(SyncChunkProtocol.Chunk chunk) {
        this.chunk = chunk;
    }

    public static void encode(S2CVaultSyncChunkPacket pkt, FriendlyByteBuf buf) {
        SyncChunkProtocol.Chunk c = pkt.chunk;
        buf.m_130130_(c.generation);
        buf.m_130130_(c.chunkIndex);
        buf.m_130130_(c.totalChunks);
        buf.m_130130_(c.totalBytes);
        buf.m_130087_(c.payload);
    }

    public static S2CVaultSyncChunkPacket decode(FriendlyByteBuf buf) {
        int gen = buf.m_130242_();
        int idx = buf.m_130242_();
        int totalChunks = buf.m_130242_();
        int totalBytes = buf.m_130242_();
        byte[] payload = buf.m_130101_(SyncChunkProtocol.MAX_CHUNK_BYTES);
        return new S2CVaultSyncChunkPacket(new SyncChunkProtocol.Chunk(gen, idx, totalChunks, totalBytes, payload));
    }

    public static void handle(S2CVaultSyncChunkPacket pkt, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientVaultCache.acceptSyncChunk(pkt.chunk)));
        ctx.setPacketHandled(true);
    }
}
