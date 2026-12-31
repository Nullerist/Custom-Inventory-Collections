package dev.nullerist.invcoll;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.CountFormatter;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Server commands for Custom Inventory Collections 1.21.1 NeoForge ({@code /invcoll ...}).
 */
public final class VaultCommands {
    private VaultCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("invcoll")
                .then(Commands.literal("status").executes(ctx -> runStatus(ctx.getSource())))
                .then(Commands.literal("resync").executes(ctx -> runResync(ctx.getSource())))
                .then(Commands.literal("diag").executes(ctx -> runDiag(ctx.getSource())))
                .then(Commands.literal("withdraw_all").executes(ctx -> runWithdrawAll(ctx.getSource())))
                .then(Commands.literal("eject_all")
                        .then(Commands.literal("confirm").executes(ctx -> runEjectAll(ctx.getSource()))))
                .then(Commands.literal("quiver")
                        .then(Commands.literal("list").executes(ctx -> runQuiverList(ctx.getSource())))
                        .then(Commands.literal("clear_priority").executes(ctx -> runQuiverClear(ctx.getSource())))
                        .then(Commands.literal("priority")
                                .then(Commands.argument("variantId", StringArgumentType.word())
                                        .then(Commands.argument("rank", IntegerArgumentType.integer(0, 256))
                                                .executes(ctx -> runQuiverMove(
                                                        ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "variantId"),
                                                        IntegerArgumentType.getInteger(ctx, "rank")))))))
                .then(Commands.literal("category")
                        .then(Commands.literal("list").executes(ctx -> runCategoryList(ctx.getSource())))
                        .then(Commands.literal("add")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .then(Commands.argument("icon", StringArgumentType.string())
                                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                                        .executes(ctx -> runCategoryAdd(
                                                                ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "id"),
                                                                StringArgumentType.getString(ctx, "icon"),
                                                                StringArgumentType.getString(ctx, "name")))))))
                        .then(Commands.literal("set_cap")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .then(Commands.argument("cap", LongArgumentType.longArg(0L, CapacityPolicy.ABSOLUTE_HARD_CAP))
                                                .executes(ctx -> {
                                                    ServerPlayer p = ctx.getSource().getPlayerOrException();
                                                    var res = CategoryMutationService.setPlayerVariantCap(p,
                                                            StringArgumentType.getString(ctx, "id"),
                                                            LongArgumentType.getLong(ctx, "cap"));
                                                    CategoryMutationService.notifyPlayer(p, res);
                                                    return res.ok ? 1 : 0;
                                                }))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> {
                                            ServerPlayer p = ctx.getSource().getPlayerOrException();
                                            var res = CategoryMutationService.deleteOrResetCategory(p,
                                                    StringArgumentType.getString(ctx, "id"));
                                            CategoryMutationService.notifyPlayer(p, res);
                                            return res.ok ? 1 : 0;
                                        })))));
    }

    private static int runResync(CommandSourceStack src) {
        try {
            ServerPlayer p = src.getPlayerOrException();
            if (VaultActionHandler.requestManualResync(p)) {
                src.sendSuccess(() -> Component.translatable("cmd.inventorycollections.resync.done",
                        VaultNetwork.getCurrentGeneration(p.getUUID())), false);
                return 1;
            }
            src.sendFailure(Component.translatable("cmd.inventorycollections.resync.cooldown"));
            return 0;
        } catch (Exception e) {
            src.sendFailure(Component.literal(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runDiag(CommandSourceStack src) {
        try {
            ServerPlayer p = src.getPlayerOrException();
            int gen = VaultNetwork.getCurrentGeneration(p.getUUID());
            boolean pendingLoan = QuiverAmmoManager.hasPendingLoan(p.getUUID());
            boolean menuMatch = (p.containerMenu == p.inventoryMenu);
            boolean carriedEmpty = p.inventoryMenu.getCarried().isEmpty();
            String lastReject = VaultActionHandler.getLastRejectReason(p.getUUID());
            boolean dbg = InventoryCollectionsServerConfig.isDebugSyncLogging();
            VaultAttachment.PlayerVault vault = p.getData(VaultAttachment.vaultType());
            VaultLedger<CompoundTag> ledger = vault.getLedger();
            boolean idxOk = ledger.isIndexConsistent();
            src.sendSuccess(() -> Component.translatable("cmd.inventorycollections.diag.header",
                    gen, ledger.totalVariants(), CountFormatter.formatExact(ledger.totalItems())), false);
            src.sendSuccess(() -> Component.translatable("cmd.inventorycollections.diag.state",
                    idxOk ? "OK" : "CORRUPT", ledger.unresolvedRecords().size(), pendingLoan), false);
            src.sendSuccess(() -> Component.translatable("cmd.inventorycollections.diag.flags",
                    menuMatch, carriedEmpty, dbg, lastReject), false);
            return 1;
        } catch (Exception e) {
            src.sendFailure(Component.literal(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runStatus(CommandSourceStack src) {
        try {
            ServerPlayer p = src.getPlayerOrException();
            QuiverAmmoManager.reconcile(p);
            VaultAttachment.PlayerVault vault = p.getData(VaultAttachment.vaultType());
            VaultLedger<CompoundTag> ledger = vault.getLedger();
            List<CategoryDefinition> cats = vault.resolveEffectiveCategories(InventoryCollectionsServerConfig.buildServerPresets());
            CapacityPolicy policy = InventoryCollectionsServerConfig.buildCapacityPolicy();
            long uncategorized = 0L;
            for (VaultLedger.VaultEntry<CompoundTag> e : ledger.entries()) {
                ItemStack st = CollectionCatalog.decodeSingleStack(p.registryAccess(), e.payload());
                if (!st.isEmpty() && CollectionCatalog.findMatchingCategories(st, cats).isEmpty()) uncategorized += e.count();
            }
            final long fUncat = uncategorized;
            src.sendSuccess(() -> Component.translatable("cmd.inventorycollections.status.header",
                    ledger.totalVariants(), CountFormatter.formatExact(ledger.totalItems()), ledger.unresolvedRecords().size()), false);
            src.sendSuccess(() -> Component.translatable("cmd.inventorycollections.status.policy",
                    CountFormatter.formatExact(policy.defaultVariantCap),
                    CountFormatter.formatExact(policy.serverHardCap),
                    CountFormatter.formatExact(fUncat)), false);
            for (CategoryDefinition c : cats) {
                if (!c.enabled || (!c.requiredMod.isEmpty() && !CollectionCatalog.isModLoaded(c.requiredMod))) continue;
                int vCount = 0;
                long iCount = 0L;
                for (VaultLedger.VaultEntry<CompoundTag> e : ledger.entries()) {
                    ItemStack st = CollectionCatalog.decodeSingleStack(p.registryAccess(), e.payload());
                    if (!st.isEmpty() && CollectionCatalog.matchesCategory(st, c)) {
                        vCount++;
                        iCount += e.count();
                    }
                }
                final int fv = vCount;
                final long fi = iCount;
                src.sendSuccess(() -> Component.translatable("cmd.inventorycollections.status.line",
                        CollectionCatalog.resolveCategoryTitle(c), fv, CountFormatter.formatExact(fi)), false);
            }
            return 1;
        } catch (Exception e) {
            src.sendFailure(Component.literal(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runWithdrawAll(CommandSourceStack src) {
        try {
            ServerPlayer p = src.getPlayerOrException();
            QuiverAmmoManager.reconcile(p);
            VaultAttachment.PlayerVault vault = p.getData(VaultAttachment.vaultType());
            VaultLedger<CompoundTag> ledger = vault.getLedger();
            long moved = 0L;
            for (VariantKey key : ledger.snapshotKeys()) {
                VaultLedger.VaultEntry<CompoundTag> entry = ledger.getEntry(key);
                if (entry == null || entry.count() <= 0L || entry.payload() == null) continue;
                ItemStack template = CollectionCatalog.decodeSingleStack(p.registryAccess(), entry.payload());
                if (template.isEmpty()) continue;
                int inserted = VaultActionHandler.insertLegallyIntoMainInventory(p.getInventory(), template, entry.count(), Math.max(1, template.getMaxStackSize()));
                if (inserted > 0) {
                    ledger.withdraw(key, (long) inserted, (long) inserted);
                    moved += inserted;
                }
            }
            List<VaultLedger.UnresolvedRecord<CompoundTag>> remain = new ArrayList<>();
            for (VaultLedger.UnresolvedRecord<CompoundTag> ur : ledger.unresolvedRecords()) {
                if (ur.rawPayload() == null || ur.count() <= 0L) {
                    if (ur.count() > 0L) remain.add(ur);
                    continue;
                }
                ItemStack template = CollectionCatalog.decodeSingleStack(p.registryAccess(), ur.rawPayload());
                if (template.isEmpty()) { remain.add(ur); continue; }
                int inserted = VaultActionHandler.insertLegallyIntoMainInventory(p.getInventory(), template, ur.count(), Math.max(1, template.getMaxStackSize()));
                moved += inserted;
                long left = ur.count() - inserted;
                if (left > 0L) remain.add(new VaultLedger.UnresolvedRecord<>(ur.categoryId(), ur.itemId(), left, ur.rawPayload()));
            }
            ledger.replaceUnresolved(remain);
            long leftTotal = ledger.totalItems() + ledger.totalUnresolvedItems();
            p.inventoryMenu.broadcastChanges();
            VaultNetwork.syncToPlayer(p);
            final long fMoved = moved;
            final long fLeft = leftTotal;
            src.sendSuccess(() -> Component.translatable("cmd.inventorycollections.withdraw_all.done",
                    CountFormatter.formatExact(fMoved), CountFormatter.formatExact(fLeft)), false);
            return 1;
        } catch (Exception e) {
            src.sendFailure(Component.literal(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runEjectAll(CommandSourceStack src) {
        try {
            ServerPlayer p = src.getPlayerOrException();
            QuiverAmmoManager.reconcile(p);
            VaultAttachment.PlayerVault vault = p.getData(VaultAttachment.vaultType());
            VaultLedger<CompoundTag> ledger = vault.getLedger();
            int stacksRemaining = CapacityPolicy.MAX_EJECT_STACKS_PER_BATCH;
            long dropped = 0L;
            boolean dropFailed = false;

            for (VariantKey key : ledger.snapshotKeys()) {
                if (stacksRemaining <= 0 || dropFailed) break;
                VaultLedger.VaultEntry<CompoundTag> entry = ledger.getEntry(key);
                if (entry == null || entry.count() <= 0L || entry.payload() == null) continue;
                ItemStack template = CollectionCatalog.decodeSingleStack(p.registryAccess(), entry.payload());
                if (template.isEmpty()) continue;
                List<Integer> chunks = VaultLedger.splitBoundedBatch(entry.count(), Math.max(1, template.getMaxStackSize()), stacksRemaining);
                long droppedHere = 0L;
                for (int chunk : chunks) {
                    ItemEntity ent = p.drop(template.copyWithCount(chunk), false);
                    if (ent == null || ent.isRemoved() || !ent.isAlive()) { dropFailed = true; break; }
                    droppedHere += chunk;
                    stacksRemaining--;
                }
                if (droppedHere > 0L) {
                    ledger.withdraw(key, droppedHere, droppedHere);
                    dropped += droppedHere;
                }
            }
            long leftTotal = ledger.totalItems() + ledger.totalUnresolvedItems();
            p.inventoryMenu.broadcastChanges();
            VaultNetwork.syncToPlayer(p);
            final long fDrop = dropped;
            final long fLeft = leftTotal;
            if (dropFailed) {
                src.sendFailure(Component.translatable("cmd.inventorycollections.eject_all.aborted",
                        CountFormatter.formatExact(fDrop), CountFormatter.formatExact(fLeft)));
            } else if (leftTotal > 0L) {
                src.sendSuccess(() -> Component.translatable("cmd.inventorycollections.eject_all.batch",
                        CountFormatter.formatExact(fDrop), CapacityPolicy.MAX_EJECT_STACKS_PER_BATCH, CountFormatter.formatExact(fLeft)), false);
            } else {
                src.sendSuccess(() -> Component.translatable("cmd.inventorycollections.eject_all.done",
                        CountFormatter.formatExact(fDrop)), false);
            }
            return 1;
        } catch (Exception e) {
            src.sendFailure(Component.literal(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runQuiverList(CommandSourceStack src) {
        try {
            ServerPlayer p = src.getPlayerOrException();
            VaultAttachment.PlayerVault vault = p.getData(VaultAttachment.vaultType());
            List<String> qp = vault.getLedger().quiverPriority();
            src.sendSuccess(() -> Component.translatable("cmd.inventorycollections.quiver.header", qp.size()), false);
            for (int i = 0; i < qp.size(); i++) {
                String vid = qp.get(i);
                int rank = i + 1;
                VariantKey k = vault.getLedger().findKeyByVariantId(vid);
                VaultLedger.VaultEntry<CompoundTag> entry = k == null ? null : vault.getLedger().getEntry(k);
                long cnt = entry == null ? 0L : entry.count();
                Component label = (entry != null && entry.payload() != null)
                        ? CollectionCatalog.formatStackDisplayName(CollectionCatalog.decodeSingleStack(p.registryAccess(), entry.payload()), k.itemId())
                        : Component.literal(k != null ? k.itemId() : vid.substring(0, Math.min(8, vid.length())));
                src.sendSuccess(() -> Component.literal("  #" + rank + " ").append(label)
                        .append(" (" + CountFormatter.formatExact(cnt) + ")"), false);
            }
            return 1;
        } catch (Exception e) {
            src.sendFailure(Component.literal(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runQuiverClear(CommandSourceStack src) {
        try {
            ServerPlayer p = src.getPlayerOrException();
            var res = CategoryMutationService.updateQuiverPriority(p, "", -1, true);
            CategoryMutationService.notifyPlayer(p, res);
            return 1;
        } catch (Exception e) {
            src.sendFailure(Component.literal(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runQuiverMove(CommandSourceStack src, String variantId, int rank) {
        try {
            ServerPlayer p = src.getPlayerOrException();
            VaultAttachment.PlayerVault vault = p.getData(VaultAttachment.vaultType());
            if (!vault.getLedger().moveQuiverPriority(variantId, rank)) {
                src.sendFailure(Component.translatable("cmd.inventorycollections.cat.bad_rl"));
                return 0;
            }
            VaultNetwork.syncToPlayer(p);
            src.sendSuccess(() -> Component.translatable("cmd.inventorycollections.quiver.updated", variantId, rank + 1), false);
            return 1;
        } catch (Exception e) {
            src.sendFailure(Component.literal(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runCategoryList(CommandSourceStack src) {
        try {
            ServerPlayer p = src.getPlayerOrException();
            VaultAttachment.PlayerVault vault = p.getData(VaultAttachment.vaultType());
            List<CategoryDefinition> cats = vault.resolveEffectiveCategories(InventoryCollectionsServerConfig.buildServerPresets());
            src.sendSuccess(() -> Component.translatable("cmd.inventorycollections.cat.header", cats.size()), false);
            for (CategoryDefinition c : cats) {
                src.sendSuccess(() -> Component.literal("  [" + c.id + "] ").append(CollectionCatalog.resolveCategoryTitle(c))
                        .append(" order=" + c.order + " cap=" + c.capacityOverride), false);
            }
            return 1;
        } catch (Exception e) {
            src.sendFailure(Component.literal(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runCategoryAdd(CommandSourceStack src, String id, String icon, String name) {
        try {
            ServerPlayer p = src.getPlayerOrException();
            CategoryMutationService.CategoryUpsertRequest req = new CategoryMutationService.CategoryUpsertRequest(
                    id, name, icon, 0, true, 0L,
                    Collections.emptyList(), Collections.emptyList(),
                    Collections.emptyList(), Collections.emptyList()
            );
            var res = CategoryMutationService.upsertCategory(p, req, true);
            if (res.ok) {
                CategoryMutationService.notifyPlayer(p, res);
                return 1;
            }
            src.sendFailure(Component.translatable(res.messageKey, res.args));
            return 0;
        } catch (Exception e) {
            src.sendFailure(Component.literal(String.valueOf(e.getMessage())));
            return 0;
        }
    }
}
