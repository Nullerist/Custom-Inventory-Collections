package dev.nullerist.invcoll;

import dev.nullerist.invcoll.client.CollectionOverlay;
import dev.nullerist.invcoll.client.ItemSearchIndex;
import dev.nullerist.invcoll.core.PinyinEngine;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.RegisterCapabilitiesEvent;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TagsUpdatedEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;

/**
 * Custom Inventory Collections (自定义收纳栏) 1.0.1 (MC 1.20.1 / Forge 47.4.32 tested)
 * Author: Nullerist
 * Zero Mixins, zero hard dependencies on SlashBlade / Curios / JEI / MouseTweaks / IPN / ICU4J runtime.
 */
@Mod("inventorycollections")
public final class InventoryCollectionsMod {
    public static final String MOD_ID = "inventorycollections";
    public static final String VERSION = "1.0.1";

    public InventoryCollectionsMod() {
        VaultNetwork.init();
        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, InventoryCollectionsClientConfig.SPEC);
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, InventoryCollectionsServerConfig.SPEC);

        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        modBus.addListener(this::onRegisterCapabilities);
        modBus.addListener(this::onConfigLoading);
        modBus.addListener(this::onConfigReloading);

        IEventBus forgeBus = MinecraftForge.EVENT_BUS;
        forgeBus.addGenericListener(net.minecraft.world.entity.Entity.class, VaultCapability::attachEntityCapabilities);
        forgeBus.addListener(this::onPlayerClone);
        forgeBus.addListener(this::onPlayerLogin);
        forgeBus.addListener(this::onPlayerLogout);
        forgeBus.addListener(this::onPlayerRespawn);
        forgeBus.addListener(this::onPlayerChangeDim);
        forgeBus.addListener(this::onRegisterCommands);
        forgeBus.addListener(this::onTagsUpdated);
        forgeBus.addListener(QuiverAmmoManager::onGetProjectile);
        forgeBus.addListener(QuiverAmmoManager::onPlayerTick);
        forgeBus.addListener(QuiverAmmoManager::onLivingDeath);

        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
            CollectionCatalog.setClientCacheInvalidator(() -> {
                ItemSearchIndex.invalidate();
                PinyinEngine.reload();
            });
            modBus.addListener((RegisterClientReloadListenersEvent event) ->
                    event.registerReloadListener((ResourceManagerReloadListener) rm -> CollectionCatalog.invalidateCache()));
            CollectionOverlay.register();
        });
    }

    private void onRegisterCapabilities(RegisterCapabilitiesEvent event) {
        event.register(VaultCapability.PlayerVault.class);
    }

    private void onConfigLoading(ModConfigEvent.Loading event) {
        if (MOD_ID.equals(event.getConfig().getModId())) {
            CollectionCatalog.invalidateCache();
        }
    }

    private void onConfigReloading(ModConfigEvent.Reloading event) {
        if (MOD_ID.equals(event.getConfig().getModId())) {
            CollectionCatalog.invalidateCache();
        }
    }

    private void onPlayerClone(PlayerEvent.Clone event) {
        Player original = event.getOriginal();
        Player cloned = event.getEntity();
        original.reviveCaps();
        try {
            original.getCapability(VaultCapability.VAULT_CAP).ifPresent(oldVault ->
                    cloned.getCapability(VaultCapability.VAULT_CAP).ifPresent(newVault ->
                            newVault.copyFrom(oldVault)));
        } finally {
            original.invalidateCaps();
        }
    }

    private void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer) {
            VaultNetwork.syncToPlayer((ServerPlayer) event.getEntity());
        }
    }

    private void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer) {
            VaultActionHandler.onPlayerLogout((ServerPlayer) event.getEntity());
        }
    }

    private void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer) {
            ServerPlayer sp = (ServerPlayer) event.getEntity();
            QuiverAmmoManager.reconcile(sp);
            VaultNetwork.syncToPlayer(sp);
        }
    }

    private void onPlayerChangeDim(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer) {
            ServerPlayer sp = (ServerPlayer) event.getEntity();
            QuiverAmmoManager.reconcile(sp);
            VaultNetwork.syncToPlayer(sp);
        }
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        VaultCommands.register(event.getDispatcher());
    }

    private void onTagsUpdated(TagsUpdatedEvent event) {
        CollectionCatalog.invalidateCache();
    }
}
