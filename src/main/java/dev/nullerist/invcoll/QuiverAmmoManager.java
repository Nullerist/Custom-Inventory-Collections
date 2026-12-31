package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.QuiverAmmoMode;
import dev.nullerist.invcoll.core.VaultLedger;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingGetProjectileEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * ZERO-Mixin, server-authoritative transactional Quiver ammo supply for NeoForge 1.21.1
 * ({@link BowItem} & {@link CrossbowItem}).
 *
 * <p>Dedicated-server safe: keeps ZERO direct client imports; client preview callbacks are
 * registered exclusively by {@code InventoryCollectionsClient} on {@code Dist.CLIENT}.</p>
 */
public final class QuiverAmmoManager {
    private static final class ActiveLoan {
        final VaultLedger.QuiverLoan loan;
        final ItemStack proxyStack;

        ActiveLoan(VaultLedger.QuiverLoan loan, ItemStack proxyStack) {
            this.loan = loan;
            this.proxyStack = proxyStack;
        }
    }

    private static final ConcurrentHashMap<UUID, ActiveLoan> PENDING_LOANS = new ConcurrentHashMap<>();
    private static volatile Supplier<QuiverAmmoMode> clientModeSupplier = () -> QuiverAmmoMode.QUIVER_FIRST;
    private static volatile Function<ProjectileWeaponItem, ItemStack> clientPreviewSupplier = w -> ItemStack.EMPTY;

    private QuiverAmmoManager() {}

    public static void setClientHooks(
            Supplier<QuiverAmmoMode> modeSupplier,
            Function<ProjectileWeaponItem, ItemStack> previewSupplier
    ) {
        if (modeSupplier != null) clientModeSupplier = modeSupplier;
        if (previewSupplier != null) clientPreviewSupplier = previewSupplier;
    }

    public static void onGetProjectile(LivingGetProjectileEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        ItemStack weaponStack = event.getProjectileWeaponItemStack();
        if (weaponStack == null || weaponStack.isEmpty()) return;
        Item rawItem = weaponStack.getItem();
        if (!(rawItem instanceof BowItem || rawItem instanceof CrossbowItem)) return;
        ProjectileWeaponItem weapon = (ProjectileWeaponItem) rawItem;

        boolean isClient = player.level().isClientSide;
        QuiverAmmoMode mode = isClient
                ? clientModeSupplier.get()
                : InventoryCollectionsServerConfig.getQuiverAmmoMode();
        if (mode == QuiverAmmoMode.DISABLED) return;

        ItemStack vanillaAmmo = event.getProjectileItemStack();
        if (vanillaAmmo != null && !vanillaAmmo.isEmpty()) {
            if (vanillaAmmo == player.getMainHandItem() || vanillaAmmo == player.getOffhandItem()) {
                return;
            }
        }

        if (mode == QuiverAmmoMode.INVENTORY_FIRST && hasRealInventoryProjectile(player, weapon, weaponStack)) {
            return;
        }

        if (isClient) {
            ItemStack preview = clientPreviewSupplier.apply(weapon);
            if (preview != null && !preview.isEmpty()) {
                event.setProjectileItemStack(preview);
            }
            return;
        }

        if (!(player instanceof ServerPlayer sp)) return;
        reconcile(sp);

        VaultAttachment.PlayerVault vault = sp.getData(VaultAttachment.vaultType());
        List<CategoryDefinition> effectiveCats = vault.resolveEffectiveCategories(InventoryCollectionsServerConfig.buildServerPresets());
        CategoryDefinition quiverDef = findActiveQuiver(effectiveCats);
        if (quiverDef == null) return;

        Predicate<ItemStack> weaponSupported = weapon.getAllSupportedProjectiles(weaponStack);
        VaultLedger<CompoundTag> ledger = vault.getLedger();
        VaultLedger.VaultEntry<CompoundTag> chosen = ledger.selectFirstAvailableQuiverEntry(entry -> {
            if (entry.count() <= 0L || entry.payload() == null) return false;
            ItemStack candidate = CollectionCatalog.decodeSingleStack(sp.registryAccess(), entry.payload());
            if (candidate.isEmpty()) return false;
            if (CollectionCatalog.isDangerousContainer(candidate, InventoryCollectionsServerConfig.isBlockNestedContainers())) {
                return false;
            }
            if (!CollectionCatalog.matchesCategory(candidate, quiverDef)) return false;
            return weaponSupported.test(candidate);
        });
        if (chosen == null) return;

        ItemStack proxy = CollectionCatalog.decodeSingleStack(sp.registryAccess(), chosen.payload());
        if (proxy.isEmpty()) return;
        proxy.setCount(1);

        PENDING_LOANS.put(sp.getUUID(), new ActiveLoan(new VaultLedger.QuiverLoan(chosen.key(), 1), proxy));
        event.setProjectileItemStack(proxy);
    }

    public static void onPlayerTickPost(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            reconcile(sp);
        }
    }

    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            reconcile(sp);
        }
    }

    public static boolean hasPendingLoan(UUID playerId) {
        return playerId != null && PENDING_LOANS.containsKey(playerId);
    }

    public static void onPlayerLogout(ServerPlayer player) {
        if (player == null) return;
        reconcile(player);
        PENDING_LOANS.remove(player.getUUID());
    }

    public static void reconcile(ServerPlayer player) {
        if (player == null) return;
        ActiveLoan active = PENDING_LOANS.remove(player.getUUID());
        if (active == null) return;

        VaultAttachment.PlayerVault vault = player.getData(VaultAttachment.vaultType());
        VaultLedger<CompoundTag> ledger = vault.getLedger();
        long taken = active.loan.reconcile(ledger, active.proxyStack.getCount());
        if (taken > 0L) {
            VaultNetwork.syncDeltaToPlayer(player, active.loan.key, ledger.getEntry(active.loan.key));
        }
    }

    private static CategoryDefinition findActiveQuiver(List<CategoryDefinition> effectiveCats) {
        for (CategoryDefinition c : effectiveCats) {
            if ("quiver".equals(c.id) && c.enabled) return c;
        }
        return null;
    }

    private static boolean hasRealInventoryProjectile(Player player, ProjectileWeaponItem weapon, ItemStack weaponStack) {
        Inventory inv = player.getInventory();
        Predicate<ItemStack> supported = weapon.getAllSupportedProjectiles(weaponStack);
        for (ItemStack st : inv.items) {
            if (!st.isEmpty() && supported.test(st)) return true;
        }
        for (ItemStack st : inv.offhand) {
            if (!st.isEmpty() && supported.test(st)) return true;
        }
        return false;
    }
}
