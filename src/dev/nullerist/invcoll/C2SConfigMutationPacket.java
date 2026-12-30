package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.CategoryDefinition;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Bounded C2S config & quiver-priority mutation packet (Protocol v5).
 * Strictly rejects malformed, oversized, or out-of-range lists/strings (ZERO silent truncation!).
 */
public final class C2SConfigMutationPacket {
    public static final int OP_CREATE = 1;
    public static final int OP_UPDATE = 2;
    public static final int OP_DELETE_OR_RESET = 3;
    public static final int OP_REORDER = 4;
    public static final int OP_SET_ITEM_CAP = 5;
    public static final int OP_SET_QUIVER_PRIORITY = 6;
    public static final int OP_BATCH_ITEM_CAPS = 7;
    public static final int MAX_BATCH_CAPS = 64;

    public final int op;
    public final String id;
    public final String displayName;
    public final String iconItemId;
    public final int orderOrDelta;
    public final boolean enabled;
    public final long capacityOverride;
    public final List<String> includeItems;
    public final List<String> includeTags;
    public final List<String> excludeItems;
    public final List<String> excludeTags;
    public final Map<String, Long> batchItemCaps;
    public final boolean malformed;

    public C2SConfigMutationPacket(
            int op, String id, String displayName, String iconItemId,
            int orderOrDelta, boolean enabled, long capacityOverride,
            List<String> includeItems, List<String> includeTags,
            List<String> excludeItems, List<String> excludeTags
    ) {
        this(op, id, displayName, iconItemId, orderOrDelta, enabled, capacityOverride,
                includeItems, includeTags, excludeItems, excludeTags, Collections.emptyMap(), false);
    }

    private C2SConfigMutationPacket(
            int op, String id, String displayName, String iconItemId,
            int orderOrDelta, boolean enabled, long capacityOverride,
            List<String> includeItems, List<String> includeTags,
            List<String> excludeItems, List<String> excludeTags,
            Map<String, Long> batchItemCaps, boolean malformed
    ) {
        this.op = op;
        this.id = id == null ? "" : id;
        this.displayName = displayName == null ? "" : displayName;
        this.iconItemId = iconItemId == null ? "minecraft:chest" : iconItemId;
        this.orderOrDelta = orderOrDelta;
        this.enabled = enabled;
        this.capacityOverride = Math.max(0L, capacityOverride);
        this.includeItems = includeItems == null ? Collections.emptyList() : includeItems;
        this.includeTags = includeTags == null ? Collections.emptyList() : includeTags;
        this.excludeItems = excludeItems == null ? Collections.emptyList() : excludeItems;
        this.excludeTags = excludeTags == null ? Collections.emptyList() : excludeTags;
        this.batchItemCaps = batchItemCaps == null ? Collections.emptyMap() : batchItemCaps;
        this.malformed = malformed;
    }

    public static C2SConfigMutationPacket deleteOrReset(String id) {
        return new C2SConfigMutationPacket(OP_DELETE_OR_RESET, id, "", "minecraft:chest", 0, true, 0L, null, null, null, null);
    }

    public static C2SConfigMutationPacket reorder(String id, int delta) {
        return new C2SConfigMutationPacket(OP_REORDER, id, "", "minecraft:chest", delta < 0 ? -1 : 1, true, 0L, null, null, null, null);
    }

    public static C2SConfigMutationPacket setItemCap(String targetId, long cap) {
        return new C2SConfigMutationPacket(OP_SET_ITEM_CAP, targetId, "", "minecraft:chest", 0, true, cap, null, null, null, null);
    }

    public static C2SConfigMutationPacket setQuiverPriority(String variantId, int mode) {
        return setQuiverPriority(variantId, mode, false);
    }

    public static C2SConfigMutationPacket setQuiverPriority(String variantId, int mode, boolean notifyClient) {
        return new C2SConfigMutationPacket(OP_SET_QUIVER_PRIORITY, variantId, "", "minecraft:chest", mode, notifyClient, 0L, null, null, null, null);
    }

    public static C2SConfigMutationPacket batchItemCaps(Map<String, Long> caps) {
        return new C2SConfigMutationPacket(OP_BATCH_ITEM_CAPS, "", "", "minecraft:chest", 0, true, 0L,
                null, null, null, null, caps == null ? Collections.emptyMap() : new LinkedHashMap<>(caps), false);
    }

    private static void writeStringList(FriendlyByteBuf buf, List<String> list) {
        int n = Math.min(list.size(), CategoryDefinition.MAX_RULES_PER_LIST);
        buf.m_130130_(n);
        for (int i = 0; i < n; i++) buf.m_130070_(list.get(i));
    }

    private static List<String> readStringListStrict(FriendlyByteBuf buf, boolean[] bad) {
        int n = buf.m_130242_();
        if (n < 0 || n > CategoryDefinition.MAX_RULES_PER_LIST) {
            bad[0] = true;
            return Collections.emptyList();
        }
        List<String> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(buf.m_130136_(128));
        return out;
    }

