package dev.nullerist.invcoll;

import dev.nullerist.invcoll.client.ClientVaultCache;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Lightweight O(1) S2C single-variant delta packet (Protocol v3).
 * Avoids sending full vault snapshots on every single slot deposit/withdraw or Shift+Drag sweep.
 * If client generation diverges from {@code baseGeneration}, the client automatically requests a fresh snapshot.
 */
public final class S2CVaultDeltaPacket {
    private final SyncChunkProtocol.Delta delta;

    public S2CVaultDeltaPacket(SyncChunkProtocol.Delta delta) {
        this.delta = delta;
    }

    public static void encode(S2CVaultDeltaPacket pkt, FriendlyByteBuf buf) {
        SyncChunkProtocol.Delta d = pkt.delta;
        buf.m_130130_(d.baseGeneration);
        buf.m_130130_(d.newGeneration);
        buf.m_130070_(d.variantId);
        buf.m_130103_(d.newCount);
        buf.m_130070_(d.itemId);
        buf.m_130070_(d.categoryHint);
        buf.m_130087_(d.stackNbtBytes);
    }

    public static S2CVaultDeltaPacket decode(FriendlyByteBuf buf) {
        int baseGen = buf.m_130242_();
        int newGen = buf.m_130242_();
        String variantId = buf.m_130136_(64);
        long newCount = buf.m_130258_();
        String itemId = buf.m_130136_(256);
        String catHint = buf.m_130136_(64);
        byte[] nbtBytes = buf.m_130101_(SyncChunkProtocol.MAX_CHUNK_BYTES);
        return new S2CVaultDeltaPacket(new SyncChunkProtocol.Delta(baseGen, newGen, variantId, newCount, itemId, catHint, nbtBytes));
    }

    public static void handle(S2CVaultDeltaPacket pkt, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientVaultCache.acceptSyncDelta(pkt.delta)));
        ctx.setPacketHandled(true);
    }
}
