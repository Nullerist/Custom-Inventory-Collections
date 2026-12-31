package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.ContainerSlotPolicy;
import dev.nullerist.invcoll.core.CountFormatter;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import dev.nullerist.invcoll.core.VaultRateLimiter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;

/**
 * Strictly server-authoritative transaction handler for Custom Inventory Collections 1.21.1 NeoForge.
 * - Uses strict 1.21.1 {@link CollectionCatalog#encodeSingleStackStrict} roundtrip verification.
 * - Uses authoritative {@code activeMenu.slots} resolution ({@link ContainerSlotPolicy}) for One-Click Deposit
 *   and container eligibility gating.
 * - Rejects unencodable/lossy components conservatively without deleting or corrupting items.
 */
public final class VaultActionHandler {
    private static final Logger LOGGER = LogManager.getLogger("InventoryCollections");
    private static final int MAX_DIAG_LOGS_PER_SEC = 20;
    private static final VaultRateLimiter RATE_LIMITER = new VaultRateLimiter();
    private static final ConcurrentHashMap<UUID, String> LAST_REJECT_REASON = new ConcurrentHashMap<>();
    private static final AtomicLong DIAG_WINDOW_START_MS = new AtomicLong(0L);
    private static final AtomicInteger DIAG_WINDOW_COUNT = new AtomicInteger(0);

    private VaultActionHandler() {}

    public enum Action {
        REQUEST_SYNC(0),
        DEPOSIT_CARRIED(1),
        WITHDRAW_TO_CARRIED(2),
        QUICK_WITHDRAW_TO_INV(3),
        QUICK_DEPOSIT_SLOT(4),
        DEPOSIT_ALL_MATCHING(5);

        public final int code;
        Action(int code) { this.code = code; }

        public static Action byCode(int code) {
            for (Action a : values()) {
                if (a.code == code) return a;
            }
            return null;
        }
    }

    public static int countPlayerMainSlots(AbstractContainerMenu menu, Player player) {
        if (menu == null || player == null) return 0;
        Inventory inv = player.getInventory();
        List<ContainerSlotPolicy.SlotDescriptor> descs = new ArrayList<>(menu.slots.size());
        for (Slot s : menu.slots) {
            if (s == null) continue;
            descs.add(new ContainerSlotPolicy.SlotDescriptor(
                    s.index, s.container == inv, s.getSlotIndex(), s.isActive(), true, false, true));
        }
        return ContainerSlotPolicy.countUniqueActivePlayerMainSlots(descs);
    }

    public static void onPlayerLogout(ServerPlayer player) {
        if (player != null) {
            UUID pid = player.getUUID();
            QuiverAmmoManager.onPlayerLogout(player);
            RATE_LIMITER.remove(pid);
            LAST_REJECT_REASON.remove(pid);
            VaultNetwork.onPlayerLogout(player);
        }
    }

    public static String getLastRejectReason(UUID playerId) {
        return playerId == null ? "none" : LAST_REJECT_REASON.getOrDefault(playerId, "none");
    }

    public static boolean requestManualResync(ServerPlayer player) {
        if (player == null || !player.isAlive()) return false;
        if (!RATE_LIMITER.allowSync(player.getUUID(), System.currentTimeMillis())) return false;
        QuiverAmmoManager.reconcile(player);
        VaultNetwork.syncToPlayer(player);
        logDiag(player, "MANUAL_RESYNC gen=" + VaultNetwork.getCurrentGeneration(player.getUUID()));
        return true;
    }

    private static void recordReject(ServerPlayer player, String reason) {
        if (player == null) return;
        LAST_REJECT_REASON.put(player.getUUID(), reason);
        logDiag(player, "REJECT reason=" + reason);
    }

    private static void logDiag(ServerPlayer player, String message) {
        if (!InventoryCollectionsServerConfig.isDebugSyncLogging()) return;
        long now = System.currentTimeMillis();
        long win = DIAG_WINDOW_START_MS.get();
        if (now - win >= 1000L && DIAG_WINDOW_START_MS.compareAndSet(win, now)) {
            DIAG_WINDOW_COUNT.set(0);
        }
        if (DIAG_WINDOW_COUNT.incrementAndGet() <= MAX_DIAG_LOGS_PER_SEC) {
            LOGGER.info("[DIAG] player={} {}", player == null ? "?" : player.getScoreboardName(), message);
        }
    }