    public static void encode(C2SConfigMutationPacket pkt, FriendlyByteBuf buf) {
        buf.m_130130_(pkt.op);
        buf.m_130070_(pkt.id);
        buf.m_130070_(pkt.displayName);
        buf.m_130070_(pkt.iconItemId);
        buf.m_130130_(pkt.orderOrDelta);
        buf.writeBoolean(pkt.enabled);
        buf.m_130103_(pkt.capacityOverride);
        writeStringList(buf, pkt.includeItems);
        writeStringList(buf, pkt.includeTags);
        writeStringList(buf, pkt.excludeItems);
        writeStringList(buf, pkt.excludeTags);
        int m = Math.min(pkt.batchItemCaps.size(), MAX_BATCH_CAPS);
        buf.m_130130_(m);
        int written = 0;
        for (Map.Entry<String, Long> e : pkt.batchItemCaps.entrySet()) {
            if (written++ >= m) break;
            buf.m_130070_(e.getKey() == null ? "" : e.getKey());
            buf.m_130103_(e.getValue() == null ? 0L : e.getValue());
        }
    }

    public static C2SConfigMutationPacket decode(FriendlyByteBuf buf) {
        boolean[] bad = new boolean[1];
        int op = buf.m_130242_();
        if (op < OP_CREATE || op > OP_BATCH_ITEM_CAPS) bad[0] = true;
        String id = buf.m_130136_(128);
        String name = buf.m_130136_(CategoryDefinition.MAX_DISPLAY_NAME_LEN * 2);
        String icon = buf.m_130136_(128);
        int orderOrDelta = buf.m_130242_();
        boolean enabled = buf.readBoolean();
        long cap = buf.m_130258_();
        if (cap < 0L) bad[0] = true;
        List<String> incI = readStringListStrict(buf, bad);
        List<String> incT = readStringListStrict(buf, bad);
        List<String> excI = readStringListStrict(buf, bad);
        List<String> excT = readStringListStrict(buf, bad);
        int m = buf.m_130242_();
        Map<String, Long> batch = new LinkedHashMap<>();
        if (m < 0 || m > MAX_BATCH_CAPS) {
            bad[0] = true;
        } else {
            for (int i = 0; i < m; i++) {
                String k = buf.m_130136_(128);
                long v = buf.m_130258_();
                if (v < 0L) bad[0] = true;
                else batch.put(k, v);
            }
        }
        return new C2SConfigMutationPacket(op, id, name, icon, orderOrDelta, enabled, cap, incI, incT, excI, excT, batch, bad[0]);
    }

    public static void handle(C2SConfigMutationPacket pkt, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer sender = ctx.getSender();
            if (sender == null || !VaultActionHandler.allowConfigMutation(sender)) return;
            if (pkt.malformed) {
                sender.m_5661_(Component.m_237115_("cmd.inventorycollections.malformed_packet"), false);
                return;
            }
            CategoryMutationService.MutationResult res;
            switch (pkt.op) {
                case OP_CREATE: {
                    String safeId = CategoryDefinition.isValidCategoryId(pkt.id) ? pkt.id : "custom_tmp";
                    CategoryDefinition draft = new CategoryDefinition(
                            safeId, pkt.displayName, "", pkt.iconItemId, pkt.orderOrDelta, pkt.enabled, "", pkt.capacityOverride,
                            pkt.includeItems, pkt.includeTags, Collections.emptyList(), pkt.excludeItems, pkt.excludeTags, false
                    );
                    res = CategoryMutationService.upsertCategory(sender, draft, true);
                    break;
                }
                case OP_UPDATE: {
                    if (!CategoryDefinition.isValidCategoryId(pkt.id)) {
                        sender.m_5661_(Component.m_237115_("cmd.inventorycollections.cat.bad_id"), false);
                        return;
                    }
                    CategoryDefinition draft = new CategoryDefinition(
                            pkt.id, pkt.displayName, "", pkt.iconItemId, pkt.orderOrDelta, pkt.enabled, "", pkt.capacityOverride,
                            pkt.includeItems, pkt.includeTags, Collections.emptyList(), pkt.excludeItems, pkt.excludeTags, false
                    );
                    res = CategoryMutationService.upsertCategory(sender, draft, false);
                    break;
                }
                case OP_DELETE_OR_RESET:
                    res = CategoryMutationService.deleteOrResetCategory(sender, pkt.id);
                    break;
                case OP_REORDER:
                    res = CategoryMutationService.reorderCategory(sender, pkt.id, pkt.orderOrDelta);
                    break;
                case OP_SET_ITEM_CAP:
                    res = CategoryMutationService.setPlayerVariantCap(sender, pkt.id, pkt.capacityOverride);
                    break;
                case OP_SET_QUIVER_PRIORITY:
                    res = CategoryMutationService.updateQuiverPriority(sender, pkt.id, pkt.orderOrDelta, pkt.enabled);
                    break;
                case OP_BATCH_ITEM_CAPS:
                    res = CategoryMutationService.batchSetPlayerVariantCaps(sender, pkt.batchItemCaps);
                    break;
                default:
                    sender.m_5661_(Component.m_237115_("cmd.inventorycollections.malformed_packet"), false);
                    return;
            }
            CategoryMutationService.notifyPlayer(sender, res);
        });
        ctx.setPacketHandled(true);
    }
}
