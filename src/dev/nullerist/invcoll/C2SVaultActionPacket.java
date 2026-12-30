package dev.nullerist.invcoll;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Client-to-server action request.
 * Uses fixed 64-char SHA-256 {@code variantId} instead of raw canonical NBT so
 * arbitrarily large NBT variants (> 4096 chars) remain safely addressable.
 * NEVER carries an ItemStack payload or a client-trusted count.
 */
public final class C2SVaultActionPacket {
    public final int actionCode;
    public final int containerId;
    public final String categoryId;
    public final String variantId;
    public final int slotIndex;
    public final boolean flag;

    public C2SVaultActionPacket(
            int actionCode,
            int containerId,
            String categoryId,
            String variantId,
            int slotIndex,
            boolean flag
    ) {
        this.actionCode = actionCode;
        this.containerId = containerId;
        this.categoryId = categoryId == null ? "" : categoryId;
        this.variantId = variantId == null ? "" : variantId;
        this.slotIndex = slotIndex;
        this.flag = flag;
    }

    public static void encode(C2SVaultActionPacket pkt, FriendlyByteBuf buf) {
        buf.m_130130_(pkt.actionCode);
        buf.m_130130_(pkt.containerId);
        buf.m_130070_(pkt.categoryId);
        buf.m_130070_(pkt.variantId);
        buf.m_130130_(pkt.slotIndex);
        buf.writeBoolean(pkt.flag);
    }

    public static C2SVaultActionPacket decode(FriendlyByteBuf buf) {
        int action = buf.m_130242_();
        int containerId = buf.m_130242_();
        String catId = buf.m_130136_(64);
        String variantId = buf.m_130136_(64);
        int slotIdx = buf.m_130242_();
        boolean flag = buf.readBoolean();
        return new C2SVaultActionPacket(action, containerId, catId, variantId, slotIdx, flag);
    }

    public static void handle(C2SVaultActionPacket pkt, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer sender = ctx.getSender();
            if (sender != null) {
                VaultActionHandler.handle(sender, pkt);
            }
        });
        ctx.setPacketHandled(true);
    }
}
