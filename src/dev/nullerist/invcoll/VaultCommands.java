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
 * Server-validated commands delegating all category mutations to shared {@link CategoryMutationService}.
 * Fixes {@code eject_all confirm} to verify spawned {@link ItemEntity} before deducting from vault.
 */
public final class VaultCommands {
    private VaultCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.m_82127_("invcoll")
                .then(Commands.m_82127_("status")
                        .executes(ctx -> runStatus(ctx.getSource())))
                .then(Commands.m_82127_("resync")
                        .executes(ctx -> runResync(ctx.getSource())))
                .then(Commands.m_82127_("diag")
                        .executes(ctx -> runDiag(ctx.getSource())))
                .then(Commands.m_82127_("withdraw_all")
                        .executes(ctx -> runWithdrawAll(ctx.getSource())))
                .then(Commands.m_82127_("eject_all")
                        .then(Commands.m_82127_("confirm")
                                .executes(ctx -> runEjectAll(ctx.getSource()))))
                .then(Commands.m_82127_("quiver")
                        .then(Commands.m_82127_("list")
                                .executes(ctx -> runQuiverList(ctx.getSource())))
                        .then(Commands.m_82127_("clear_priority")
                                .executes(ctx -> runQuiverClear(ctx.getSource())))
                        .then(Commands.m_82127_("priority")
                                .then(Commands.m_82129_("variantId", StringArgumentType.word())
                                        .then(Commands.m_82129_("rank", IntegerArgumentType.integer(0, 256))
                                                .executes(ctx -> runQuiverMove(
                                                        ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "variantId"),
                                                        IntegerArgumentType.getInteger(ctx, "rank")
                                                ))))))
                .then(Commands.m_82127_("category")
                        .then(Commands.m_82127_("list")
                                .executes(ctx -> runCategoryList(ctx.getSource())))
                        .then(Commands.m_82127_("add")
                                .then(Commands.m_82129_("id", StringArgumentType.word())
                                        .then(Commands.m_82129_("icon", StringArgumentType.string())
                                                .then(Commands.m_82129_("name", StringArgumentType.greedyString())
                                                        .executes(ctx -> runCategoryAdd(
                                                                ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "id"),
                                                                StringArgumentType.getString(ctx, "icon"),
                                                                StringArgumentType.getString(ctx, "name")
                                                        ))))))
                        .then(Commands.m_82127_("add_item")
                                .then(Commands.m_82129_("id", StringArgumentType.word())
                                        .then(Commands.m_82129_("itemId", StringArgumentType.string())
                                                .executes(ctx -> runCategoryRule(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "id"),
                                                        StringArgumentType.getString(ctx, "itemId"),
                                                        true, false)))))
                        .then(Commands.m_82127_("add_tag")
                                .then(Commands.m_82129_("id", StringArgumentType.word())
                                        .then(Commands.m_82129_("tagId", StringArgumentType.string())
                                                .executes(ctx -> runCategoryRule(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "id"),
                                                        StringArgumentType.getString(ctx, "tagId"),
                                                        true, true)))))
                        .then(Commands.m_82127_("exclude_item")
                                .then(Commands.m_82129_("id", StringArgumentType.word())
                                        .then(Commands.m_82129_("itemId", StringArgumentType.string())
                                                .executes(ctx -> runCategoryRule(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "id"),
                                                        StringArgumentType.getString(ctx, "itemId"),
                                                        false, false)))))
                        .then(Commands.m_82127_("set_cap")
                                .then(Commands.m_82129_("id", StringArgumentType.word())
                                        .then(Commands.m_82129_("cap", LongArgumentType.longArg(0L, CapacityPolicy.ABSOLUTE_HARD_CAP))
                                                .executes(ctx -> runCategoryCap(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "id"),
                                                        LongArgumentType.getLong(ctx, "cap"))))))
                        .then(Commands.m_82127_("set_item_cap")
                                .then(Commands.m_82129_("itemId", StringArgumentType.string())
                                        .then(Commands.m_82129_("cap", LongArgumentType.longArg(0L, CapacityPolicy.ABSOLUTE_HARD_CAP))
                                                .executes(ctx -> runItemCap(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "itemId"),
                                                        LongArgumentType.getLong(ctx, "cap"))))))
                        .then(Commands.m_82127_("remove")
                                .then(Commands.m_82129_("id", StringArgumentType.word())
                                        .executes(ctx -> runCategoryRemove(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "id")))))));
    }

    private static int runResync(CommandSourceStack src) {
        try {
            ServerPlayer p = src.m_81375_();
            if (VaultActionHandler.requestManualResync(p)) {
                src.m_288197_(() -> Component.m_237110_(
                        "cmd.inventorycollections.resync.done",
                        VaultNetwork.getCurrentGeneration(p.m_20148_())
                ), false);
                return 1;
            }
            src.m_81352_(Component.m_237115_("cmd.inventorycollections.resync.cooldown"));
            return 0;
        } catch (Exception e) {
            src.m_81352_(Component.m_237113_(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    /**
     * Strictly READ-ONLY diagnostic command: never mutates or reconciles the vault ledger.
     */
    private static int runDiag(CommandSourceStack src) {
        try {
            ServerPlayer p = src.m_81375_();
            int gen = VaultNetwork.getCurrentGeneration(p.m_20148_());
            boolean pendingLoan = QuiverAmmoManager.hasPendingLoan(p.m_20148_());
            boolean menuMatch = (p.f_36096_ == p.f_36095_);
            boolean carriedEmpty = p.f_36095_.m_142621_().m_41619_();
            String lastReject = VaultActionHandler.getLastRejectReason(p.m_20148_());
            boolean dbg = InventoryCollectionsServerConfig.isDebugSyncLogging();

            p.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
                VaultLedger<CompoundTag> ledger = vault.getLedger();
                boolean idxOk = ledger.isIndexConsistent();
                src.m_288197_(() -> Component.m_237110_(
                        "cmd.inventorycollections.diag.header",
                        gen,
                        ledger.totalVariants(),
                        CountFormatter.formatExact(ledger.totalItems())
                ), false);
                src.m_288197_(() -> Component.m_237110_(
                        "cmd.inventorycollections.diag.state",
                        idxOk ? "OK" : "CORRUPT",
                        ledger.unresolvedRecords().size(),
                        pendingLoan
                ), false);
                src.m_288197_(() -> Component.m_237110_(
                        "cmd.inventorycollections.diag.flags",
                        menuMatch,
                        carriedEmpty,
                        dbg,
                        lastReject
                ), false);
            });
            return 1;
        } catch (Exception e) {
            src.m_81352_(Component.m_237113_(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runStatus(CommandSourceStack src) {
        try {
            ServerPlayer p = src.m_81375_();
            QuiverAmmoManager.reconcile(p);
            p.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
                VaultLedger<CompoundTag> ledger = vault.getLedger();
                List<CategoryDefinition> cats = vault.resolveEffectiveCategories(InventoryCollectionsServerConfig.buildServerPresets());
                CapacityPolicy policy = InventoryCollectionsServerConfig.buildCapacityPolicy();
                long uncategorized = countUncategorized(ledger, cats);

                src.m_288197_(() -> Component.m_237110_(
                        "cmd.inventorycollections.status.header",
                        ledger.totalVariants(),
                        CountFormatter.formatExact(ledger.totalItems()),
                        ledger.unresolvedRecords().size()
                ), false);
                src.m_288197_(() -> Component.m_237110_(
                        "cmd.inventorycollections.status.policy",
                        CountFormatter.formatExact(policy.defaultVariantCap),
                        CountFormatter.formatExact(policy.serverHardCap),
                        CountFormatter.formatExact(uncategorized)
                ), false);
                for (CategoryDefinition c : cats) {
                    if (!c.enabled || (!c.requiredMod.isEmpty() && !CollectionCatalog.isModLoaded(c.requiredMod))) continue;
                    int[] vCount = new int[1];
                    long[] iCount = new long[1];
                    for (VaultLedger.VaultEntry<CompoundTag> e : ledger.entries()) {
                        ItemStack st = CollectionCatalog.deserializeSingleStack(e.payload());
                        if (!st.m_41619_() && CollectionCatalog.matchesCategory(st, c)) {
                            vCount[0]++;
                            iCount[0] += e.count();
                        }
                    }
                    src.m_288197_(() -> Component.m_237110_(
                            "cmd.inventorycollections.status.line",
                            CollectionCatalog.resolveCategoryTitle(c),
                            vCount[0],
                            CountFormatter.formatExact(iCount[0])
                    ), false);
                }
            });
            return 1;
        } catch (Exception e) {
            src.m_81352_(Component.m_237113_(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static long countUncategorized(VaultLedger<CompoundTag> ledger, List<CategoryDefinition> cats) {
        long sum = 0L;
        for (VaultLedger.VaultEntry<CompoundTag> e : ledger.entries()) {
            ItemStack st = CollectionCatalog.deserializeSingleStack(e.payload());
            if (!st.m_41619_() && CollectionCatalog.findMatchingCategories(st, cats).isEmpty()) {
                sum += e.count();
            }
        }
        return sum;
    }

    private static int runWithdrawAll(CommandSourceStack src) {
        try {
            ServerPlayer p = src.m_81375_();
            QuiverAmmoManager.reconcile(p);
            final long[] stats = new long[2];
            p.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
                VaultLedger<CompoundTag> ledger = vault.getLedger();
                for (VariantKey key : ledger.snapshotKeys()) {
                    VaultLedger.VaultEntry<CompoundTag> entry = ledger.getEntry(key);
                    if (entry == null || entry.count() <= 0L || entry.payload() == null) continue;
                    ItemStack template = CollectionCatalog.deserializeSingleStack(entry.payload());
                    if (template.m_41619_()) continue;
                    int maxStack = Math.max(1, template.m_41741_());
                    int inserted = VaultActionHandler.insertLegallyIntoMainInventory(p.m_150109_(), template, entry.count(), maxStack);
                    if (inserted > 0) {
                        ledger.withdraw(key, (long) inserted, (long) inserted);
                        stats[0] += inserted;
                    }
                }
                List<VaultLedger.UnresolvedRecord<CompoundTag>> remainingUnresolved = new ArrayList<>();
                for (VaultLedger.UnresolvedRecord<CompoundTag> ur : ledger.unresolvedRecords()) {
                    if (ur.rawPayload() == null || ur.count() <= 0L) {
                        if (ur.count() > 0L) remainingUnresolved.add(ur);
                        continue;
                    }
                    ItemStack template = CollectionCatalog.deserializeSingleStack(ur.rawPayload());
                    if (template.m_41619_()) {
                        remainingUnresolved.add(ur);
                        continue;
                    }
                    int maxStack = Math.max(1, template.m_41741_());
                    int inserted = VaultActionHandler.insertLegallyIntoMainInventory(p.m_150109_(), template, ur.count(), maxStack);
                    stats[0] += inserted;
                    long left = ur.count() - inserted;
                    if (left > 0L) {
                        remainingUnresolved.add(new VaultLedger.UnresolvedRecord<>(ur.categoryId(), ur.itemId(), left, ur.rawPayload()));
                    }
                }
                ledger.replaceUnresolved(remainingUnresolved);
                stats[1] = ledger.totalItems() + ledger.totalUnresolvedItems();
                p.f_36095_.m_38946_();
                VaultNetwork.syncToPlayer(p);
            });
            src.m_288197_(() -> Component.m_237110_(
                    "cmd.inventorycollections.withdraw_all.done",
                    CountFormatter.formatExact(stats[0]),
                    CountFormatter.formatExact(stats[1])
            ), false);
            return 1;
        } catch (Exception e) {
            src.m_81352_(Component.m_237113_(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runEjectAll(CommandSourceStack src) {
        try {
            ServerPlayer p = src.m_81375_();
            QuiverAmmoManager.reconcile(p);
            final long[] stats = new long[2];
            final boolean[] dropFailed = new boolean[1];
            p.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
                VaultLedger<CompoundTag> ledger = vault.getLedger();
                int stacksRemaining = CapacityPolicy.MAX_EJECT_STACKS_PER_BATCH;

                for (VariantKey key : ledger.snapshotKeys()) {
                    if (stacksRemaining <= 0 || dropFailed[0]) break;
                    VaultLedger.VaultEntry<CompoundTag> entry = ledger.getEntry(key);
                    if (entry == null || entry.count() <= 0L || entry.payload() == null) continue;
                    ItemStack template = CollectionCatalog.deserializeSingleStack(entry.payload());
                    if (template.m_41619_()) continue;
                    int maxStack = Math.max(1, template.m_41741_());
                    List<Integer> chunks = VaultLedger.splitBoundedBatch(entry.count(), maxStack, stacksRemaining);
                    long droppedHere = 0L;
                    for (int chunk : chunks) {
                        ItemStack st = template.m_41777_();
                        st.m_41764_(chunk);
                        ItemEntity entity = p.m_36176_(st, false);
                        // Verify world accepted the spawned ItemEntity BEFORE deducting from vault!
                        if (entity == null || entity.m_213877_() || !entity.m_6084_()) {
                            dropFailed[0] = true;
                            break;
                        }
                        droppedHere += chunk;
                        stacksRemaining--;
                    }
                    if (droppedHere > 0L) {
                        ledger.withdraw(key, droppedHere, droppedHere);
                        stats[0] += droppedHere;
                    }
                }

                List<VaultLedger.UnresolvedRecord<CompoundTag>> stillUnresolved = new ArrayList<>();
                for (VaultLedger.UnresolvedRecord<CompoundTag> ur : ledger.unresolvedRecords()) {
                    if (stacksRemaining <= 0 || dropFailed[0] || ur.rawPayload() == null || ur.count() <= 0L) {
                        if (ur.count() > 0L) stillUnresolved.add(ur);
                        continue;
                    }
                    ItemStack template = CollectionCatalog.deserializeSingleStack(ur.rawPayload());
                    if (template.m_41619_()) {
                        stillUnresolved.add(ur);
                        continue;
                    }
                    int maxStack = Math.max(1, template.m_41741_());
                    List<Integer> chunks = VaultLedger.splitBoundedBatch(ur.count(), maxStack, stacksRemaining);
                    long droppedHere = 0L;
                    for (int chunk : chunks) {
                        ItemStack st = template.m_41777_();
                        st.m_41764_(chunk);
                        ItemEntity entity = p.m_36176_(st, false);
                        if (entity == null || entity.m_213877_() || !entity.m_6084_()) {
                            dropFailed[0] = true;
                            break;
                        }
                        droppedHere += chunk;
                        stacksRemaining--;
                    }
                    stats[0] += droppedHere;
                    long left = ur.count() - droppedHere;
                    if (left > 0L) {
                        stillUnresolved.add(new VaultLedger.UnresolvedRecord<>(ur.categoryId(), ur.itemId(), left, ur.rawPayload()));
                    }
                }
                ledger.replaceUnresolved(stillUnresolved);
                stats[1] = ledger.totalItems() + ledger.totalUnresolvedItems();
                p.f_36095_.m_38946_();
                VaultNetwork.syncToPlayer(p);
            });
            if (dropFailed[0]) {
                src.m_81352_(Component.m_237110_("cmd.inventorycollections.eject_all.aborted",
                        CountFormatter.formatExact(stats[0]), CountFormatter.formatExact(stats[1])));
            } else if (stats[1] > 0L) {
                src.m_288197_(() -> Component.m_237110_(
                        "cmd.inventorycollections.eject_all.batch",
                        CountFormatter.formatExact(stats[0]),
                        CapacityPolicy.MAX_EJECT_STACKS_PER_BATCH,
                        CountFormatter.formatExact(stats[1])
                ), false);
            } else {
                src.m_288197_(() -> Component.m_237110_(
                        "cmd.inventorycollections.eject_all.done",
                        CountFormatter.formatExact(stats[0])
                ), false);
            }
            return 1;
        } catch (Exception e) {
            src.m_81352_(Component.m_237113_(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runQuiverList(CommandSourceStack src) {
        try {
            ServerPlayer p = src.m_81375_();
            p.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
                List<String> qp = vault.getLedger().quiverPriority();
                src.m_288197_(() -> Component.m_237110_("cmd.inventorycollections.quiver.header", qp.size()), false);
                for (int i = 0; i < qp.size(); i++) {
                    String vid = qp.get(i);
                    int rank = i + 1;
                    VariantKey k = vault.getLedger().findKeyByVariantId(vid);
                    VaultLedger.VaultEntry<CompoundTag> entry = k == null ? null : vault.getLedger().getEntry(k);
                    long cnt = entry == null ? 0L : entry.count();
                    Component label = (entry != null && entry.payload() != null)
                            ? CollectionCatalog.formatStackDisplayName(CollectionCatalog.deserializeSingleStack(entry.payload()), k.itemId())
                            : Component.m_237113_(k != null ? k.itemId() : vid.substring(0, Math.min(8, vid.length())));
                    src.m_288197_(() -> Component.m_237113_("  #" + rank + " ").m_7220_(label)
                            .m_130946_(" (" + CountFormatter.formatExact(cnt) + ")"), false);
                }
            });
            return 1;
        } catch (Exception e) {
            src.m_81352_(Component.m_237113_(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runQuiverMove(CommandSourceStack src, String variantId, int rank) {
        try {
            ServerPlayer p = src.m_81375_();
            final Component[] nameHolder = new Component[1];
            final boolean[] changed = new boolean[1];
            p.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
                changed[0] = vault.getLedger().moveQuiverPriority(variantId, rank);
                VariantKey k = vault.getLedger().findKeyByVariantId(variantId);
                VaultLedger.VaultEntry<CompoundTag> entry = k == null ? null : vault.getLedger().getEntry(k);
                nameHolder[0] = (entry != null && entry.payload() != null)
                        ? CollectionCatalog.formatStackDisplayName(CollectionCatalog.deserializeSingleStack(entry.payload()), k.itemId())
                        : Component.m_237113_(k != null ? k.itemId() : variantId.substring(0, Math.min(8, variantId.length())));
                if (changed[0]) VaultNetwork.syncToPlayer(p);
            });
            Component label = nameHolder[0] == null ? Component.m_237113_(variantId) : nameHolder[0];
            src.m_288197_(() -> Component.m_237110_("cmd.inventorycollections.quiver.updated", label, rank), false);
            return 1;
        } catch (Exception e) {
            src.m_81352_(Component.m_237113_(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runQuiverClear(CommandSourceStack src) {
        try {
            ServerPlayer p = src.m_81375_();
            p.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
                vault.getLedger().clearQuiverPriority();
                VaultNetwork.syncToPlayer(p);
            });
            src.m_288197_(() -> Component.m_237115_("cmd.inventorycollections.quiver.cleared"), false);
            return 1;
        } catch (Exception e) {
            src.m_81352_(Component.m_237113_(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runCategoryList(CommandSourceStack src) {
        try {
            ServerPlayer p = src.m_81375_();
            p.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
                List<CategoryDefinition> cats = vault.resolveEffectiveCategories(InventoryCollectionsServerConfig.buildServerPresets());
                CapacityPolicy policy = InventoryCollectionsServerConfig.buildCapacityPolicy();
                src.m_288197_(() -> Component.m_237110_("cmd.inventorycollections.cat.header", cats.size()), false);
                for (CategoryDefinition c : cats) {
                    long cap = policy.resolveEffectiveCap(Collections.singletonList(c), null,
                            vault.getPlayerVariantCaps(), InventoryCollectionsServerConfig.isAllowPlayerCapacityOverride());
                    src.m_288197_(() -> Component.m_237113_(
                            "  - " + c.id + " (" + CollectionCatalog.resolveCategoryTitle(c).getString()
                                    + ") cap=" + CountFormatter.formatExact(cap)
                                    + (c.builtinPreset ? " [preset]" : " [custom]")
                    ), false);
                }
            });
            return 1;
        } catch (Exception e) {
            src.m_81352_(Component.m_237113_(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runCategoryAdd(CommandSourceStack src, String id, String icon, String name) {
        try {
            ServerPlayer p = src.m_81375_();
            CategoryDefinition draft = new CategoryDefinition(
                    id, name, "", icon, 0, true, "", 0L,
                    Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                    Collections.emptyList(), Collections.emptyList(), false
            );
            return emitResult(src, CategoryMutationService.upsertCategory(p, draft, true));
        } catch (Exception e) {
            src.m_81352_(Component.m_237113_(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runCategoryRule(CommandSourceStack src, String id, String target, boolean include, boolean isTag) {
        try {
            ServerPlayer p = src.m_81375_();
            final CategoryDefinition[] baseHolder = new CategoryDefinition[1];
            p.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
                baseHolder[0] = vault.getCustomCategory(id);
                if (baseHolder[0] == null) {
                    for (CategoryDefinition preset : InventoryCollectionsServerConfig.buildServerPresets()) {
                        if (preset.id.equals(id)) { baseHolder[0] = preset; break; }
                    }
                }
            });
            if (baseHolder[0] == null) {
                src.m_81352_(Component.m_237110_("cmd.inventorycollections.cat.not_found", id));
                return 0;
            }
            String norm = isTag ? CategoryDefinition.normalizeTagId(target) : target.trim();
            if (!CategoryDefinition.isValidResourceId(norm)) {
                src.m_81352_(Component.m_237115_("cmd.inventorycollections.cat.bad_rl"));
                return 0;
            }
            CategoryDefinition updated = baseHolder[0].withAddedRules(
                    include && !isTag ? Collections.singletonList(norm) : Collections.emptyList(),
                    include && isTag ? Collections.singletonList(norm) : Collections.emptyList(),
                    !include && !isTag ? Collections.singletonList(norm) : Collections.emptyList(),
                    !include && isTag ? Collections.singletonList(norm) : Collections.emptyList()
            );
            return emitResult(src, CategoryMutationService.upsertCategory(p, updated, false));
        } catch (Exception e) {
            src.m_81352_(Component.m_237113_(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runCategoryCap(CommandSourceStack src, String id, long cap) {
        try {
            ServerPlayer p = src.m_81375_();
            final CategoryDefinition[] baseHolder = new CategoryDefinition[1];
            p.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
                baseHolder[0] = vault.getCustomCategory(id);
                if (baseHolder[0] == null) {
                    for (CategoryDefinition preset : InventoryCollectionsServerConfig.buildServerPresets()) {
                        if (preset.id.equals(id)) { baseHolder[0] = preset; break; }
                    }
                }
            });
            if (baseHolder[0] == null) {
                src.m_81352_(Component.m_237110_("cmd.inventorycollections.cat.not_found", id));
                return 0;
            }
            return emitResult(src, CategoryMutationService.upsertCategory(p, baseHolder[0].withCapacityOverride(cap), false));
        } catch (Exception e) {
            src.m_81352_(Component.m_237113_(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runItemCap(CommandSourceStack src, String itemId, long cap) {
        try {
            ServerPlayer p = src.m_81375_();
            return emitResult(src, CategoryMutationService.setPlayerVariantCap(p, itemId, cap));
        } catch (Exception e) {
            src.m_81352_(Component.m_237113_(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int runCategoryRemove(CommandSourceStack src, String id) {
        try {
            ServerPlayer p = src.m_81375_();
            return emitResult(src, CategoryMutationService.deleteOrResetCategory(p, id));
        } catch (Exception e) {
            src.m_81352_(Component.m_237113_(String.valueOf(e.getMessage())));
            return 0;
        }
    }

    private static int emitResult(CommandSourceStack src, CategoryMutationService.MutationResult res) {
        if (res.ok) {
            src.m_288197_(() -> Component.m_237110_(res.messageKey, res.args), false);
            return 1;
        } else {
            src.m_81352_(Component.m_237110_(res.messageKey, res.args));
            return 0;
        }
    }
}
