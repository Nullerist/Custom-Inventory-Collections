package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * NeoForge 1.21.1 networking using {@link CustomPacketPayload} + {@link net.minecraft.network.codec.StreamCodec}
 * (strict Protocol {@code nf2}). Keeps ZERO direct client class imports so dedicated server stays clean.
 */
public final class VaultNetwork {
    private static final Logger LOGGER = LogManager.getLogger("InventoryCollections");
    private static final ConcurrentHashMap<UUID, AtomicInteger> PLAYER_GENERATIONS = new ConcurrentHashMap<>();

    private static volatile Consumer<SyncChunkProtocol.Chunk> clientChunkReceiver = null;
    private static volatile Consumer<SyncChunkProtocol.Delta> clientDeltaReceiver = null;
    private static volatile Consumer<S2CConfigMutationAckPayload> clientAckReceiver = null;

    private VaultNetwork() {}

    public static void setClientReceivers(
            Consumer<SyncChunkProtocol.Chunk> chunkReceiver,
            Consumer<SyncChunkProtocol.Delta> deltaReceiver,
            Consumer<S2CConfigMutationAckPayload> ackReceiver
    ) {
        clientChunkReceiver = chunkReceiver;
        clientDeltaReceiver = deltaReceiver;
        clientAckReceiver = ackReceiver;
    }

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(SyncChunkProtocol.PROTOCOL_VERSION);

        registrar.playToServer(
                C2SVaultActionPayload.TYPE,
                C2SVaultActionPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (ctx.player() instanceof ServerPlayer sp) {
                        VaultActionHandler.handle(sp, payload);
                    }
                })
        );

        registrar.playToServer(
                C2SConfigMutationPayload.TYPE,
                C2SConfigMutationPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (ctx.player() instanceof ServerPlayer sp) {
                        VaultActionHandler.handleConfigMutation(sp, payload);
                    }
                })
        );

        registrar.playToClient(
                S2CVaultSyncChunkPayload.TYPE,
                S2CVaultSyncChunkPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    Consumer<SyncChunkProtocol.Chunk> recv = clientChunkReceiver;
                    if (recv != null) recv.accept(payload.toChunk());
                })
        );

        registrar.playToClient(
                S2CVaultDeltaPayload.TYPE,
                S2CVaultDeltaPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    Consumer<SyncChunkProtocol.Delta> recv = clientDeltaReceiver;
                    if (recv != null) recv.accept(payload.toDelta());
                })
        );

        registrar.playToClient(
                S2CConfigMutationAckPayload.TYPE,
                S2CConfigMutationAckPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    Consumer<S2CConfigMutationAckPayload> recv = clientAckReceiver;
                    if (recv != null) recv.accept(payload);
                })
        );
    }

    public static void sendConfigMutationAck(ServerPlayer player, S2CConfigMutationAckPayload ack) {
        if (player != null && player.connection != null && ack != null) {
            PacketDistributor.sendToPlayer(player, ack);
        }
    }

    public static void sendToServer(CustomPacketPayload payload) {
        if (payload != null) {
            PacketDistributor.sendToServer(payload);
        }
    }

    public static int getCurrentGeneration(UUID playerId) {
        if (playerId == null) return 0;
        AtomicInteger ctr = PLAYER_GENERATIONS.get(playerId);
        return ctr == null ? 0 : ctr.get();
    }

    public static void onPlayerLogout(ServerPlayer player) {
        if (player != null) {
            PLAYER_GENERATIONS.remove(player.getUUID());
        }
    }

    public static void syncToPlayer(ServerPlayer player) {
        if (player == null || player.connection == null) return;
        VaultAttachment.PlayerVault vault = player.getData(VaultAttachment.vaultType());
        List<CategoryDefinition> effectiveCats = vault.resolveEffectiveCategories(InventoryCollectionsServerConfig.buildServerPresets());
        CapacityPolicy policy = InventoryCollectionsServerConfig.buildCapacityPolicy();
        int maxEntryBytes = InventoryCollectionsServerConfig.getMaxEntryNbtBytes();
        CompoundTag full = vault.serializeForNetworkSync(effectiveCats, policy, maxEntryBytes);
        try {
            byte[] bytes = VaultAttachment.serializeNbtToBytes(full);
            int gen = PLAYER_GENERATIONS.computeIfAbsent(player.getUUID(), id -> new AtomicInteger(0)).incrementAndGet();
            List<SyncChunkProtocol.Chunk> chunks = SyncChunkProtocol.split(gen, bytes);
            for (SyncChunkProtocol.Chunk c : chunks) {
                PacketDistributor.sendToPlayer(player, new S2CVaultSyncChunkPayload(
                        c.generation, c.chunkIndex, c.totalChunks, c.totalBytes, c.payload));
            }
        } catch (Throwable t) {
            LOGGER.warn("Failed to send chunked vault sync to {}: {}", player.getScoreboardName(), t.getMessage());
        }
    }

    public static void syncDeltaToPlayer(ServerPlayer player, VariantKey key, VaultLedger.VaultEntry<CompoundTag> entryAfter) {
        if (player == null || player.connection == null || key == null) return;
        AtomicInteger ctr = PLAYER_GENERATIONS.get(player.getUUID());
        if (ctr == null || ctr.get() <= 0) {
            syncToPlayer(player);
            return;
        }
        int baseGen = ctr.get();
        int maxEntryBytes = InventoryCollectionsServerConfig.getMaxEntryNbtBytes();
        try {
            long newCount = entryAfter == null ? 0L : Math.max(0L, entryAfter.count());
            byte[] stackBytes = new byte[0];
            String catHint = "";
            if (newCount > 0L && entryAfter != null && entryAfter.payload() != null) {
                CompoundTag norm = CollectionCatalog.normalizeSingleStackTag(entryAfter.payload());
                stackBytes = norm == null ? new byte[0] : VaultAttachment.serializeNbtToBytes(norm);
                catHint = entryAfter.lastCategoryHint();
                if (stackBytes.length > maxEntryBytes) {
                    syncToPlayer(player);
                    return;
                }
            }
            int newGen = ctr.incrementAndGet();
            PacketDistributor.sendToPlayer(player, new S2CVaultDeltaPayload(
                    baseGen, newGen, key.variantId(), newCount, key.itemId(), catHint, stackBytes));
        } catch (Throwable t) {
            LOGGER.warn("Delta sync failed; falling back to full sync: {}", t.getMessage());
            syncToPlayer(player);
        }
    }
}
