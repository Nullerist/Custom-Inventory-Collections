package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.CountFormatter;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Shared server-authoritative mutation service used by BOTH {@link C2SConfigMutationPacket}
 * (in-game GUI editor) and {@link VaultCommands} (/invcoll category CLI).
 * Eliminates validation bypasses, enforces real serialized metadata sync budgets,
 * and preserves server-level permissions and mandatory exclusions.
 */
public final class CategoryMutationService {
    public static final class MutationResult {
        public final boolean ok;
        public final boolean silent;
        public final boolean actionbar;
        public final String messageKey;
        public final Object[] args;

        public MutationResult(boolean ok, String messageKey, Object... args) {
            this(ok, false, false, messageKey, args);
        }

        public static MutationResult silentOk() {
            return new MutationResult(true, true, false, "", new Object[0]);
        }

        public static MutationResult actionbarOk(String messageKey, Object... args) {
            return new MutationResult(true, false, true, messageKey, args);
        }

        private MutationResult(boolean ok, boolean silent, boolean actionbar, String messageKey, Object... args) {
            this.ok = ok;
            this.silent = silent;
            this.actionbar = actionbar;
            this.messageKey = messageKey == null ? "" : messageKey;
            this.args = args == null ? new Object[0] : args;
        }
    }

    private CategoryMutationService() {}

