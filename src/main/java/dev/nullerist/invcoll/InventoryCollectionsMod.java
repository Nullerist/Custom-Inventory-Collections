package dev.nullerist.invcoll;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * Custom Inventory Collections (自定义收纳栏) 1.0.1 (MC 1.21.1 / NeoForge 21.1.269 / Java 21)
 * Author: Nullerist
 *
 * <p>Dedicated-server safe common entrypoint: contains ZERO client class references.
 * Client overlay/editor hooks live strictly in {@code dev.nullerist.invcoll.client.InventoryCollectionsClient}.</p>
 */
@Mod(InventoryCollectionsMod.MOD_ID)
public final class InventoryCollectionsMod {
    public static final String MOD_ID = "inventorycollections";
    public static final String VERSION = "1.0.1";

    public InventoryCollectionsMod(IEventBus modBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.CLIENT, InventoryCollectionsClientConfig.SPEC);
        modContainer.registerConfig(ModConfig.Type.COMMON, InventoryCollectionsServerConfig.SPEC);

        VaultAttachment.register(modBus);
        modBus.addListener(VaultNetwork::registerPayloads);
        modBus.addListener(this::onConfigLoading);
        modBus.addListener(this::onConfigReloading);

        IEventBus gameBus = NeoForge.EVENT_BUS;
        gameBus.addListener(this::onPlayerClone);
        gameBus.addListener(this::onPlayerLogin);
        gameBus.addListener(this::onPlayerLogout);
        gameBus.addListener(this::onPlayerRespawn);
        gameBus.addListener(this::onPlayerChangeDim);
        gameBus.addListener(this::onRegisterCommands);
        gameBus.addListener(this::onTagsUpdated);
        gameBus.addListener(QuiverAmmoManager::onGetProjectile);
        gameBus.addListener(QuiverAmmoManager::onPlayerTickPost);
        gameBus.addListener(QuiverAmmoManager::onLivingDeath);
    }

    private void onConfigLoading(ModConfigEvent.Loading event) {
        if (MOD_ID.equals(event.getConfig().getModId())) CollectionCatalog.invalidateCache();
    }

    private void onConfigReloading(ModConfigEvent.Reloading event) {
        if (MOD_ID.equals(event.getConfig().getModId())) CollectionCatalog.invalidateCache();
    }

    private void onTagsUpdated(TagsUpdatedEvent event) {
        CollectionCatalog.invalidateCache();
    }

    private void onPlayerClone(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer oldSp) {
            QuiverAmmoManager.reconcile(oldSp);
        }
        if (event.getOriginal() instanceof ServerPlayer oldP && event.getEntity() instanceof ServerPlayer newP) {
            VaultAttachment.PlayerVault oldVault = oldP.getData(VaultAttachment.vaultType());
            VaultAttachment.PlayerVault newVault = newP.getData(VaultAttachment.vaultType());
            newVault.copyFrom(oldVault);
        }
    }

    private void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            VaultNetwork.syncToPlayer(sp);
        }
    }

    private void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            VaultActionHandler.onPlayerLogout(sp);
        }
    }

    private void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            VaultNetwork.syncToPlayer(sp);
        }
    }

    private void onPlayerChangeDim(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            QuiverAmmoManager.reconcile(sp);
            VaultNetwork.syncToPlayer(sp);
        }
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        VaultCommands.register(event.getDispatcher());
    }
}