    private static String shortId(String id) {
        if (id == null || id.isEmpty()) return "empty";
        return id.length() <= 12 ? id : id.substring(0, 12);
    }

    public static CategoryMutationService.MutationResult executeConfigMutation(
            UUID playerId,
            boolean aliveAndNonSpectator,
            VaultAttachment.PlayerVault vault,
            CategoryMutationService.MutationPolicy policy,
            C2SConfigMutationPayload pkt,
            long nowMs,
            VaultRateLimiter rateLimiter,
            Runnable syncCallback,
            IntSupplier generationSupplier,
            Function<VariantKey, Component> arrowNameResolver,
            Consumer<CategoryMutationService.MutationResult> notifyCallback,
            Consumer<S2CConfigMutationAckPayload> ackCallback
    ) {
        if (pkt == null) return null;
        if (!aliveAndNonSpectator || playerId == null || vault == null || policy == null) {
            CategoryMutationService.MutationResult fail = new CategoryMutationService.MutationResult(false, "cmd.inventorycollections.malformed_packet");
            if (pkt.requestId() > 0 && ackCallback != null) {
                int gen = generationSupplier == null ? 0 : generationSupplier.getAsInt();
                ackCallback.accept(new S2CConfigMutationAckPayload(pkt.requestId(), pkt.opCode(), false, "", fail.messageKey, fail.stringArgs(), gen));
            }
            return fail;
        }
        if (pkt.requestId() < 0) {
            CategoryMutationService.MutationResult fail = new CategoryMutationService.MutationResult(false, "cmd.inventorycollections.malformed_packet");
            if (notifyCallback != null) notifyCallback.accept(fail);
            return fail;
        }
        if (rateLimiter != null && !rateLimiter.allowAction(playerId, nowMs)) {
            CategoryMutationService.MutationResult fail = new CategoryMutationService.MutationResult(false, "msg.inventorycollections.deposit_all_cooldown");
            if (notifyCallback != null) notifyCallback.accept(fail);
            if (pkt.requestId() > 0 && ackCallback != null) {
                int gen = generationSupplier == null ? 0 : generationSupplier.getAsInt();
                ackCallback.accept(new S2CConfigMutationAckPayload(pkt.requestId(), pkt.opCode(), false, "", fail.messageKey, fail.stringArgs(), gen));
            }
            return fail;
        }

        CategoryMutationService.MutationResult res;
        switch (pkt.opCode()) {
            case C2SConfigMutationPayload.OP_CREATE_CATEGORY, C2SConfigMutationPayload.OP_UPDATE_CATEGORY -> {
                boolean isCreate = (pkt.opCode() == C2SConfigMutationPayload.OP_CREATE_CATEGORY);
                CategoryMutationService.CategoryUpsertRequest req = new CategoryMutationService.CategoryUpsertRequest(
                        pkt.categoryId(), pkt.displayName(), pkt.iconItemId(),
                        pkt.orderOrDelta(), pkt.enabled(), pkt.capValue(),
                        pkt.incItems(), pkt.incTags(), pkt.excItems(), pkt.excTags()
                );
                res = CategoryMutationService.upsertCategory(vault, policy, req, isCreate, syncCallback);
            }
            case C2SConfigMutationPayload.OP_DELETE_OR_RESET ->
                    res = CategoryMutationService.deleteOrResetCategory(vault, policy, pkt.categoryId(), syncCallback);
            case C2SConfigMutationPayload.OP_REORDER ->
                    res = CategoryMutationService.reorderCategory(vault, policy, pkt.categoryId(), pkt.orderOrDelta(), syncCallback);
            case C2SConfigMutationPayload.OP_SET_VARIANT_CAP ->
                    res = CategoryMutationService.setPlayerVariantCap(vault, policy, pkt.categoryId(), pkt.capValue(), syncCallback);
            case C2SConfigMutationPayload.OP_BATCH_SET_VARIANT_CAPS ->
                    res = CategoryMutationService.batchSetPlayerVariantCaps(vault, policy, pkt.batchCaps(), syncCallback);
            case C2SConfigMutationPayload.OP_QUIVER_PRIORITY ->
                    res = CategoryMutationService.updateQuiverPriority(vault, pkt.categoryId(), pkt.orderOrDelta(), pkt.enabled(), arrowNameResolver, syncCallback);
            default -> res = new CategoryMutationService.MutationResult(false, "cmd.inventorycollections.malformed_packet");
        }
        if (notifyCallback != null) notifyCallback.accept(res);
        if (pkt.requestId() > 0 && ackCallback != null) {
            int gen = generationSupplier == null ? 0 : generationSupplier.getAsInt();
            ackCallback.accept(new S2CConfigMutationAckPayload(
                    pkt.requestId(), pkt.opCode(), res.ok, res.resolvedCategoryId, res.messageKey, res.stringArgs(), gen));
        }
        return res;
    }

