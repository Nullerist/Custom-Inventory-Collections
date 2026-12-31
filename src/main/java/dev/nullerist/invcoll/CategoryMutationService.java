package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.CountFormatter;
import dev.nullerist.invcoll.core.SyncChunkProtocol;
import dev.nullerist.invcoll.core.VariantKey;
import dev.nullerist.invcoll.core.VaultLedger;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Shared server-authoritative category & capacity mutation service for NeoForge 1.21.1.
 * All untrusted requests are validated strictly BEFORE constructing {@link CategoryDefinition}.
 * Dedicated-server safe: zero client class imports.
 */
public final class CategoryMutationService {
    public record CategoryUpsertRequest(
            String requestedId,
            String displayName,
            String iconItemId,
            int order,
            boolean enabled,
            long capacityOverride,
            List<String> includeItems,
            List<String> includeTags,
            List<String> excludeItems,
            List<String> excludeTags
    ) {}

    public record MutationPolicy(
            List<CategoryDefinition> serverPresets,
            CapacityPolicy capacityPolicy,
            boolean allowPlayerCustomCategories,
            boolean allowPlayerCapacityOverride,
            int maxCategoriesPerPlayer,
            long serverHardCap,
            int maxEntryNbtBytes,
            Predicate<String> modLoadedCheck
    ) {
        public static MutationPolicy fromServerConfig() {
            return new MutationPolicy(
                    InventoryCollectionsServerConfig.buildServerPresets(),
                    InventoryCollectionsServerConfig.buildCapacityPolicy(),
                    InventoryCollectionsServerConfig.isAllowPlayerCustomCategories(),
                    InventoryCollectionsServerConfig.isAllowPlayerCapacityOverride(),
                    InventoryCollectionsServerConfig.getMaxCategoriesPerPlayer(),
                    InventoryCollectionsServerConfig.getServerHardCap(),
                    InventoryCollectionsServerConfig.getMaxEntryNbtBytes(),
                    CollectionCatalog::isModLoaded
            );
        }
    }

    public static final class MutationResult {
        public final boolean ok;
        public final boolean silent;
        public final boolean actionbar;
        public final String messageKey;
        public final String resolvedCategoryId;
        public final Object[] args;

        public MutationResult(boolean ok, String messageKey, Object... args) {
            this(ok, false, false, messageKey, "", args);
        }

        public static MutationResult okWithId(String messageKey, String resolvedCategoryId, Object... args) {
            return new MutationResult(true, false, false, messageKey, resolvedCategoryId, args);
        }

        public static MutationResult silentOk() {
            return new MutationResult(true, true, false, "", "", new Object[0]);
        }

        public static MutationResult actionbarOk(String messageKey, Object... args) {
            return new MutationResult(true, false, true, messageKey, "", args);
        }

        private MutationResult(boolean ok, boolean silent, boolean actionbar, String messageKey, String resolvedCategoryId, Object... args) {
            this.ok = ok;
            this.silent = silent;
            this.actionbar = actionbar;
            this.messageKey = messageKey == null ? "" : messageKey;
            this.resolvedCategoryId = resolvedCategoryId == null ? "" : resolvedCategoryId;
            this.args = args == null ? new Object[0] : args;
        }

