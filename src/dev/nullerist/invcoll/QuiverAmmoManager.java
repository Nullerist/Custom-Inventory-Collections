package dev.nullerist.invcoll;

import dev.nullerist.invcoll.client.ClientVaultCache;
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
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingGetProjectileEvent;
import net.minecraftforge.fml.DistExecutor;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * ZERO-Mixin, server-authoritative transactional Quiver ammo supply for BowItem & CrossbowItem.
 *
 * Verified compatibility scope (MC 1.20.1 / Forge 47.4.32 bytecode):
 * - Vanilla {@link BowItem} and {@link CrossbowItem} (plus compatible subclasses delegating to
 *   {@code Player#getProjectile} and {@code ItemStack#shrink}/{@code split}).
 * - Does NOT claim universal support for arbitrary custom-ammo modded weapons.
 *
 * Priority contract:
 * 1. Explicit held mainhand/offhand ammo (e.g. offhand Firework Rockets or explicit arrows) ALWAYS wins.
 * 2. Under {@link QuiverAmmoMode#DISABLED}: never intervenes.
 * 3. Under {@link QuiverAmmoMode#INVENTORY_FIRST}: uses quiver only when physical inventory has no matching ammo.
 * 4. Under {@link QuiverAmmoMode#QUIVER_FIRST} (default): first non-empty compatible entry in quiver priority
 *    (strictly respecting user exclusions such as bee stingers, weapon predicate, NBT/ForgeCaps, potion arrows).
 *
 * Transaction safety:
 * - Query NEVER deducts stock.
 * - Server loans a clean 1-count proxy {@link ItemStack} via {@link LivingGetProjectileEvent}.
 * - {@link #reconcile(ServerPlayer)} deducts {@code max(0, 1 - proxy.getCount())} ONCE (idempotent),
 *   so cancelled draws, weak shots, cancelled events, Infinity on eligible arrows, Creative mode,
 *   and crossbow shots (after load already consumed 1) deduct ZERO extra ammo!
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

    private QuiverAmmoManager() {}

    public static void onGetProjectile(LivingGetProjectileEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        Player player = (Player) event.getEntity();
        ItemStack weaponStack = event.getProjectileWeaponItemStack();
        if (weaponStack == null || weaponStack.m_41619_()) return;
        Item rawItem = weaponStack.m_41720_();
        if (!(rawItem instanceof BowItem || rawItem instanceof CrossbowItem)) return;
        ProjectileWeaponItem weapon = (ProjectileWeaponItem) rawItem;

        boolean isClient = player.m_9236_().f_46443_;
        QuiverAmmoMode mode = isClient
                ? getClientModeSafe()
                : InventoryCollectionsServerConfig.getQuiverAmmoMode();
        if (mode == QuiverAmmoMode.DISABLED) return;

        ItemStack vanillaAmmo = event.getProjectileItemStack();
        // Rule 1: Explicit mainhand/offhand held projectile ALWAYS wins (preserves offhand Firework Rockets!).
        if (vanillaAmmo != null && !vanillaAmmo.m_41619_()) {
            if (vanillaAmmo == player.m_21205_() || vanillaAmmo == player.m_21206_()) {
                return;
            }
        }

        // Check whether player has a real matching projectile in physical inventory.
        boolean hasRealInventoryAmmo = hasRealInventoryProjectile(player, weapon);
        if (mode == QuiverAmmoMode.INVENTORY_FIRST && hasRealInventoryAmmo) {
            return;
        }

        if (isClient) {
            // Read-only client preview so bow draw / crossbow charge animation starts cleanly.
            ItemStack preview = getClientPreviewSafe(weapon);
            if (preview != null && !preview.m_41619_()) {
                event.setProjectileItemStack(preview);
            }
            return;
        }

        if (!(player instanceof ServerPlayer)) return;
        ServerPlayer sp = (ServerPlayer) player;
        // Always settle any previous loan on the same player before evaluating new stock!
        reconcile(sp);

        sp.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
            List<CategoryDefinition> effectiveCats = vault.resolveEffectiveCategories(InventoryCollectionsServerConfig.buildServerPresets());
            CategoryDefinition quiverDef = findActiveQuiver(effectiveCats);
            if (quiverDef == null) return;

            Predicate<ItemStack> weaponSupported = weapon.m_6437_();
            VaultLedger<CompoundTag> ledger = vault.getLedger();
            VaultLedger.VaultEntry<CompoundTag> chosen = ledger.selectFirstAvailableQuiverEntry(entry -> {
                if (entry.count() <= 0L || entry.payload() == null) return false;
                ItemStack candidate = CollectionCatalog.deserializeSingleStack(entry.payload());
                if (candidate.m_41619_()) return false;
                if (CollectionCatalog.isDangerousContainer(candidate, InventoryCollectionsServerConfig.isBlockNestedContainers())) {
                    return false;
                }
                if (!CollectionCatalog.matchesCategory(candidate, quiverDef)) {
                    return false;
                }
                return weaponSupported.test(candidate);
            });

            if (chosen == null) {
                return; // Fall back naturally to vanilla inventory or empty
            }

            // Fresh isolated single-count proxy stack (no mutation of vault payload, no dirty tags)
            ItemStack proxy = CollectionCatalog.deserializeSingleStack(chosen.payload());
            if (proxy.m_41619_()) return;
            proxy.m_41764_(1);

            PENDING_LOANS.put(sp.m_20148_(), new ActiveLoan(new VaultLedger.QuiverLoan(chosen.key(), 1), proxy));
            event.setProjectileItemStack(proxy);
        });
    }

    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (event.player instanceof ServerPlayer) {
            reconcile((ServerPlayer) event.player);
        }
    }

    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer) {
            reconcile((ServerPlayer) event.getEntity());
        }
    }

    public static boolean hasPendingLoan(UUID playerId) {
        return playerId != null && PENDING_LOANS.containsKey(playerId);
    }

    public static void onPlayerLogout(ServerPlayer player) {
        if (player == null) return;
        reconcile(player);
        PENDING_LOANS.remove(player.m_20148_());
    }

    /**
     * Authoritatively settles any pending proxy loan for {@code player}.
     * Deducts ONLY if the weapon actually consumed the proxy stack (count dropped from 1 to 0).
     */
    public static void reconcile(ServerPlayer player) {
        if (player == null) return;
        ActiveLoan active = PENDING_LOANS.remove(player.m_20148_());
        if (active == null) return;

        int remaining = active.proxyStack.m_41619_() ? 0 : Math.max(0, active.proxyStack.m_41613_());
        player.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
            VaultLedger<CompoundTag> ledger = vault.getLedger();
            long deducted = active.loan.reconcile(ledger, remaining);
            if (deducted > 0L) {
                VaultNetwork.syncDeltaToPlayer(player, active.loan.key, ledger.getEntry(active.loan.key));
            }
        });
    }

    private static CategoryDefinition findActiveQuiver(List<CategoryDefinition> effectiveCats) {
        for (CategoryDefinition c : effectiveCats) {
            if ("quiver".equals(c.id) && c.enabled) {
                return c;
            }
        }
        return null;
    }

    private static boolean hasRealInventoryProjectile(Player player, ProjectileWeaponItem weapon) {
        Predicate<ItemStack> pred = weapon.m_6437_();
        Inventory inv = player.m_150109_();
        int size = inv.m_6643_();
        for (int i = 0; i < size; i++) {
            ItemStack st = inv.m_8020_(i);
            if (!st.m_41619_() && pred.test(st)) {
                return true;
            }
        }
        return false;
    }

    private static QuiverAmmoMode getClientModeSafe() {
        QuiverAmmoMode[] res = new QuiverAmmoMode[] { QuiverAmmoMode.QUIVER_FIRST };
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> res[0] = ClientVaultCache.getQuiverAmmoMode());
        return res[0];
    }

    private static ItemStack getClientPreviewSafe(ProjectileWeaponItem weapon) {
        ItemStack[] res = new ItemStack[] { ItemStack.f_41583_ };
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> res[0] = ClientVaultCache.findPreferredQuiverPreview(weapon));
        return res[0];
    }
}