    public static void handleConfigMutation(ServerPlayer player, C2SConfigMutationPayload pkt) {
        if (player == null || pkt == null) return;
        boolean eligible = player.isAlive() && !player.isSpectator();
        VaultAttachment.PlayerVault vault = eligible ? player.getData(VaultAttachment.vaultType()) : null;
        long now = System.currentTimeMillis();
        CategoryMutationService.MutationResult res = executeConfigMutation(
                player.getUUID(),
                eligible,
                vault,
                CategoryMutationService.MutationPolicy.fromServerConfig(),
                pkt,
                now,
                RATE_LIMITER,
                () -> VaultNetwork.syncToPlayer(player),
                () -> VaultNetwork.getCurrentGeneration(player.getUUID()),
                k -> {
                    if (vault == null) return Component.literal("?");
                    VaultLedger.VaultEntry<CompoundTag> e = k == null ? null : vault.getLedger().getEntry(k);
                    return (e != null && e.payload() != null)
                            ? CollectionCatalog.formatStackDisplayName(CollectionCatalog.decodeSingleStack(player.registryAccess(), e.payload()), k.itemId())
                            : Component.literal(k != null ? k.itemId() : shortId(pkt.categoryId()));
                },
                r -> CategoryMutationService.notifyPlayer(player, r),
                ack -> VaultNetwork.sendConfigMutationAck(player, ack)
        );
        if (res != null && !res.ok && "msg.inventorycollections.deposit_all_cooldown".equals(res.messageKey)) {
            recordReject(player, "rate_limited:CONFIG_MUTATION");
        }
    }

    public static void handle(ServerPlayer player, C2SVaultActionPayload pkt) {
        if (player == null || pkt == null || !player.isAlive() || player.isSpectator()) return;
        QuiverAmmoManager.reconcile(player);
        Action action = Action.byCode(pkt.actionCode());
        if (action == null) return;

        long now = System.currentTimeMillis();
        if (action == Action.REQUEST_SYNC) {
            if (RATE_LIMITER.allowSync(player.getUUID(), now)) {
                VaultNetwork.syncToPlayer(player);
            } else {
                recordReject(player, "sync_cooldown");
            }
            return;
        }
        if (!RATE_LIMITER.allowAction(player.getUUID(), now)) {
            recordReject(player, "rate_limited:" + action.name());
            player.containerMenu.broadcastChanges();
            return;
        }

        AbstractContainerMenu activeMenu = player.containerMenu;
        if (activeMenu == null || pkt.containerId() != activeMenu.containerId || !activeMenu.stillValid(player)) {
            recordReject(player, "menu_mismatch:" + action.name());
            return;
        }
        if (activeMenu != player.inventoryMenu && countPlayerMainSlots(activeMenu, player) < ContainerSlotPolicy.MIN_REQUIRED_PLAYER_MAIN_SLOTS) {
            recordReject(player, "menu_ineligible:" + action.name());
            return;
        }

        VaultAttachment.PlayerVault vault = player.getData(VaultAttachment.vaultType());
        List<CategoryDefinition> effectiveCats = vault.resolveEffectiveCategories(InventoryCollectionsServerConfig.buildServerPresets());
        VaultLedger<CompoundTag> ledger = vault.getLedger();
        CapacityPolicy policy = InventoryCollectionsServerConfig.buildCapacityPolicy();

        if (action == Action.DEPOSIT_ALL_MATCHING) {
            handleDepositAllMatching(player, activeMenu, vault, ledger, effectiveCats, policy, pkt.flag(), now);
            return;
        }

        CategoryDefinition activeCat = resolveCategory(pkt.categoryId(), effectiveCats);
        if (activeCat == null) {
            recordReject(player, "cat_missing:" + pkt.categoryId());
            return;
        }

        VariantKey mutatedKey = null;
        switch (action) {
            case DEPOSIT_CARRIED ->
                    mutatedKey = depositFromCarried(player, activeMenu, vault, ledger, effectiveCats, activeCat, policy, pkt.flag());
            case WITHDRAW_TO_CARRIED -> {
                VariantKey key = ledger.findKeyByVariantId(pkt.variantId());
                if (key == null) {
                    handleMissingVariant(player, ledger, pkt.variantId(), now);
                    return;
                }
                mutatedKey = withdrawToCarried(player, activeMenu, ledger, key, pkt.flag());
            }
            case QUICK_WITHDRAW_TO_INV -> {
                VariantKey key = ledger.findKeyByVariantId(pkt.variantId());
                if (key == null) {
                    handleMissingVariant(player, ledger, pkt.variantId(), now);
                    return;
                }
                mutatedKey = quickWithdrawToInventory(player, ledger, key, pkt.flag());
            }
            case QUICK_DEPOSIT_SLOT ->
                    mutatedKey = quickDepositFromSlot(player, activeMenu, vault, ledger, effectiveCats, activeCat, policy, pkt.slotIndex());
            default -> {}
        }

        if (mutatedKey != null) {
            activeMenu.broadcastChanges();
            VaultNetwork.syncDeltaToPlayer(player, mutatedKey, ledger.getEntry(mutatedKey));
        }
    }