        public List<String> stringArgs() {
            if (args.length == 0) return Collections.emptyList();
            int n = Math.min(S2CConfigMutationAckPayload.MAX_MESSAGE_ARGS, args.length);
            List<String> out = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                Object a = args[i];
                String s;
                if (a instanceof Component c) s = c.getString();
                else s = a == null ? "" : String.valueOf(a);
                if (s.length() > S2CConfigMutationAckPayload.MAX_ARG_LEN) {
                    s = s.substring(0, S2CConfigMutationAckPayload.MAX_ARG_LEN);
                }
                out.add(s);
            }
            return out;
        }
    }

    private CategoryMutationService() {}

    private static MutationResult fail(String key, Object... args) {
        return new MutationResult(false, key, args);
    }

    private static List<String> validateAndNormalizeRules(List<String> raw, boolean isTag, String[] errOut) {
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        if (raw.size() > CategoryDefinition.MAX_RULES_PER_LIST) {
            errOut[0] = "cmd.inventorycollections.cat.rule_limit";
            return null;
        }
        Set<String> norm = new LinkedHashSet<>();
        for (String elem : raw) {
            if (elem == null) {
                errOut[0] = "cmd.inventorycollections.cat.bad_rl";
                return null;
            }
            String trimmed = elem.trim();
            if (isTag) {
                String tagId = CategoryDefinition.normalizeTagId(trimmed);
                if (tagId.isEmpty() || !CategoryDefinition.isValidResourceId(tagId)) {
                    errOut[0] = "cmd.inventorycollections.cat.bad_rl";
                    return null;
                }
                norm.add(tagId);
            } else {
                if (trimmed.isEmpty() || trimmed.startsWith("#") || !CategoryDefinition.isValidResourceId(trimmed)) {
                    errOut[0] = "cmd.inventorycollections.cat.bad_rl";
                    return null;
                }
                norm.add(trimmed.toLowerCase(Locale.ROOT));
            }
        }
        return new ArrayList<>(norm);
    }

    public static MutationResult upsertCategory(ServerPlayer player, CategoryDefinition draft, boolean isCreate) {
        if (player == null || draft == null) {
            return fail("cmd.inventorycollections.malformed_packet");
        }
        CategoryUpsertRequest req = new CategoryUpsertRequest(
                draft.id, draft.displayName, draft.iconItemId, draft.order, draft.enabled, draft.capacityOverride,
                draft.includeItems, draft.includeTags, draft.excludeItems, draft.excludeTags
        );
        return upsertCategory(player, req, isCreate);
    }

    public static MutationResult upsertCategory(ServerPlayer player, CategoryUpsertRequest req, boolean isCreate) {
        if (player == null) return fail("cmd.inventorycollections.malformed_packet");
        VaultAttachment.PlayerVault vault = player.getData(VaultAttachment.vaultType());
        return upsertCategory(vault, MutationPolicy.fromServerConfig(), req, isCreate, () -> VaultNetwork.syncToPlayer(player));
    }

    public static MutationResult upsertCategory(
            VaultAttachment.PlayerVault vault,
            MutationPolicy policy,
            CategoryUpsertRequest req,
            boolean isCreate,
            Runnable onMutatedSync
    ) {
        if (vault == null || policy == null || req == null) {
            return fail("cmd.inventorycollections.malformed_packet");
        }
        if (!policy.allowPlayerCustomCategories()) {
            return fail("cmd.inventorycollections.cat.disabled");
        }
        if (req.capacityOverride() < 0L) {
            return fail("cmd.inventorycollections.malformed_packet");
        }

        List<CategoryDefinition> serverPresets = policy.serverPresets() == null ? Collections.emptyList() : policy.serverPresets();
        Map<String, CategoryDefinition> presetById = new LinkedHashMap<>();
        Set<String> allIds = new LinkedHashSet<>();
        for (CategoryDefinition p : serverPresets) {
            if (p != null) {
                presetById.put(p.id, p);
                allIds.add(p.id);
            }
        }
        allIds.addAll(vault.getCustomCategoryMap().keySet());

        String rawId = req.requestedId() == null ? "" : req.requestedId().trim();
        String cleanName = CategoryDefinition.clampName(req.displayName());

        String finalId;
        CategoryDefinition serverMatch = null;
        CategoryDefinition existingCustom = null;

        if (isCreate) {
            if (rawId.isEmpty()) {
                if (cleanName.isEmpty()) {
                    return fail("gui.inventorycollections.editor.need_name");
                }
                finalId = CategoryDefinition.generateStableId(cleanName, allIds);
            } else {
                if (CategoryDefinition.RECOVERY_ID.equals(rawId) || !CategoryDefinition.isValidCategoryId(rawId)) {
                    return fail("cmd.inventorycollections.cat.bad_id");
                }
                if (presetById.containsKey(rawId)) {
                    return fail("cmd.inventorycollections.cat.bad_id");
                }
                if (allIds.contains(rawId)) {
                    finalId = CategoryDefinition.generateStableId(cleanName.isEmpty() ? rawId : cleanName, allIds);
                } else {
                    finalId = rawId;
                }
            }
        } else {
            if (rawId.isEmpty() || CategoryDefinition.RECOVERY_ID.equals(rawId) || !CategoryDefinition.isValidCategoryId(rawId)) {
                return fail("cmd.inventorycollections.cat.bad_id");
            }
            serverMatch = presetById.get(rawId);
            existingCustom = vault.getCustomCategory(rawId);
            if (serverMatch == null && existingCustom == null) {
                return fail("cmd.inventorycollections.cat.not_found", rawId);
            }
            if (serverMatch != null && !serverMatch.requiredMod.isEmpty()) {
                Predicate<String> modCheck = policy.modLoadedCheck() == null ? m -> false : policy.modLoadedCheck();
                if (!modCheck.test(serverMatch.requiredMod)) {
                    return fail("cmd.inventorycollections.cat.not_found", rawId);
                }
            }
            if (serverMatch == null && cleanName.isEmpty()) {
                return fail("gui.inventorycollections.editor.need_name");
            }
            finalId = rawId;
        }

        if (CategoryDefinition.RECOVERY_ID.equals(finalId) || !CategoryDefinition.isValidCategoryId(finalId)) {
            return fail("cmd.inventorycollections.cat.bad_id");
        }

        boolean isNewNonPreset = (serverMatch == null && vault.getCustomCategory(finalId) == null);
        if (isNewNonPreset && vault.countNonPresetCustomCategories(serverPresets) >= policy.maxCategoriesPerPlayer()) {
            return fail("cmd.inventorycollections.cat.limit");
        }

        String rawIcon = req.iconItemId() == null ? "" : req.iconItemId().trim();
        if (rawIcon.isEmpty() || rawIcon.startsWith("#") || !CategoryDefinition.isValidResourceId(rawIcon)) {
            return fail("cmd.inventorycollections.cat.bad_rl");
        }
        String normIcon = rawIcon.toLowerCase(Locale.ROOT);

        String[] ruleErr = new String[1];
        List<String> normIncItems = validateAndNormalizeRules(req.includeItems(), false, ruleErr);
        if (normIncItems == null) return fail(ruleErr[0]);
        List<String> normIncTags = validateAndNormalizeRules(req.includeTags(), true, ruleErr);
        if (normIncTags == null) return fail(ruleErr[0]);
        List<String> normExcItems = validateAndNormalizeRules(req.excludeItems(), false, ruleErr);
        if (normExcItems == null) return fail(ruleErr[0]);
        List<String> normExcTags = validateAndNormalizeRules(req.excludeTags(), true, ruleErr);
        if (normExcTags == null) return fail(ruleErr[0]);

        int totalRules = normIncItems.size() + normIncTags.size() + normExcItems.size() + normExcTags.size();
        if (totalRules > CategoryDefinition.MAX_TOTAL_RULES) {
            return fail("cmd.inventorycollections.cat.rule_limit");
        }

        long safeCap;
        if (policy.allowPlayerCapacityOverride()) {
            safeCap = req.capacityOverride() <= 0L ? 0L : Math.min(req.capacityOverride(), policy.serverHardCap());
        } else {
            safeCap = serverMatch != null ? serverMatch.capacityOverride : (existingCustom == null ? 0L : existingCustom.capacityOverride);
        }

        int order = req.order();
        if (isCreate && order == 0) {
            order = 100 + (vault.countNonPresetCustomCategories(serverPresets) + 1) * 10;
        }

        CategoryDefinition toStore;
        if (serverMatch != null) {
            List<String> mergedExcItems = new ArrayList<>(serverMatch.excludeItems);
            mergedExcItems.addAll(normExcItems);
            List<String> mergedExcTags = new ArrayList<>(serverMatch.excludeTags);
            mergedExcTags.addAll(normExcTags);
            toStore = new CategoryDefinition(
                    serverMatch.id, cleanName, serverMatch.translationKey, normIcon,
                    order, req.enabled(), serverMatch.requiredMod, safeCap,
                    normIncItems, normIncTags, serverMatch.includeBuiltins,
                    mergedExcItems, mergedExcTags, serverMatch.builtinPreset
            );
        } else {
            toStore = new CategoryDefinition(
                    finalId, cleanName.isEmpty() ? finalId : cleanName, "", normIcon,
                    order, req.enabled(), "", safeCap,
                    normIncItems, normIncTags, Collections.emptyList(),
                    normExcItems, normExcTags, false
            );
        }

        CategoryDefinition prev = vault.getCustomCategory(finalId);
        vault.putCustomCategory(toStore);
        List<CategoryDefinition> effectiveAfter = vault.resolveEffectiveCategories(serverPresets);
        if (vault.measureExactSyncSize(effectiveAfter, policy.capacityPolicy(), policy.maxEntryNbtBytes()) > SyncChunkProtocol.MAX_TOTAL_BYTES - 2048) {
            if (prev == null) vault.removeCustomCategory(finalId);
            else vault.putCustomCategory(prev);
            return fail("msg.inventorycollections.max_variants_reached");
        }
        if (onMutatedSync != null) onMutatedSync.run();
        return MutationResult.okWithId(isCreate ? "cmd.inventorycollections.cat.added" : "cmd.inventorycollections.cat.updated", finalId, finalId);
    }

    public static MutationResult deleteOrResetCategory(ServerPlayer player, String id) {
        if (player == null) return fail("cmd.inventorycollections.cat.bad_id");
        VaultAttachment.PlayerVault vault = player.getData(VaultAttachment.vaultType());
        return deleteOrResetCategory(vault, MutationPolicy.fromServerConfig(), id, () -> VaultNetwork.syncToPlayer(player));
    }

    public static MutationResult deleteOrResetCategory(
            VaultAttachment.PlayerVault vault,
            MutationPolicy policy,
            String id,
            Runnable onMutatedSync
    ) {
        if (vault == null || policy == null || id == null || !CategoryDefinition.isValidCategoryId(id)) {
            return fail("cmd.inventorycollections.cat.bad_id");
        }
        if (!policy.allowPlayerCustomCategories()) {
            return fail("cmd.inventorycollections.cat.disabled");
        }
        if (!vault.removeCustomCategory(id)) {
            return fail("cmd.inventorycollections.cat.not_found", id);
        }
        if (onMutatedSync != null) onMutatedSync.run();
        return MutationResult.okWithId("cmd.inventorycollections.cat.removed", id, id);
    }

    public static MutationResult reorderCategory(ServerPlayer player, String id, int delta) {
        if (player == null) return fail("cmd.inventorycollections.cat.bad_id");
        VaultAttachment.PlayerVault vault = player.getData(VaultAttachment.vaultType());
        return reorderCategory(vault, MutationPolicy.fromServerConfig(), id, delta, () -> VaultNetwork.syncToPlayer(player));
    }

    public static MutationResult reorderCategory(
            VaultAttachment.PlayerVault vault,
            MutationPolicy policy,
            String id,
            int delta,
            Runnable onMutatedSync
    ) {
        if (vault == null || policy == null || id == null || !CategoryDefinition.isValidCategoryId(id) || delta == 0) {
            return fail("cmd.inventorycollections.cat.bad_id");
        }
        if (!policy.allowPlayerCustomCategories()) {
            return fail("cmd.inventorycollections.cat.disabled");
        }
        List<CategoryDefinition> serverPresets = policy.serverPresets() == null ? Collections.emptyList() : policy.serverPresets();
        List<CategoryDefinition> effective = vault.resolveEffectiveCategories(serverPresets);
        int idx = -1;
        for (int i = 0; i < effective.size(); i++) {
            if (effective.get(i).id.equals(id)) { idx = i; break; }
        }
        if (idx < 0) return fail("cmd.inventorycollections.cat.not_found", id);
        int step = delta < 0 ? -1 : 1;
        int swapIdx = idx + step;
        if (swapIdx >= 0 && swapIdx < effective.size()) {
            Map<String, CategoryDefinition> backup = new LinkedHashMap<>(vault.getCustomCategoryMap());
            CategoryDefinition moved = effective.get(idx);
            effective.set(idx, effective.get(swapIdx));
            effective.set(swapIdx, moved);
            for (int i = 0; i < effective.size(); i++) {
                CategoryDefinition c = effective.get(i);
                int newOrder = (i + 1) * 10;
                if (c.order != newOrder) vault.putCustomCategory(c.withOrder(newOrder));
            }
            List<CategoryDefinition> effectiveAfter = vault.resolveEffectiveCategories(serverPresets);
            if (vault.measureExactSyncSize(effectiveAfter, policy.capacityPolicy(), policy.maxEntryNbtBytes()) > SyncChunkProtocol.MAX_TOTAL_BYTES - 2048) {
                for (String k : new ArrayList<>(vault.getCustomCategoryMap().keySet())) vault.removeCustomCategory(k);
                for (CategoryDefinition b : backup.values()) vault.putCustomCategory(b);
                return fail("msg.inventorycollections.max_variants_reached");
            }
            if (onMutatedSync != null) onMutatedSync.run();
        }
        return MutationResult.okWithId("cmd.inventorycollections.cat.updated", id, id);
    }

    public static MutationResult setPlayerVariantCap(ServerPlayer player, String targetId, long cap) {
        if (player == null) return fail("cmd.inventorycollections.cat.bad_rl");
        VaultAttachment.PlayerVault vault = player.getData(VaultAttachment.vaultType());
        return setPlayerVariantCap(vault, MutationPolicy.fromServerConfig(), targetId, cap, () -> VaultNetwork.syncToPlayer(player));
    }

    public static MutationResult setPlayerVariantCap(
            VaultAttachment.PlayerVault vault,
            MutationPolicy policy,
            String targetId,
            long cap,
            Runnable onMutatedSync
    ) {
        if (vault == null || policy == null || targetId == null || targetId.trim().isEmpty()) {
            return fail("cmd.inventorycollections.cat.bad_rl");
        }
        if (cap < 0L) {
            return fail("cmd.inventorycollections.malformed_packet");
        }
        if (!policy.allowPlayerCapacityOverride()) {
            return fail("cmd.inventorycollections.cat.cap_disabled");
        }
        String norm = targetId.trim().toLowerCase(Locale.ROOT);
        if (!isValidCapTarget(norm)) {
            return fail("cmd.inventorycollections.cat.bad_rl");
        }
        if (cap > 0L && !vault.getPlayerVariantCaps().containsKey(norm)
                && vault.getPlayerVariantCaps().size() >= CapacityPolicy.MAX_PLAYER_VARIANT_CAPS) {
            return fail("msg.inventorycollections.max_variants_reached");
        }
        long safe = cap <= 0L ? 0L : Math.min(cap, policy.serverHardCap());
        Long prev = vault.getPlayerVariantCaps().get(norm);
        vault.setPlayerVariantCap(norm, safe);
        List<CategoryDefinition> effective = vault.resolveEffectiveCategories(policy.serverPresets());
        if (vault.measureTrueUnboundedSyncBytes(effective, policy.capacityPolicy()) > SyncChunkProtocol.MAX_TOTAL_BYTES - 2048) {
            vault.setPlayerVariantCap(norm, prev == null ? 0L : prev);
            return fail("msg.inventorycollections.max_variants_reached");
        }
        if (onMutatedSync != null) onMutatedSync.run();
        return MutationResult.okWithId("cmd.inventorycollections.cat.cap_set", norm, norm, CountFormatter.formatExact(safe));
    }

    public static MutationResult batchSetPlayerVariantCaps(ServerPlayer player, Map<String, Long> changes) {
        if (player == null) return fail("cmd.inventorycollections.malformed_packet");
        VaultAttachment.PlayerVault vault = player.getData(VaultAttachment.vaultType());
        return batchSetPlayerVariantCaps(vault, MutationPolicy.fromServerConfig(), changes, () -> VaultNetwork.syncToPlayer(player));
    }

    public static MutationResult batchSetPlayerVariantCaps(
            VaultAttachment.PlayerVault vault,
            MutationPolicy policy,
            Map<String, Long> changes,
            Runnable onMutatedSync
    ) {
        if (vault == null || policy == null) {
            return fail("cmd.inventorycollections.malformed_packet");
        }
        if (changes == null || changes.isEmpty()) {
            return MutationResult.okWithId("cmd.inventorycollections.cat.updated", "caps", "caps");
        }
        if (changes.size() > CapacityPolicy.MAX_PLAYER_VARIANT_CAPS) {
            return fail("cmd.inventorycollections.malformed_packet");
        }
        if (!policy.allowPlayerCapacityOverride()) {
            return fail("cmd.inventorycollections.cat.cap_disabled");
        }

        // Atomic validation pass BEFORE mutating vault
        Map<String, Long> normalized = new LinkedHashMap<>();
        int projectedSize = vault.getPlayerVariantCaps().size();
        Set<String> projectedKeys = new LinkedHashSet<>(vault.getPlayerVariantCaps().keySet());
        for (Map.Entry<String, Long> e : changes.entrySet()) {
            if (e.getKey() == null || e.getValue() == null || e.getValue() < 0L) {
                return fail("cmd.inventorycollections.malformed_packet");
            }
            String norm = e.getKey().trim().toLowerCase(Locale.ROOT);
            if (!isValidCapTarget(norm)) {
                return fail("cmd.inventorycollections.cat.bad_rl");
            }
            long cap = e.getValue();
            if (cap <= 0L) {
                projectedKeys.remove(norm);
            } else {
                projectedKeys.add(norm);
            }
            normalized.put(norm, cap);
        }
        if (projectedKeys.size() > CapacityPolicy.MAX_PLAYER_VARIANT_CAPS) {
            return fail("msg.inventorycollections.max_variants_reached");
        }

        Map<String, Long> backup = new LinkedHashMap<>(vault.getPlayerVariantCaps());
        long hardCap = policy.serverHardCap();
        for (Map.Entry<String, Long> e : normalized.entrySet()) {
            long cap = e.getValue();
            vault.setPlayerVariantCap(e.getKey(), cap <= 0L ? 0L : Math.min(cap, hardCap));
        }
        List<CategoryDefinition> effective = vault.resolveEffectiveCategories(policy.serverPresets());
        if (vault.measureTrueUnboundedSyncBytes(effective, policy.capacityPolicy()) > SyncChunkProtocol.MAX_TOTAL_BYTES - 2048) {
            for (String k : new ArrayList<>(vault.getPlayerVariantCaps().keySet())) vault.removePlayerVariantCap(k);
            for (Map.Entry<String, Long> e : backup.entrySet()) vault.setPlayerVariantCap(e.getKey(), e.getValue());
            return fail("msg.inventorycollections.max_variants_reached");
        }
        if (onMutatedSync != null) onMutatedSync.run();
        return MutationResult.okWithId("cmd.inventorycollections.cat.cap_batch_saved", "caps", normalized.size());
    }

    private static boolean isValidCapTarget(String norm) {
        if (norm == null || norm.isEmpty() || norm.startsWith("#")) return false;
        boolean isHex64 = norm.length() == 64 && norm.matches("[0-9a-f]{64}");
        return isHex64 || CategoryDefinition.isValidResourceId(norm);
    }

    public static MutationResult updateQuiverPriority(ServerPlayer player, String variantId, int mode, boolean notifyClient) {
        if (player == null) return fail("cmd.inventorycollections.cat.bad_id");
        VaultAttachment.PlayerVault vault = player.getData(VaultAttachment.vaultType());
        return updateQuiverPriority(
                vault, variantId, mode, notifyClient,
                k -> {
                    VaultLedger.VaultEntry<CompoundTag> e = k == null ? null : vault.getLedger().getEntry(k);
                    return (e != null && e.payload() != null)
                            ? CollectionCatalog.formatStackDisplayName(CollectionCatalog.decodeSingleStack(player.registryAccess(), e.payload()), k.itemId())
                            : Component.literal(k != null ? k.itemId() : (variantId != null && variantId.length() >= 8 ? variantId.substring(0, 8) : "?"));
                },
                () -> VaultNetwork.syncToPlayer(player)
        );
    }

    public static MutationResult updateQuiverPriority(
            VaultAttachment.PlayerVault vault,
            String variantId,
            int mode,
            boolean notifyClient,
            Function<VariantKey, Component> nameResolver,
            Runnable onMutatedSync
    ) {
        if (vault == null) return fail("cmd.inventorycollections.cat.bad_id");
        if (mode < 0) {
            if (!vault.getLedger().clearQuiverPriority()) return MutationResult.silentOk();
            if (onMutatedSync != null) onMutatedSync.run();
            return notifyClient ? MutationResult.actionbarOk("msg.inventorycollections.quiver.cleared") : MutationResult.silentOk();
        }
        if (variantId == null || variantId.length() != 64 || !variantId.matches("[0-9a-f]{64}")) {
            return fail("cmd.inventorycollections.cat.bad_rl");
        }
        VariantKey k = vault.getLedger().findKeyByVariantId(variantId);
        Component arrowName = nameResolver != null
                ? nameResolver.apply(k)
                : Component.literal(k != null ? k.itemId() : variantId.substring(0, 8));
        if (mode == 0) {
            if (!vault.getLedger().removeFromQuiverPriority(variantId)) return MutationResult.silentOk();
            if (onMutatedSync != null) onMutatedSync.run();
            return notifyClient ? MutationResult.actionbarOk("msg.inventorycollections.quiver.unpinned", arrowName) : MutationResult.silentOk();
        }
        if (!vault.getLedger().moveQuiverPriority(variantId, 0)) return MutationResult.silentOk();
        if (onMutatedSync != null) onMutatedSync.run();
        return notifyClient ? MutationResult.actionbarOk("msg.inventorycollections.quiver.pinned", arrowName, 1) : MutationResult.silentOk();
    }

    public static void notifyPlayer(ServerPlayer player, MutationResult res) {
        if (player == null || res == null || res.silent || res.messageKey.isEmpty()) return;
        player.displayClientMessage(Component.translatable(res.messageKey, res.args), res.actionbar);
    }
}
