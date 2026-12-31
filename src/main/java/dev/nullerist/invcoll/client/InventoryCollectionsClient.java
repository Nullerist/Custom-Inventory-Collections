package dev.nullerist.invcoll.client;

import dev.nullerist.invcoll.CollectionCatalog;
import dev.nullerist.invcoll.InventoryCollectionsClientConfig;
import dev.nullerist.invcoll.InventoryCollectionsMod;
import dev.nullerist.invcoll.QuiverAmmoManager;
import dev.nullerist.invcoll.VaultNetwork;
import dev.nullerist.invcoll.core.PinyinEngine;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;

/**
 * Dedicated client-only mod entrypoint for Custom Inventory Collections 1.21.1 NeoForge.
 * Registers all client-side caches, network receivers, quiver preview hooks, reload listeners,
 * and GUI overlays without polluting dedicated-server classloading.
 */
@Mod(value = InventoryCollectionsMod.MOD_ID, dist = Dist.CLIENT)
public final class InventoryCollectionsClient {
    public InventoryCollectionsClient(IEventBus modBus) {
        VaultNetwork.setClientReceivers(
                ClientVaultCache::acceptSyncChunk,
                ClientVaultCache::acceptSyncDelta,
                ClientVaultCache::acceptConfigMutationAck
        );
        QuiverAmmoManager.setClientHooks(
                ClientVaultCache::getQuiverAmmoMode,
                ClientVaultCache::findPreferredQuiverPreview
        );
        CollectionCatalog.setClientCacheInvalidator(() -> {
            ItemSearchIndex.invalidate();
            PinyinEngine.reload();
        });
        modBus.addListener((RegisterClientReloadListenersEvent event) ->
                event.registerReloadListener((ResourceManagerReloadListener) rm -> CollectionCatalog.invalidateCache()));
        CollectionOverlay.register();
    }
}