    public static MutationResult upsertCategory(ServerPlayer player, CategoryDefinition draft, boolean isCreate) {
        if (player == null || draft == null) {
            return new MutationResult(false, "cmd.inventorycollections.cat.bad_id");
        }
        if (!InventoryCollectionsServerConfig.isAllowPlayerCustomCategories()) {
            return new MutationResult(false, "cmd.inventorycollections.cat.disabled");
        }

        final MutationResult[] out = new MutationResult[1];
        player.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
            List<CategoryDefinition> serverPresets = InventoryCollectionsServerConfig.buildServerPresets();
            CapacityPolicy policy = InventoryCollectionsServerConfig.buildCapacityPolicy();
            boolean allowCap = InventoryCollectionsServerConfig.isAllowPlayerCapacityOverride();
            int maxCustom = InventoryCollectionsServerConfig.getMaxCategoriesPerPlayer();
            long hardCap = InventoryCollectionsServerConfig.getServerHardCap();
            int maxEntryBytes = InventoryCollectionsServerConfig.getMaxEntryNbtBytes();

            Set<String> allIds = new HashSet<>();
            CategoryDefinition serverMatch = null;
            for (CategoryDefinition p : serverPresets) {
                allIds.add(p.id);
                if (!isCreate && p.id.equals(draft.id)) serverMatch = p;
            }
            allIds.addAll(vault.getCustomCategoryMap().keySet());

            String finalId;
            if (isCreate) {
                if (draft.id != null && CategoryDefinition.isValidCategoryId(draft.id) && !allIds.contains(draft.id)) {
                    finalId = draft.id;
                } else {
                    finalId = CategoryDefinition.generateStableId(draft.displayName, allIds);
                }
            } else {
                if (!CategoryDefinition.isValidCategoryId(draft.id)) {
                    out[0] = new MutationResult(false, "cmd.inventorycollections.cat.bad_id");
                    return;
                }
                finalId = draft.id;
            }

            if (CategoryDefinition.RECOVERY_ID.equals(finalId)) {
                out[0] = new MutationResult(false, "cmd.inventorycollections.cat.bad_id");
                return;
            }

            // Enforce maxCategoriesPerPlayer on NON-preset custom categories (prevents bypass via edit seeding)
            boolean isNewNonPreset = (serverMatch == null && vault.getCustomCategory(finalId) == null);
            if (isNewNonPreset && vault.countNonPresetCustomCategories(serverPresets) >= maxCustom) {
                out[0] = new MutationResult(false, "cmd.inventorycollections.cat.limit");
                return;
            }

            // Validate icon & rules strictly
            if (!CategoryDefinition.isValidResourceId(draft.iconItemId)) {
                out[0] = new MutationResult(false, "cmd.inventorycollections.cat.bad_rl");
                return;
            }
            if (draft.includeItems.size() > CategoryDefinition.MAX_RULES_PER_LIST
                    || draft.includeTags.size() > CategoryDefinition.MAX_RULES_PER_LIST
                    || draft.excludeItems.size() > CategoryDefinition.MAX_RULES_PER_LIST
                    || draft.excludeTags.size() > CategoryDefinition.MAX_RULES_PER_LIST
                    || draft.totalRuleCount() > CategoryDefinition.MAX_TOTAL_RULES) {
                out[0] = new MutationResult(false, "cmd.inventorycollections.cat.rule_limit");
                return;
            }

            long safeCap;
            if (allowCap) {
                safeCap = draft.capacityOverride <= 0L ? 0L : Math.min(draft.capacityOverride, hardCap);
            } else {
                CategoryDefinition existing = vault.getCustomCategory(finalId);
                safeCap = serverMatch != null ? serverMatch.capacityOverride : (existing == null ? 0L : existing.capacityOverride);
            }

            int order = draft.order;
            if (isCreate && order == 0) {
                order = 100 + (vault.countNonPresetCustomCategories(serverPresets) + 1) * 10;
            }

            CategoryDefinition toStore;
            if (serverMatch != null) {
                // Preserve server's mandatory exclusions, requiredMod, and builtin flags!
                List<String> mergedExcItems = new ArrayList<>(serverMatch.excludeItems);
                mergedExcItems.addAll(draft.excludeItems);
                List<String> mergedExcTags = new ArrayList<>(serverMatch.excludeTags);
                mergedExcTags.addAll(draft.excludeTags);
                toStore = new CategoryDefinition(
                        serverMatch.id,
                        draft.displayName,
                        serverMatch.translationKey,
                        draft.iconItemId,
                        order,
                        draft.enabled,
                        serverMatch.requiredMod,
                        safeCap,
                        draft.includeItems,
                        draft.includeTags,
                        serverMatch.includeBuiltins,
                        mergedExcItems,
                        mergedExcTags,
                        serverMatch.builtinPreset
                );
            } else {
                toStore = new CategoryDefinition(
                        finalId,
                        draft.displayName.isEmpty() ? finalId : draft.displayName,
                        "",
                        draft.iconItemId,
                        order,
                        draft.enabled,
                        "",
                        safeCap,
                        draft.includeItems,
                        draft.includeTags,
                        Collections.emptyList(),
                        draft.excludeItems,
                        draft.excludeTags,
                        false
                );
            }

            // Snapshot & verify TRUE serialized sync budget BEFORE committing!
            CategoryDefinition prev = vault.getCustomCategory(finalId);
            vault.putCustomCategory(toStore);
            List<CategoryDefinition> effectiveAfter = vault.resolveEffectiveCategories(serverPresets);
            int exactSyncSize = vault.measureExactSyncSize(effectiveAfter, policy, maxEntryBytes);
            if (exactSyncSize > SyncChunkProtocol.MAX_TOTAL_BYTES - 2048) {
                if (prev == null) vault.removeCustomCategory(finalId);
                else vault.putCustomCategory(prev);
                out[0] = new MutationResult(false, "msg.inventorycollections.max_variants_reached");
                return;
            }

            VaultNetwork.syncToPlayer(player);
            out[0] = new MutationResult(true, isCreate ? "cmd.inventorycollections.cat.added" : "cmd.inventorycollections.cat.updated", finalId);
        });
        return out[0] != null ? out[0] : new MutationResult(false, "cmd.inventorycollections.cat.not_found", draft.id);
    }

    public static MutationResult deleteOrResetCategory(ServerPlayer player, String id) {
        if (player == null || !CategoryDefinition.isValidCategoryId(id)) {
            return new MutationResult(false, "cmd.inventorycollections.cat.bad_id");
        }
        if (!InventoryCollectionsServerConfig.isAllowPlayerCustomCategories()) {
            return new MutationResult(false, "cmd.inventorycollections.cat.disabled");
        }
        final MutationResult[] out = new MutationResult[1];
        player.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
            if (!vault.removeCustomCategory(id)) {
                out[0] = new MutationResult(false, "cmd.inventorycollections.cat.not_found", id);
                return;
            }
            VaultNetwork.syncToPlayer(player);
            out[0] = new MutationResult(true, "cmd.inventorycollections.cat.removed", id);
        });
        return out[0] != null ? out[0] : new MutationResult(false, "cmd.inventorycollections.cat.not_found", id);
    }

    public static MutationResult reorderCategory(ServerPlayer player, String id, int delta) {
        if (player == null || !CategoryDefinition.isValidCategoryId(id) || delta == 0) {
            return new MutationResult(false, "cmd.inventorycollections.cat.bad_id");
        }
        if (!InventoryCollectionsServerConfig.isAllowPlayerCustomCategories()) {
            return new MutationResult(false, "cmd.inventorycollections.cat.disabled");
        }
        final MutationResult[] out = new MutationResult[1];
        player.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
            List<CategoryDefinition> serverPresets = InventoryCollectionsServerConfig.buildServerPresets();
            List<CategoryDefinition> effective = vault.resolveEffectiveCategories(serverPresets);
            int idx = -1;
            for (int i = 0; i < effective.size(); i++) {
                if (effective.get(i).id.equals(id)) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) {
                out[0] = new MutationResult(false, "cmd.inventorycollections.cat.not_found", id);
                return;
            }
            int swapIdx = delta < 0 ? idx - 1 : idx + 1;
            if (swapIdx < 0 || swapIdx >= effective.size()) {
                out[0] = new MutationResult(true, "cmd.inventorycollections.cat.updated", id);
                return;
            }
            // Re-index cleanly by 10s after swap so ordering stays deterministic across reloads.
            CategoryDefinition moved = effective.get(idx);
            CategoryDefinition other = effective.get(swapIdx);
            effective.set(idx, other);
            effective.set(swapIdx, moved);
            for (int i = 0; i < effective.size(); i++) {
                CategoryDefinition c = effective.get(i);
                int newOrder = (i + 1) * 10;
                if (c.order != newOrder) {
                    vault.putCustomCategory(c.withOrder(newOrder));
                }
            }
            VaultNetwork.syncToPlayer(player);
            out[0] = new MutationResult(true, "cmd.inventorycollections.cat.updated", id);
        });
        return out[0] != null ? out[0] : new MutationResult(false, "cmd.inventorycollections.cat.not_found", id);
    }

    public static MutationResult setPlayerVariantCap(ServerPlayer player, String targetId, long cap) {
        if (player == null || targetId == null || targetId.trim().isEmpty()) {
            return new MutationResult(false, "cmd.inventorycollections.cat.bad_rl");
        }
        if (!InventoryCollectionsServerConfig.isAllowPlayerCapacityOverride()) {
            return new MutationResult(false, "cmd.inventorycollections.cat.cap_disabled");
        }
        String norm = targetId.trim().toLowerCase();
        boolean isHex64 = norm.length() == 64 && norm.matches("[0-9a-f]{64}");
        if (!isHex64 && !CategoryDefinition.isValidResourceId(norm)) {
            return new MutationResult(false, "cmd.inventorycollections.cat.bad_rl");
        }

        final MutationResult[] out = new MutationResult[1];
        player.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
            if (cap > 0L && !vault.getPlayerVariantCaps().containsKey(norm)
                    && vault.getPlayerVariantCaps().size() >= CapacityPolicy.MAX_PLAYER_VARIANT_CAPS) {
                out[0] = new MutationResult(false, "msg.inventorycollections.max_variants_reached");
                return;
            }
            long hardCap = InventoryCollectionsServerConfig.getServerHardCap();
            long safe = cap <= 0L ? 0L : Math.min(cap, hardCap);
            Long prev = vault.getPlayerVariantCaps().get(norm);
            vault.setPlayerVariantCap(norm, safe);

            List<CategoryDefinition> effective = vault.resolveEffectiveCategories(InventoryCollectionsServerConfig.buildServerPresets());
            CapacityPolicy policy = InventoryCollectionsServerConfig.buildCapacityPolicy();
            int size = vault.measureExactSyncSize(effective, policy, InventoryCollectionsServerConfig.getMaxEntryNbtBytes());
            if (size > SyncChunkProtocol.MAX_TOTAL_BYTES - 2048) {
                vault.setPlayerVariantCap(norm, prev == null ? 0L : prev);
                out[0] = new MutationResult(false, "msg.inventorycollections.max_variants_reached");
                return;
            }
            VaultNetwork.syncToPlayer(player);
            out[0] = new MutationResult(true, "cmd.inventorycollections.cat.cap_set", norm, CountFormatter.formatExact(safe));
        });
        return out[0] != null ? out[0] : new MutationResult(false, "cmd.inventorycollections.cat.bad_rl");
    }

    public static void notifyPlayer(ServerPlayer player, MutationResult res) {
        if (player == null || res == null || res.silent || res.messageKey.isEmpty()) return;
        player.m_5661_(Component.m_237110_(res.messageKey, res.args), res.actionbar);
    }

    public static MutationResult updateQuiverPriority(ServerPlayer player, String variantId, int mode) {
        return updateQuiverPriority(player, variantId, mode, true);
    }

    public static MutationResult updateQuiverPriority(ServerPlayer player, String variantId, int mode, boolean notifyClient) {
        if (player == null) return new MutationResult(false, "cmd.inventorycollections.cat.bad_id");
        final MutationResult[] out = new MutationResult[1];
        player.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
            if (mode < 0) {
                boolean changed = vault.getLedger().clearQuiverPriority();
                if (!changed) {
                    out[0] = MutationResult.silentOk();
                    return;
                }
                VaultNetwork.syncToPlayer(player);
                out[0] = notifyClient
                        ? MutationResult.actionbarOk("msg.inventorycollections.quiver.cleared")
                        : MutationResult.silentOk();
                return;
            }
            if (variantId == null || variantId.length() != 64 || !variantId.matches("[0-9a-f]{64}")) {
                out[0] = new MutationResult(false, "cmd.inventorycollections.cat.bad_rl");
                return;
            }
            dev.nullerist.invcoll.core.VariantKey k = vault.getLedger().findKeyByVariantId(variantId);
            dev.nullerist.invcoll.core.VaultLedger.VaultEntry<CompoundTag> e = k == null ? null : vault.getLedger().getEntry(k);
            Component arrowName = (e != null && e.payload() != null)
                    ? CollectionCatalog.formatStackDisplayName(CollectionCatalog.deserializeSingleStack(e.payload()), k.itemId())
                    : Component.m_237113_(k != null ? k.itemId() : variantId.substring(0, 8));

            if (mode == 0) {
                boolean changed = vault.getLedger().removeFromQuiverPriority(variantId);
                if (!changed) {
                    out[0] = MutationResult.silentOk();
                    return;
                }
                VaultNetwork.syncToPlayer(player);
                out[0] = notifyClient
                        ? MutationResult.actionbarOk("msg.inventorycollections.quiver.unpinned", arrowName)
                        : MutationResult.silentOk();
            } else {
                boolean changed = vault.getLedger().moveQuiverPriority(variantId, 0);
                if (!changed) {
                    out[0] = MutationResult.silentOk();
                    return;
                }
                VaultNetwork.syncToPlayer(player);
                out[0] = notifyClient
                        ? MutationResult.actionbarOk("msg.inventorycollections.quiver.pinned", arrowName, 1)
                        : MutationResult.silentOk();
            }
        });
        return out[0] != null ? out[0] : new MutationResult(false, "cmd.inventorycollections.cat.bad_rl");
    }

    public static MutationResult batchSetPlayerVariantCaps(ServerPlayer player, Map<String, Long> changes) {
        if (player == null || changes == null || changes.isEmpty()) {
            return new MutationResult(true, "cmd.inventorycollections.cat.updated", "caps");
        }
        if (!InventoryCollectionsServerConfig.isAllowPlayerCapacityOverride()) {
            return new MutationResult(false, "cmd.inventorycollections.cat.cap_disabled");
        }
        final MutationResult[] out = new MutationResult[1];
        player.getCapability(VaultCapability.VAULT_CAP).ifPresent(vault -> {
            Map<String, Long> backup = new LinkedHashMap<>(vault.getPlayerVariantCaps());
            long hardCap = InventoryCollectionsServerConfig.getServerHardCap();
            for (Map.Entry<String, Long> e : changes.entrySet()) {
                String norm = e.getKey() == null ? "" : e.getKey().trim().toLowerCase();
                boolean isHex64 = norm.length() == 64 && norm.matches("[0-9a-f]{64}");
                if (!isHex64 && !CategoryDefinition.isValidResourceId(norm)) continue;
                long cap = e.getValue() == null ? 0L : e.getValue();
                if (cap > 0L && !vault.getPlayerVariantCaps().containsKey(norm)
                        && vault.getPlayerVariantCaps().size() >= CapacityPolicy.MAX_PLAYER_VARIANT_CAPS) {
                    continue;
                }
                vault.setPlayerVariantCap(norm, cap <= 0L ? 0L : Math.min(cap, hardCap));
            }
            List<CategoryDefinition> effective = vault.resolveEffectiveCategories(InventoryCollectionsServerConfig.buildServerPresets());
            CapacityPolicy policy = InventoryCollectionsServerConfig.buildCapacityPolicy();
            int size = vault.measureTrueUnboundedSyncBytes(effective, policy);
            if (size > SyncChunkProtocol.MAX_TOTAL_BYTES - 2048) {
                for (String k : new ArrayList<>(vault.getPlayerVariantCaps().keySet())) vault.removePlayerVariantCap(k);
                for (Map.Entry<String, Long> e : backup.entrySet()) vault.setPlayerVariantCap(e.getKey(), e.getValue());
                out[0] = new MutationResult(false, "msg.inventorycollections.max_variants_reached");
                return;
            }
            VaultNetwork.syncToPlayer(player);
            out[0] = new MutationResult(true, "cmd.inventorycollections.cat.cap_batch_saved", changes.size());
        });
        return out[0] != null ? out[0] : new MutationResult(false, "cmd.inventorycollections.cat.bad_rl");
    }
}
