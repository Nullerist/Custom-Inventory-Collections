package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Network channel for Custom Inventory Collections 0.4.1-alpha.
 * Protocol bumped to "6" with strict equality so incompatible peers are rejected.
 */
public final class VaultNetwork {
    private static final Logger LOGGER = LogManager.getLogger("InventoryCollections");
    public static final String PROTOCOL = SyncChunkProtocol.PROTOCOL_VERSION;
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("inventorycollections", "main"),
            () -> PROTOCOL,
            PROTOCOL::equals,
            PROTOCOL::equals
    );
    private static final ConcurrentHashMap<UUID, AtomicInteger> SYNC_GENERATIONS = new ConcurrentHashMap<>();
    private static boolean initialized = false;

    private VaultNetwork() {}

    public static void init() {
        if (initialized) return;
        initialized = true;
        int id = 0;
        CHANNEL.registerMessage(id++, C2SVaultActionPacket.class, C2SVaultActionPacket::encode, C2SVaultActionPacket::decode, C2SVaultActionPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(id++, S2CVaultSyncChunkPacket.class, S2CVaultSyncChunkPacket::encode, S2CVaultSyncChunkPacket::decode, S2CVaultSyncChunkPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(id++, S2CVaultDeltaPacket.class, S2CVaultDeltaPacket::encode, S2CVaultDeltaPacket::decode, S2CVaultDeltaPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(id++, C2SConfigMutationPacket.class, C2SConfigMutationPacket::encode, C2SConfigMutationPacket::decode, C2SConfigMutationPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }

    public static void onPlayerLogout(ServerPlayer player) {
        if (player != null) {
            SYNC_GENERATIONS.remove(player.m_20148_());
        }
    }

    public static int getCurrentGeneration(UUID playerId) {
        return playerId == null ? 0 : currentGeneration(playerId);
    }

    private static int currentGeneration(UUID playerId) {
        AtomicInteger c = SYNC_GENERATIONS.get(playerId);
        return c == null ? 0 : c.get();
    }

    private static int nextGeneration(UUID playerId) {
        AtomicInteger counter = SYNC_GENERATIONS.computeIfAbsent(playerId, k -> new AtomicInteger(0));
        int gen = counter.incrementAndGet();
        if (gen <= 0) {
            counter.set(1);
            return 1;
        }
        return gen;
    }

    public static void syncToPlayer(ServerPlayer player) {
        if (player == null) return;
        player.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
            try {
                List<CategoryDefinition> effectiveCats = vault.resolveEffectiveCategories(InventoryCollectionsServerConfig.buildServerPresets());
                CapacityPolicy policy = InventoryCollectionsServerConfig.buildCapacityPolicy();
                int maxEntryBytes = InventoryCollectionsServerConfig.getMaxEntryNbtBytes();
                CompoundTag tag = vault.serializeForNetworkSync(effectiveCats, policy, maxEntryBytes);
                byte[] bytes = VaultCapability.serializeNbtToBytes(tag);
                if (bytes.length > SyncChunkProtocol.MAX_TOTAL_BYTES) {
                    LOGGER.error("Refusing to send vault sync for {}: serialized size {} B exceeds hard cap {} B.",
                            player.m_6302_(), bytes.length, SyncChunkProtocol.MAX_TOTAL_BYTES);
                    return;
                }
                int gen = nextGeneration(player.m_20148_());
                List<SyncChunkProtocol.Chunk> chunks = SyncChunkProtocol.split(gen, bytes);
                if (InventoryCollectionsServerConfig.isDebugSyncLogging()) {
                    LOGGER.info("[SYNC-FULL-TX] player={} gen={} variants={} bytes={} chunks={}",
                            player.m_6302_(), gen, vault.getLedger().totalVariants(), bytes.length, chunks.size());
                }
                for (SyncChunkProtocol.Chunk chunk : chunks) {
                    CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new S2CVaultSyncChunkPacket(chunk));
                }
            } catch (Throwable t) {
                LOGGER.error("Failed to send chunked vault sync to {}: {}", player.m_6302_(), t.getMessage());
            }
        });
    }

    public static void syncDeltaToPlayer(ServerPlayer player, VariantKey key, VaultLedger.VaultEntry<CompoundTag> entryOrNull) {
        if (player == null || key == null) return;
        UUID pid = player.m_20148_();
        int baseGen = currentGeneration(pid);
        if (baseGen <= 0) {
            syncToPlayer(player);
            return;
        }
        try {
            byte[] nbtBytes = new byte[0];
            long newCount = 0L;
            String catHint = "";
            if (entryOrNull != null && entryOrNull.count() > 0L && entryOrNull.payload() != null) {
                nbtBytes = VaultCapability.serializeNbtToBytes(entryOrNull.payload());
                if (nbtBytes.length > SyncChunkProtocol.MAX_CHUNK_BYTES) {
                    syncToPlayer(player);
                    return;
                }
                newCount = entryOrNull.count();
                catHint = entryOrNull.lastCategoryHint();
            }
            int newGen = nextGeneration(pid);
            if (newGen <= baseGen) {
                syncToPlayer(player);
                return;
            }
            SyncChunkProtocol.Delta delta = new SyncChunkProtocol.Delta(
                    baseGen, newGen, key.variantId(), newCount, key.itemId(), catHint, nbtBytes
            );
            if (InventoryCollectionsServerConfig.isDebugSyncLogging()) {
                LOGGER.info("[SYNC-DELTA-TX] player={} baseGen={} newGen={} vid={} item={} count={}",
                        player.m_6302_(), baseGen, newGen, key.variantId(), key.itemId(), newCount);
            }
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new S2CVaultDeltaPacket(delta));
        } catch (Throwable t) {
            LOGGER.warn("Delta sync failed for {}; falling back to full sync: {}", player.m_6302_(), t.getMessage());
            syncToPlayer(player);
        }
    }

    public static void sendToServer(Object pkt) {
        CHANNEL.sendToServer(pkt);
    }
}