    private static void handleMissingVariant(ServerPlayer player, VaultLedger<CompoundTag> ledger, String variantId, long now) {
        String reason = "variant_not_found:" + shortId(variantId)
                + " vars=" + ledger.totalVariants()
                + " idxOk=" + ledger.isIndexConsistent()
                + " gen=" + VaultNetwork.getCurrentGeneration(player.getUUID());
        recordReject(player, reason);
        player.displayClientMessage(Component.translatable("msg.inventorycollections.sync_mismatch_resync"), true);
        if (RATE_LIMITER.allowSync(player.getUUID(), now)) {
            VaultNetwork.syncToPlayer(player);
        }
    }

    private static CategoryDefinition resolveCategory(String id, List<CategoryDefinition> effectiveCats) {
        if (id == null || id.isEmpty()) return null;
        if (CategoryDefinition.RECOVERY_ID.equals(id)) return CategoryDefinition.recoveryView();
        for (CategoryDefinition c : effectiveCats) {
            if (c.id.equals(id) && c.enabled) {
                return (c.requiredMod.isEmpty() || CollectionCatalog.isModLoaded(c.requiredMod)) ? c : null;
            }
        }
        return null;
    }

    private static boolean validateDepositCandidate(
            ServerPlayer player,
            VaultAttachment.PlayerVault vault,
            VaultLedger<CompoundTag> ledger,
            List<CategoryDefinition> effectiveCats,
            CategoryDefinition activeCat,
            CapacityPolicy policy,
            ItemStack stack,
            VariantKey key,
            CompoundTag singleTag
    ) {
        if (activeCat.isRecoveryView()) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.recovery_withdraw_only"), true);
            return false;
        }
        if (CollectionCatalog.isDangerousContainer(stack, InventoryCollectionsServerConfig.isBlockNestedContainers())) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.container_blocked"), true);
            return false;
        }
        if (!CollectionCatalog.matchesCategory(stack, activeCat)) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.wrong_category"), true);
            return false;
        }
        int maxEntryBytes = InventoryCollectionsServerConfig.getMaxEntryNbtBytes();
        CompoundTag fullEntryTag = VaultAttachment.buildEntryTag(activeCat.id, key.itemId(), CapacityPolicy.ABSOLUTE_HARD_CAP, singleTag);
        int exactEntryBytes = VaultAttachment.measureNbtBytes(fullEntryTag);
        if (exactEntryBytes > maxEntryBytes) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.nbt_too_large", maxEntryBytes / 1024), true);
            return false;
        }
        if (ledger.getEntry(key) == null) {
            int currentTrueSync = vault.measureTrueUnboundedSyncBytes(effectiveCats, policy);
            if (!SyncChunkProtocol.fitsWithinSyncBudget(currentTrueSync, 0, exactEntryBytes)) {
                player.displayClientMessage(Component.translatable("msg.inventorycollections.max_variants_reached"), true);
                return false;
            }
        }
        return true;
    }

    private static void handleDepositAllMatching(
            ServerPlayer player,
            AbstractContainerMenu activeMenu,
            VaultAttachment.PlayerVault vault,
            VaultLedger<CompoundTag> ledger,
            List<CategoryDefinition> effectiveCats,
            CapacityPolicy policy,
            boolean includeHotbar,
            long now
    ) {
        if (!RATE_LIMITER.allowDepositAll(player.getUUID(), now)) {
            recordReject(player, "deposit_all_cooldown");
            player.displayClientMessage(Component.translatable("msg.inventorycollections.deposit_all_cooldown"), true);
            return;
        }
        List<CategoryDefinition> depositCats = new ArrayList<>();
        for (CategoryDefinition c : effectiveCats) {
            if (c != null && c.enabled && !c.isRecoveryView()
                    && (c.requiredMod.isEmpty() || CollectionCatalog.isModLoaded(c.requiredMod))) {
                depositCats.add(c);
            }
        }
        if (depositCats.isEmpty()) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.deposit_all_none"), true);
            return;
        }

        boolean blockNested = InventoryCollectionsServerConfig.isBlockNestedContainers();
        int maxEntryBytes = InventoryCollectionsServerConfig.getMaxEntryNbtBytes();
        int maxVars = InventoryCollectionsServerConfig.getMaxTotalVariants();
        boolean allowCapOverride = InventoryCollectionsServerConfig.isAllowPlayerCapacityOverride();
        int runningSyncBytes = vault.measureTrueUnboundedSyncBytes(effectiveCats, policy);

        Inventory inv = player.getInventory();
        long depositedTotal = 0L;
        long leftoverTotal = 0L;
        int matchedSlots = 0;
        int blockedSlots = 0;
        Set<VariantKey> mutatedKeys = new LinkedHashSet<>();

        List<ContainerSlotPolicy.SlotDescriptor> slotDescs = new ArrayList<>(activeMenu.slots.size());
        Map<Integer, Slot> menuSlotsByMenuIdx = new HashMap<>(activeMenu.slots.size() * 2);
        for (Slot s : activeMenu.slots) {
            if (s == null) continue;
            menuSlotsByMenuIdx.put(s.index, s);
            boolean isPlayerInv = (s.container == inv);
            int invIdx = s.getSlotIndex();
            boolean active = s.isActive();
            boolean mayPickup = active && s.mayPickup(player);
            boolean hasItem = s.hasItem();
            boolean stackConsistent = false;
            if (isPlayerInv && ContainerSlotPolicy.isPlayerStorageIndex(invIdx) && invIdx >= 0 && invIdx < inv.items.size()) {
                ItemStack slotStack = s.getItem();
                ItemStack invStack = inv.items.get(invIdx);
                if (slotStack == invStack) {
                    stackConsistent = true;
                } else if (!slotStack.isEmpty() && !invStack.isEmpty()
                        && slotStack.getCount() == invStack.getCount()
                        && CollectionCatalog.isExactSameVariant(slotStack, invStack)) {
                    stackConsistent = true;
                }
            }
            slotDescs.add(new ContainerSlotPolicy.SlotDescriptor(
                    s.index, isPlayerInv, invIdx, active, mayPickup, hasItem, stackConsistent));
        }

        ContainerSlotPolicy.DepositSlotResolution resolution =
                ContainerSlotPolicy.resolveAuthoritativeDepositSlots(slotDescs, includeHotbar);

        for (ContainerSlotPolicy.SlotDescriptor desc : resolution.eligibleOrdered) {
            Slot slot = menuSlotsByMenuIdx.get(desc.menuSlotIndex);
            if (slot == null || slot.container != inv
                    || !ContainerSlotPolicy.isAllowedForOneClickDeposit(slot.getSlotIndex(), includeHotbar)
                    || !slot.isActive() || !slot.mayPickup(player) || !slot.hasItem()) {
                continue;
            }
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) continue;
            List<CategoryDefinition> matching = CollectionCatalog.findMatchingCategories(stack, depositCats);
            if (matching.isEmpty()) continue;
            matchedSlots++;

            if (CollectionCatalog.isDangerousContainer(stack, blockNested)) {
                blockedSlots++;
                leftoverTotal += stack.getCount();
                continue;
            }
            CategoryDefinition primaryCat = ContainerSlotPolicy.resolveDeterministicDepositCategory(matching);
            if (primaryCat == null) {
                blockedSlots++;
                leftoverTotal += stack.getCount();
                continue;
            }

            CompoundTag singleTag = CollectionCatalog.encodeSingleStackStrict(player.registryAccess(), stack);
            VariantKey key = singleTag == null ? null : CollectionCatalog.keyOfSerializedTag(singleTag);
            if (singleTag == null || key == null) {
                blockedSlots++;
                leftoverTotal += stack.getCount();
                continue;
            }

            CompoundTag fullEntryTag = VaultAttachment.buildEntryTag(primaryCat.id, key.itemId(), CapacityPolicy.ABSOLUTE_HARD_CAP, singleTag);
            int exactEntryBytes = VaultAttachment.measureNbtBytes(fullEntryTag);
            if (exactEntryBytes > maxEntryBytes) {
                blockedSlots++;
                leftoverTotal += stack.getCount();
                continue;
            }
            boolean isNewVariant = (ledger.getEntry(key) == null);
            if (isNewVariant && !SyncChunkProtocol.fitsWithinSyncBudget(runningSyncBytes, 0, exactEntryBytes)) {
                blockedSlots++;
                leftoverTotal += stack.getCount();
                continue;
            }

            long cap = policy.resolveEffectiveCap(matching, key, vault.getPlayerVariantCaps(), allowCapOverride);
            VaultLedger.DepositResult res = ledger.deposit(key, singleTag, (long) stack.getCount(), cap, maxVars, primaryCat.id);
            if (res.accepted > 0L) {
                int take = (int) Math.min(res.accepted, (long) stack.getCount());
                stack.shrink(take);
                if (stack.isEmpty()) slot.set(ItemStack.EMPTY);
                slot.setChanged();
                depositedTotal += take;
                leftoverTotal += Math.max(0L, res.remainder);
                mutatedKeys.add(key);
                if (isNewVariant) runningSyncBytes += exactEntryBytes;
            } else {
                blockedSlots++;
                leftoverTotal += stack.getCount();
            }
        }

        if (mutatedKeys.isEmpty()) {
            String msgKey = matchedSlots == 0
                    ? "msg.inventorycollections.deposit_all_none"
                    : "msg.inventorycollections.deposit_all_full_or_blocked";
            player.displayClientMessage(Component.translatable(msgKey), true);
            return;
        }

        inv.setChanged();
        activeMenu.broadcastChanges();
        if (mutatedKeys.size() == 1) {
            VariantKey onlyKey = mutatedKeys.iterator().next();
            VaultNetwork.syncDeltaToPlayer(player, onlyKey, ledger.getEntry(onlyKey));
        } else {
            VaultNetwork.syncToPlayer(player);
        }

        if (leftoverTotal > 0L || blockedSlots > 0) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.deposit_all_partial",
                    CountFormatter.formatExact(depositedTotal), mutatedKeys.size(), CountFormatter.formatExact(leftoverTotal)), true);
        } else {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.deposit_all_done",
                    CountFormatter.formatExact(depositedTotal), mutatedKeys.size()), true);
        }
        logDiag(player, "DEPOSIT_ALL includeHotbar=" + includeHotbar + " dep=" + depositedTotal
                + " kinds=" + mutatedKeys.size() + " left=" + leftoverTotal
                + " skipDup=" + resolution.skippedDuplicateIndices
                + " skipLocked=" + resolution.skippedInactiveOrLocked
                + " skipIncons=" + resolution.skippedInconsistent);
    }

    private static VariantKey depositFromCarried(
            ServerPlayer player, AbstractContainerMenu activeMenu, VaultAttachment.PlayerVault vault,
            VaultLedger<CompoundTag> ledger, List<CategoryDefinition> effectiveCats,
            CategoryDefinition activeCat, CapacityPolicy policy, boolean singleOnly
    ) {
        ItemStack carried = activeMenu.getCarried();
        if (carried.isEmpty()) return null;
        CompoundTag singleTag = CollectionCatalog.encodeSingleStackStrict(player.registryAccess(), carried);
        if (singleTag == null) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.container_blocked"), true);
            return null;
        }
        VariantKey key = CollectionCatalog.keyOfSerializedTag(singleTag);
        if (key == null) return null;
        if (!validateDepositCandidate(player, vault, ledger, effectiveCats, activeCat, policy, carried, key, singleTag)) {
            return null;
        }
        List<CategoryDefinition> matching = CollectionCatalog.findMatchingCategories(carried, effectiveCats);
        long cap = policy.resolveEffectiveCap(matching, key, vault.getPlayerVariantCaps(),
                InventoryCollectionsServerConfig.isAllowPlayerCapacityOverride());
        long want = singleOnly ? 1L : (long) carried.getCount();
        VaultLedger.DepositResult res = ledger.deposit(key, singleTag, want, cap, InventoryCollectionsServerConfig.getMaxTotalVariants(), activeCat.id);
        if (res.blockedByVariantLimit) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.max_variants_reached"), true);
            return null;
        }
        if (res.accepted <= 0L) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.vault_full", CountFormatter.formatExact(cap)), true);
            return null;
        }
        int take = (int) Math.min(res.accepted, (long) carried.getCount());
        carried.shrink(take);
        if (carried.isEmpty()) activeMenu.setCarried(ItemStack.EMPTY);
        if (res.remainder > 0L && !singleOnly) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.vault_capped_partial",
                    CountFormatter.formatExact(cap), CountFormatter.formatExact(res.remainder)), true);
        }
        return key;
    }

    private static VariantKey withdrawToCarried(
            ServerPlayer player, AbstractContainerMenu activeMenu, VaultLedger<CompoundTag> ledger, VariantKey key, boolean half
    ) {
        if (key == null) return null;
        VaultLedger.VaultEntry<CompoundTag> entry = ledger.getEntry(key);
        if (entry == null || entry.count() <= 0L || entry.payload() == null) return null;
        ItemStack template = CollectionCatalog.decodeSingleStack(player.registryAccess(), entry.payload());
        if (template.isEmpty()) return null;
        int maxStack = Math.max(1, template.getMaxStackSize());

        ItemStack carried = activeMenu.getCarried();
        int cursorRoom;
        if (carried.isEmpty()) {
            cursorRoom = maxStack;
        } else {
            if (!CollectionCatalog.isExactSameVariant(carried, template)) return null;
            cursorRoom = Math.max(0, Math.min(maxStack, carried.getMaxStackSize()) - carried.getCount());
            if (cursorRoom <= 0) return null;
        }

        long desired = half ? VaultLedger.computeHalfWithdrawCount(entry.count(), maxStack, false) : Math.min(entry.count(), (long) maxStack);
        long prevCount = entry.count();
        CompoundTag prevPayload = entry.payload().copy();
        String prevHint = entry.lastCategoryHint();
        VaultLedger.WithdrawResult<CompoundTag> res = ledger.withdraw(key, desired, (long) cursorRoom);
        if (res.taken <= 0L) return null;
        try {
            int takenInt = (int) Math.min(res.taken, (long) cursorRoom);
            if (carried.isEmpty()) {
                ItemStack out = CollectionCatalog.decodeSingleStack(player.registryAccess(), res.payload);
                out.setCount(takenInt);
                activeMenu.setCarried(out);
            } else {
                carried.grow(takenInt);
            }
        } catch (Throwable t) {
            ledger.restoreExact(key, prevPayload, prevCount, prevHint);
            return null;
        }
        return key;
    }

    private static VariantKey quickWithdrawToInventory(
            ServerPlayer player, VaultLedger<CompoundTag> ledger, VariantKey key, boolean half
    ) {
        if (key == null) return null;
        VaultLedger.VaultEntry<CompoundTag> entry = ledger.getEntry(key);
        if (entry == null || entry.count() <= 0L || entry.payload() == null) return null;
        ItemStack template = CollectionCatalog.decodeSingleStack(player.registryAccess(), entry.payload());
        if (template.isEmpty()) return null;
        int maxStack = Math.max(1, template.getMaxStackSize());
        long hardInvBound = 36L * (long) maxStack;
        long desired = half ? Math.min(hardInvBound, VaultLedger.computeHalfWithdrawCount(entry.count(), maxStack, true))
                : Math.min(entry.count(), hardInvBound);
        int inserted = insertLegallyIntoMainInventory(player.getInventory(), template, desired, maxStack);
        if (inserted <= 0) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.inv_full"), true);
            return null;
        }
        ledger.withdraw(key, (long) inserted, (long) inserted);
        if (inserted < desired) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.inv_partial",
                    CountFormatter.formatExact(inserted), CountFormatter.formatExact(desired - inserted)), true);
        }
        return key;
    }

    private static VariantKey quickDepositFromSlot(
            ServerPlayer player, AbstractContainerMenu activeMenu, VaultAttachment.PlayerVault vault,
            VaultLedger<CompoundTag> ledger, List<CategoryDefinition> effectiveCats,
            CategoryDefinition activeCat, CapacityPolicy policy, int slotIndex
    ) {
        if (slotIndex < 0 || slotIndex >= activeMenu.slots.size()) return null;
        Slot slot = activeMenu.getSlot(slotIndex);
        if (slot == null || slot.container != player.getInventory()
                || !ContainerSlotPolicy.isPlayerStorageIndex(slot.getSlotIndex())
                || !slot.isActive() || !slot.mayPickup(player) || !slot.hasItem()) {
            return null;
        }
        ItemStack stack = slot.getItem();
        if (stack.isEmpty()) return null;
        CompoundTag singleTag = CollectionCatalog.encodeSingleStackStrict(player.registryAccess(), stack);
        if (singleTag == null) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.container_blocked"), true);
            return null;
        }
        VariantKey key = CollectionCatalog.keyOfSerializedTag(singleTag);
        if (key == null) return null;
        if (!validateDepositCandidate(player, vault, ledger, effectiveCats, activeCat, policy, stack, key, singleTag)) {
            return null;
        }
        List<CategoryDefinition> matching = CollectionCatalog.findMatchingCategories(stack, effectiveCats);
        long cap = policy.resolveEffectiveCap(matching, key, vault.getPlayerVariantCaps(),
                InventoryCollectionsServerConfig.isAllowPlayerCapacityOverride());
        VaultLedger.DepositResult res = ledger.deposit(key, singleTag, (long) stack.getCount(), cap,
                InventoryCollectionsServerConfig.getMaxTotalVariants(), activeCat.id);
        if (res.blockedByVariantLimit) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.max_variants_reached"), true);
            return null;
        }
        if (res.accepted <= 0L) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.vault_full", CountFormatter.formatExact(cap)), true);
            return null;
        }
        int take = (int) Math.min(res.accepted, (long) stack.getCount());
        stack.shrink(take);
        if (stack.isEmpty()) slot.set(ItemStack.EMPTY);
        slot.setChanged();
        if (res.remainder > 0L) {
            player.displayClientMessage(Component.translatable("msg.inventorycollections.vault_capped_partial",
                    CountFormatter.formatExact(cap), CountFormatter.formatExact(res.remainder)), true);
        }
        return key;
    }

    public static int insertLegallyIntoMainInventory(Inventory inv, ItemStack template, long totalCount, int maxStack) {
        if (totalCount <= 0L || maxStack <= 0) return 0;
        long cappedRequest = Math.min(totalCount, 36L * (long) maxStack);
        long remaining = cappedRequest;
        if (maxStack > 1) {
            for (int i = 0; i < inv.items.size() && remaining > 0L; i++) {
                ItemStack existing = inv.items.get(i);
                if (!existing.isEmpty() && CollectionCatalog.isExactSameVariant(existing, template)) {
                    int room = Math.max(0, Math.min(maxStack, existing.getMaxStackSize()) - existing.getCount());
                    if (room > 0) {
                        int put = (int) Math.min((long) room, remaining);
                        existing.grow(put);
                        remaining -= put;
                    }
                }
            }
        }
        List<Integer> chunks = VaultLedger.splitBoundedBatch(remaining, maxStack, inv.items.size());
        int chunkIdx = 0;
        for (int i = 0; i < inv.items.size() && chunkIdx < chunks.size(); i++) {
            if (inv.items.get(i).isEmpty()) {
                int put = chunks.get(chunkIdx++);
                ItemStack st = template.copyWithCount(put);
                inv.items.set(i, st);
                remaining -= put;
            }
        }
        return (int) (cappedRequest - remaining);
    }
}
