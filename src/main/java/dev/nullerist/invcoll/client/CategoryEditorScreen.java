package dev.nullerist.invcoll.client;

import dev.nullerist.invcoll.C2SConfigMutationPayload;
import dev.nullerist.invcoll.CollectionCatalog;
import dev.nullerist.invcoll.S2CConfigMutationAckPayload;
import dev.nullerist.invcoll.VaultNetwork;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.ConfigMutationClientState;
import dev.nullerist.invcoll.core.CountFormatter;
import dev.nullerist.invcoll.core.ItemPickerClassifier;
import dev.nullerist.invcoll.core.LayoutCalculator.Rect;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Lightweight, responsive modal Category Editor for Custom Inventory Collections 1.21.1 NeoForge.
 *
 * <p>Rendering: overrides {@link #renderBackground} to call {@code super.renderBackground} ONCE and paint
 * the modal backdrop before {@code super.render} draws widgets, eliminating the 1.21.1 double-blur defect.</p>
 *
 * <p>Persistence: coordinates saves/deletes via {@link ConfigMutationClientState} and correlated
 * {@link S2CConfigMutationAckPayload} packets so drafts are preserved on failure, timeout, or disconnect.</p>
 */
public final class CategoryEditorScreen extends Screen {
    private enum RuleTab { INCLUDE_ITEMS, INCLUDE_TAGS, EXCLUDE_ITEMS, EXCLUDE_TAGS, ITEM_CAPS }
    private enum ActiveDropdown { NONE, TYPE, MOD }

    private final Screen parent;
    private boolean createMode;
    private final CategoryDefinition original;
    private final ConfigMutationClientState saveState = new ConfigMutationClientState();
    private final Consumer<S2CConfigMutationAckPayload> ackConsumer = this::onServerMutationAck;

    private String draftId, draftName, draftIcon, draftCapText;
    private int draftOrder;
    private boolean draftEnabled;
    private final Set<String> incItems = new LinkedHashSet<>();
    private final Set<String> incTags = new LinkedHashSet<>();
    private final Set<String> excItems = new LinkedHashSet<>();
    private final Set<String> excTags = new LinkedHashSet<>();
    private final Map<String, Long> pendingItemCaps = new LinkedHashMap<>();
    private int pendingOrderDelta = 0;

    private RuleTab activeTab = RuleTab.INCLUDE_ITEMS;
    private boolean pickingIcon = false;
    private boolean confirmDelete = false;
    private String pickerQuery = "";
    private int pickerScrollRow = 0;
    private int selectedListScroll = 0;
    private String selectedCapItemId = "";
    private String itemCapText = "0";
    private String statusMessage = "";
    private int statusColor = 0xFFFFB070;
    private boolean statusTruncated = false;

    private EditBox nameBox, capBox, itemCapBox, searchBox;
    private ItemPickerClassifier.PickerCategory filterCategory = ItemPickerClassifier.PickerCategory.ALL;
    private String filterModNs = "";
    private ItemPickerClassifier.PickerSortMode sortMode = ItemPickerClassifier.PickerSortMode.DEFAULT;
    private ActiveDropdown activeDropdown = ActiveDropdown.NONE;
    private int dropdownScroll = 0;

    private String cachedQuery = null;
    private boolean cachedTagMode = false;
    private ItemPickerClassifier.PickerCategory cachedCatFilter = null;
    private String cachedModFilter = null;
    private ItemPickerClassifier.PickerSortMode cachedSortMode = null;
    private int cachedIndexVersion = -1;
    private List<ItemSearchIndex.ItemEntry> cachedItemResults = Collections.emptyList();
    private List<ItemSearchIndex.TagEntry> cachedTagResults = Collections.emptyList();

    private int modalX, modalY, modalW, modalH, leftX, leftW, rightX, rightW;
    private int tabY, footerTop;
    private Rect iconBtnRect, moveUpRect, moveDownRect, deleteBtnRect, saveBtnRect, cancelBtnRect, setItemCapBtnRect, statusRect;
    private final Rect[] tabRects = new Rect[5];
    private Rect selectedListRect, pickerGridRect, typeFilterRect, modFilterRect, sortBtnRect, resetFilterRect;
    private int pickerCols = 6, pickerRows = 6, visibleSelectedRows = 5;

    public CategoryEditorScreen(Screen parent, CategoryDefinition initialOrNull, boolean createMode) {
        super(Component.translatable(createMode ? "gui.inventorycollections.editor.title_new" : "gui.inventorycollections.editor.title_edit"));
        this.parent = parent;
        this.createMode = createMode;
        this.original = initialOrNull;
        if (!createMode && initialOrNull != null) {
            this.draftId = initialOrNull.id;
            this.draftName = initialOrNull.displayName.isEmpty() ? CollectionCatalog.resolveCategoryTitle(initialOrNull).getString() : initialOrNull.displayName;
            this.draftIcon = initialOrNull.iconItemId;
            this.draftOrder = initialOrNull.order;
            this.draftEnabled = initialOrNull.enabled;
            this.draftCapText = initialOrNull.capacityOverride > 0L ? Long.toString(initialOrNull.capacityOverride) : "0";
            this.incItems.addAll(initialOrNull.includeItems);
            this.incTags.addAll(initialOrNull.includeTags);
            this.excItems.addAll(initialOrNull.excludeItems);
            this.excTags.addAll(initialOrNull.excludeTags);
        } else {
            this.draftId = ""; this.draftName = ""; this.draftIcon = "minecraft:chest";
            this.draftOrder = 0; this.draftEnabled = true; this.draftCapText = "0";
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    protected void init() {
        ClientVaultCache.setConfigMutationAckListener(ackConsumer);

        modalW = Math.min(540, Math.max(320, this.width - 20));
        modalH = Math.min(340, Math.max(220, this.height - 20));
        modalX = (this.width - modalW) / 2;
        modalY = (this.height - modalH) / 2;
        leftX = modalX + 8;
        leftW = Math.max(150, (modalW - 24) / 2 - 4);
        rightX = leftX + leftW + 10;
        rightW = modalX + modalW - 8 - rightX;

        nameBox = new EditBox(this.font, leftX, modalY + 34, leftW - 26, 16, Component.translatable("gui.inventorycollections.editor.name"));
        nameBox.setMaxLength(CategoryDefinition.MAX_DISPLAY_NAME_LEN);
        nameBox.setValue(draftName);
        nameBox.setResponder(v -> { draftName = v == null ? "" : v; confirmDelete = false; });
        this.addRenderableWidget(nameBox);

        iconBtnRect = new Rect(leftX + leftW - 22, modalY + 33, 20, 18);
        capBox = new EditBox(this.font, leftX, modalY + 66, 92, 16, Component.translatable("gui.inventorycollections.editor.cap"));
        capBox.setMaxLength(11);
        capBox.setValue(draftCapText);
        capBox.setResponder(v -> draftCapText = v == null ? "0" : v.trim());
        this.addRenderableWidget(capBox);

        int btnY = modalY + 86;
        moveUpRect = new Rect(leftX, btnY, 44, 15);
        moveDownRect = new Rect(leftX + 47, btnY, 44, 15);
        deleteBtnRect = new Rect(leftX + 94, btnY, Math.max(54, leftW - 94), 15);

        tabY = modalY + 108;
        int tabW = Math.max(28, (leftW - 8) / 5);
        for (int i = 0; i < 5; i++) tabRects[i] = new Rect(leftX + i * (tabW + 2), tabY, tabW, 14);

        int listTop = tabY + 18;
        footerTop = modalY + modalH - 24;
        updateSelectedListLayout();

        itemCapBox = new EditBox(this.font, leftX, listTop + 2, Math.max(56, leftW - 52), 15, Component.translatable("gui.inventorycollections.editor.item_cap"));
        itemCapBox.setMaxLength(11);
        itemCapBox.setValue(itemCapText);
        itemCapBox.setResponder(v -> itemCapText = v == null ? "0" : v.trim());
        itemCapBox.visible = (activeTab == RuleTab.ITEM_CAPS);
        itemCapBox.active = (activeTab == RuleTab.ITEM_CAPS);
        this.addRenderableWidget(itemCapBox);
        setItemCapBtnRect = new Rect(leftX + leftW - 48, listTop + 2, 48, 15);

        searchBox = new EditBox(this.font, rightX, modalY + 24, rightW, 16, Component.translatable("gui.inventorycollections.editor.search"));
        searchBox.setMaxLength(64);
        searchBox.setValue(pickerQuery);
        searchBox.setResponder(v -> { pickerQuery = v == null ? "" : v; pickerScrollRow = 0; });
        this.addRenderableWidget(searchBox);

        int filterY = modalY + 43;
        int remW = Math.max(60, rightW - 16 - 18 - 6);
        int typeW = remW / 2, modW = remW - typeW;
        typeFilterRect = new Rect(rightX, filterY, typeW, 14);
        modFilterRect = new Rect(rightX + typeW + 2, filterY, modW, 14);
        sortBtnRect = new Rect(rightX + typeW + 2 + modW + 2, filterY, 18, 14);
        resetFilterRect = new Rect(sortBtnRect.x + 20, filterY, 16, 14);

        int gridTop = modalY + 60;
        int gridH = Math.max(54, footerTop - gridTop - 6);
        pickerGridRect = new Rect(rightX, gridTop, rightW, gridH);
        pickerCols = Math.max(3, rightW / 18);
        pickerRows = Math.max(3, gridH / 18);

        saveBtnRect = new Rect(modalX + modalW - 126, footerTop + 2, 58, 18);
        cancelBtnRect = new Rect(modalX + modalW - 64, footerTop + 2, 56, 18);
        statusRect = new Rect(leftX, modalY + modalH - 18, Math.max(24, saveBtnRect.x - leftX - 6), 12);
    }

    private void updateSelectedListLayout() {
        int listTop = tabY + 18;
        int itemCapRowH = activeTab == RuleTab.ITEM_CAPS ? 22 : 0;
        selectedListRect = new Rect(leftX, listTop + itemCapRowH, leftW, Math.max(36, footerTop - listTop - itemCapRowH - 6));
        visibleSelectedRows = Math.max(2, selectedListRect.h / 14);
    }

    @Override
    public void removed() {
        ClientVaultCache.clearConfigMutationAckListener(ackConsumer);
        saveState.cancel();
        super.removed();
    }

    @Override
    public void tick() {
        super.tick();
        Minecraft mc = Minecraft.getInstance();
        boolean connected = mc.player != null && mc.getConnection() != null;
        ConfigMutationClientState.TickDecision decision = saveState.onTick(
                ClientVaultCache.getLastCompletedGeneration(), connected, System.currentTimeMillis());
        switch (decision) {
            case COMPLETE_CLOSE -> {
                pendingItemCaps.clear();
                pendingOrderDelta = 0;
                mc.setScreen(parent);
            }
            case TIMED_OUT -> {
                statusMessage = Component.translatable("gui.inventorycollections.editor.save_timeout").getString();
                statusColor = 0xFFFF6E6E;
            }
            case DISCONNECTED -> {
                statusMessage = Component.translatable("gui.inventorycollections.editor.disconnected").getString();
                statusColor = 0xFFFF6E6E;
            }
            case NONE -> {}
        }
    }

    private void onServerMutationAck(S2CConfigMutationAckPayload ack) {
        if (ack == null) return;
        ConfigMutationClientState.AckDecision decision = saveState.onAck(
                ack.requestId(),
                ack.opCode(),
                ack.ok(),
                ack.categoryId(),
                ack.messageKey(),
                ack.messageArgs(),
                ack.syncGeneration(),
                ClientVaultCache.getLastCompletedGeneration(),
                System.currentTimeMillis()
        );
        if (decision.upsertJustCommitted() && !decision.resolvedCategoryId().isEmpty()) {
            this.createMode = false;
            this.draftId = decision.resolvedCategoryId();
        }
        if (decision.completedStepWasReorder()) {
            if (pendingOrderDelta < 0) pendingOrderDelta++;
            else if (pendingOrderDelta > 0) pendingOrderDelta--;
        }
        switch (decision.action()) {
            case IGNORED, WAIT_SYNC -> {}
            case FAILED -> {
                Object[] fmtArgs = decision.messageArgs().toArray(new Object[0]);
                String key = decision.messageKey().isEmpty() ? "cmd.inventorycollections.malformed_packet" : decision.messageKey();
                statusMessage = Component.translatable(key, fmtArgs).getString();
                statusColor = 0xFFFF6E6E;
            }
            case SEND_NEXT_REORDER -> {
                VaultNetwork.sendToServer(C2SConfigMutationPayload.reorder(
                        decision.nextRequestId(), decision.resolvedCategoryId(), decision.reorderDirection()));
            }
            case SEND_BATCH_CAPS -> {
                pendingOrderDelta = 0;
                VaultNetwork.sendToServer(C2SConfigMutationPayload.batchCaps(
                        decision.nextRequestId(), new LinkedHashMap<>(pendingItemCaps)));
            }
            case COMPLETE_CLOSE -> {
                pendingItemCaps.clear();
                pendingOrderDelta = 0;
                Minecraft.getInstance().setScreen(parent);
            }
        }
    }

    private boolean isTagPickerMode() {
        return !pickingIcon && (activeTab == RuleTab.INCLUDE_TAGS || activeTab == RuleTab.EXCLUDE_TAGS);
    }

    private void ensurePickerResults() {
        boolean tagMode = isTagPickerMode();
        int idxVer = ItemSearchIndex.getIndexVersion();
        if (cachedQuery == null || cachedIndexVersion != idxVer || cachedTagMode != tagMode
                || cachedCatFilter != filterCategory || !filterModNs.equals(cachedModFilter)
                || cachedSortMode != sortMode || !pickerQuery.equals(cachedQuery)) {
            cachedQuery = pickerQuery; cachedTagMode = tagMode; cachedCatFilter = filterCategory;
            cachedModFilter = filterModNs; cachedSortMode = sortMode; cachedIndexVersion = idxVer;
            if (tagMode) { cachedTagResults = ItemSearchIndex.searchTags(pickerQuery, filterModNs); cachedItemResults = Collections.emptyList(); }
            else { cachedItemResults = ItemSearchIndex.searchItems(pickerQuery, filterCategory, filterModNs, sortMode); cachedTagResults = Collections.emptyList(); }
        }
    }

    private String resolveCurrentModLabel() {
        if (filterModNs.isEmpty()) return Component.translatable("gui.inventorycollections.picker.mod.all").getString();
        for (ItemPickerClassifier.ModFacet mf : ItemSearchIndex.getAvailableMods()) {
            if (mf.namespace.equalsIgnoreCase(filterModNs)) return mf.displayName;
        }
        return filterModNs;
    }

    private void resetPickerFilters() {
        filterCategory = ItemPickerClassifier.PickerCategory.ALL; filterModNs = "";
        sortMode = ItemPickerClassifier.PickerSortMode.DEFAULT; pickerQuery = "";
        pickerScrollRow = 0; activeDropdown = ActiveDropdown.NONE; dropdownScroll = 0;
        if (searchBox != null) searchBox.setValue("");
    }

    private Rect computeDropdownRect(int rowCount) {
        Rect anchor = activeDropdown == ActiveDropdown.TYPE ? typeFilterRect : modFilterRect;
        int visibleRows = Math.max(1, Math.min(8, rowCount));
        int h = visibleRows * 13 + 4;
        int w = Math.max(anchor.w, Math.min(rightW, 138));
        int x = Math.max(modalX + 4, Math.min(anchor.x, modalX + modalW - w - 4));
        int y = anchor.y + anchor.h + 1;
        if (y + h > modalY + modalH - 4) y = Math.max(modalY + 4, anchor.y - h - 1);
        return new Rect(x, y, w, h);
    }

    private List<String[]> buildDropdownRows() {
        List<String[]> rows = new ArrayList<>();
        if (activeDropdown == ActiveDropdown.TYPE) {
            Map<ItemPickerClassifier.PickerCategory, Integer> counts = ItemSearchIndex.getCategoryCounts();
            for (ItemPickerClassifier.PickerCategory c : ItemPickerClassifier.PickerCategory.values()) {
                rows.add(new String[] { c.id, Component.translatable(c.translationKey).getString() + " (" + counts.getOrDefault(c, 0) + ")" });
            }
        } else if (activeDropdown == ActiveDropdown.MOD) {
            rows.add(new String[] { "", Component.translatable("gui.inventorycollections.picker.mod.all").getString() + " (" + ItemSearchIndex.getAllItems().size() + ")" });
            for (ItemPickerClassifier.ModFacet mf : ItemSearchIndex.getAvailableMods()) {
                rows.add(new String[] { mf.namespace, mf.displayName + " (" + mf.itemCount + ")" });
            }
        }
        return rows;
    }

    private List<String> currentRuleList() {
        return switch (activeTab) {
            case INCLUDE_ITEMS -> new ArrayList<>(incItems);
            case INCLUDE_TAGS -> new ArrayList<>(incTags);
            case EXCLUDE_ITEMS -> new ArrayList<>(excItems);
            case EXCLUDE_TAGS -> new ArrayList<>(excTags);
            case ITEM_CAPS -> {
                Map<String, Long> merged = new LinkedHashMap<>(ClientVaultCache.getPlayerVariantCaps());
                for (Map.Entry<String, Long> e : pendingItemCaps.entrySet()) {
                    if (e.getValue() <= 0L) merged.remove(e.getKey());
                    else merged.put(e.getKey(), e.getValue());
                }
                List<String> out = new ArrayList<>();
                for (Map.Entry<String, Long> e : merged.entrySet()) out.add(e.getKey() + "=" + e.getValue());
                yield out;
            }
        };
    }

    private Set<String> currentRuleSet() {
        return switch (activeTab) {
            case INCLUDE_ITEMS -> incItems;
            case INCLUDE_TAGS -> incTags;
            case EXCLUDE_ITEMS -> excItems;
            case EXCLUDE_TAGS -> excTags;
            case ITEM_CAPS -> Collections.emptySet();
        };
    }

    private long parseCapOrMinusOne(String raw) {
        if (raw == null || raw.trim().isEmpty()) return 0L;
        try {
            long v = Long.parseLong(raw.trim());
            return v < 0L ? -1L : Math.min(v, ClientVaultCache.getHardCap());
        } catch (NumberFormatException e) { return -1L; }
    }

    private void saveAndClose() {
        if (saveState.isInFlight()) return;
        if (!ClientVaultCache.isAllowCustomCategories()) {
            statusMessage = Component.translatable("cmd.inventorycollections.cat.disabled").getString();
            statusColor = 0xFFFF6E6E;
            return;
        }
        long cap = parseCapOrMinusOne(draftCapText);
        if (cap < 0L) {
            statusMessage = Component.translatable("gui.inventorycollections.editor.bad_cap").getString();
            statusColor = 0xFFFF6E6E;
            return;
        }
        String finalName = draftName.trim();
        if (finalName.isEmpty()) {
            statusMessage = Component.translatable("gui.inventorycollections.editor.need_name").getString();
            statusColor = 0xFFFF6E6E;
            return;
        }
        int reqId = saveState.beginSave(
                createMode,
                createMode ? "" : draftId,
                createMode ? 0 : pendingOrderDelta,
                !pendingItemCaps.isEmpty(),
                System.currentTimeMillis()
        );
        if (reqId <= 0) return;

        statusMessage = Component.translatable("gui.inventorycollections.editor.saving").getString();
        statusColor = 0xFF8CC4FF;
        VaultNetwork.sendToServer(C2SConfigMutationPayload.createOrUpdate(
                reqId, createMode, createMode ? "" : draftId, finalName, draftIcon, draftOrder, draftEnabled, cap,
                new ArrayList<>(incItems), new ArrayList<>(incTags), new ArrayList<>(excItems), new ArrayList<>(excTags)));
    }

    @Override
    public void renderBackground(GuiGraphics gfx, int mx, int my, float pt) {
        // Called ONCE by super.render(...) before widgets and custom foreground rendering
        super.renderBackground(gfx, mx, my, pt);
        gfx.fill(modalX, modalY, modalX + modalW, modalY + modalH, 0xF21B1D24);
        drawBorder(gfx, new Rect(modalX, modalY, modalW, modalH), 0xFF7B879E);
    }

    @Override
    public void render(GuiGraphics gfx, int mx, int my, float pt) {
        itemCapBox.visible = (activeTab == RuleTab.ITEM_CAPS);
        itemCapBox.active = (activeTab == RuleTab.ITEM_CAPS);

        // Render background ONCE (via our renderBackground override), modal panel, and EditBox widgets
        super.render(gfx, mx, my, pt);

        ensurePickerResults();
        boolean busy = saveState.isInFlight();

        String title = createMode ? Component.translatable("gui.inventorycollections.editor.title_new").getString()
                : Component.translatable("gui.inventorycollections.editor.title_edit_id", draftId).getString();
        gfx.drawString(this.font, title, leftX, modalY + 8, 0xFFE8EEFA);
        gfx.drawString(this.font, Component.translatable("gui.inventorycollections.editor.name").getString(), leftX, modalY + 23, 0xFFB8C0D0);
        gfx.fill(iconBtnRect.x, iconBtnRect.y, iconBtnRect.x + iconBtnRect.w, iconBtnRect.y + iconBtnRect.h,
                pickingIcon ? 0xFF39567A : (iconBtnRect.contains(mx, my) ? 0xFF3A3E4C : 0xFF282B36));
        drawBorder(gfx, iconBtnRect, pickingIcon ? 0xFFFFD466 : 0xFF6B7285);
        gfx.renderItem(resolveItemIcon(draftIcon), iconBtnRect.x + 2, iconBtnRect.y + 1);

        gfx.drawString(this.font, Component.translatable("gui.inventorycollections.editor.cap").getString(), leftX, modalY + 55, 0xFFB8C0D0);
        long parsedCap = parseCapOrMinusOne(draftCapText);
        long effCap = parsedCap > 0L ? Math.min(parsedCap, ClientVaultCache.getHardCap()) : ClientVaultCache.getDefaultCap();
        gfx.drawString(this.font, Component.translatable("gui.inventorycollections.editor.cap_effective", CountFormatter.formatExact(effCap)).getString(),
                leftX + 97, modalY + 70, parsedCap < 0L ? 0xFFFF6E6E : 0xFF8FD49E);

        boolean canEditExisting = !createMode && original != null;
        drawBtn(gfx, moveUpRect, "▲", canEditExisting && !busy, moveUpRect.contains(mx, my), 0xFFE8E8F0);
        drawBtn(gfx, moveDownRect, "▼", canEditExisting && !busy, moveDownRect.contains(mx, my), 0xFFE8E8F0);
        if (canEditExisting) {
            boolean isPreset = original.builtinPreset;
            String delLbl = confirmDelete ? Component.translatable("gui.inventorycollections.editor.confirm_del").getString()
                    : Component.translatable(isPreset ? "gui.inventorycollections.editor.reset_preset" : "gui.inventorycollections.editor.delete").getString();
            drawBtn(gfx, deleteBtnRect, delLbl, !busy, deleteBtnRect.contains(mx, my), confirmDelete ? 0xFFFF6E6E : (isPreset ? 0xFFFFD488 : 0xFFFFA088));
        }

        String[] tabLabels = {
                Component.translatable("gui.inventorycollections.editor.tab_inc_item").getString(),
                Component.translatable("gui.inventorycollections.editor.tab_inc_tag").getString(),
                Component.translatable("gui.inventorycollections.editor.tab_exc_item").getString(),
                Component.translatable("gui.inventorycollections.editor.tab_exc_tag").getString(),
                Component.translatable("gui.inventorycollections.editor.tab_item_cap").getString()
        };
        RuleTab[] tabs = RuleTab.values();
        for (int i = 0; i < 5; i++) {
            boolean act = !pickingIcon && activeTab == tabs[i];
            drawBtn(gfx, tabRects[i], tabLabels[i], true, tabRects[i].contains(mx, my) || act, act ? 0xFF8CC4FF : 0xFFD0D4E0);
        }

        if (activeTab == RuleTab.ITEM_CAPS) {
            drawBtn(gfx, setItemCapBtnRect, Component.translatable("gui.inventorycollections.editor.apply").getString(),
                    !busy && !selectedCapItemId.isEmpty() && ClientVaultCache.isAllowCapacityOverride(),
                    setItemCapBtnRect.contains(mx, my), 0xFF9DE0A8);
        }

        gfx.fill(selectedListRect.x, selectedListRect.y, selectedListRect.x + selectedListRect.w, selectedListRect.y + selectedListRect.h, 0xFF14161C);
        drawBorder(gfx, selectedListRect, 0xFF4C5264);
        List<String> rules = currentRuleList();
        selectedListScroll = Math.max(0, Math.min(Math.max(0, rules.size() - visibleSelectedRows), selectedListScroll));
        for (int i = 0; i < visibleSelectedRows && selectedListScroll + i < rules.size(); i++) {
            String r = rules.get(selectedListScroll + i);
            Rect rr = new Rect(selectedListRect.x + 2, selectedListRect.y + 2 + i * 14, selectedListRect.w - 4, 13);
            boolean hov = activeDropdown == ActiveDropdown.NONE && rr.contains(mx, my);
            if (hov) gfx.fill(rr.x, rr.y, rr.x + rr.w, rr.y + rr.h, 0xFF282D3B);
            String lbl = r;
            if (this.font.width(lbl) > rr.w - 14) lbl = this.font.plainSubstrByWidth(lbl, rr.w - 20) + "...";
            gfx.drawString(this.font, lbl, rr.x + 2, rr.y + 2, 0xFFDDE2EC);
            gfx.drawString(this.font, "×", rr.x + rr.w - 9, rr.y + 2, hov ? 0xFFFF7A7A : 0xFF8890A4);
        }

        boolean tagMode = isTagPickerMode();
        gfx.drawString(this.font, Component.translatable(pickingIcon ? "gui.inventorycollections.editor.picking_icon"
                : (tagMode ? "gui.inventorycollections.editor.picker_tags" : "gui.inventorycollections.editor.picker_items")).getString(), rightX, modalY + 11, 0xFFD8E0F0);
        boolean typeActive = !tagMode && filterCategory != ItemPickerClassifier.PickerCategory.ALL;
        drawBtn(gfx, typeFilterRect, tagMode ? Component.translatable("gui.inventorycollections.picker.type_na").getString()
                : Component.translatable(filterCategory.translationKey).getString(), !tagMode, !tagMode && (activeDropdown == ActiveDropdown.TYPE || typeFilterRect.contains(mx, my)), typeActive ? 0xFFFFD466 : 0xFFD8E0F0);
        drawBtn(gfx, modFilterRect, resolveCurrentModLabel(), true, activeDropdown == ActiveDropdown.MOD || modFilterRect.contains(mx, my), !filterModNs.isEmpty() ? 0xFF9DF0B5 : 0xFFD8E0F0);
        drawBtn(gfx, sortBtnRect, "⇅", !tagMode, !tagMode && sortBtnRect.contains(mx, my), !tagMode && sortMode != ItemPickerClassifier.PickerSortMode.DEFAULT ? 0xFF8CC4FF : 0xFFD8E0F0);
        boolean anyFilter = typeActive || !filterModNs.isEmpty() || !pickerQuery.isEmpty() || sortMode != ItemPickerClassifier.PickerSortMode.DEFAULT;
        drawBtn(gfx, resetFilterRect, "↺", anyFilter, resetFilterRect.contains(mx, my), anyFilter ? 0xFFFFC988 : 0xFF707688);

        gfx.fill(pickerGridRect.x, pickerGridRect.y, pickerGridRect.x + pickerGridRect.w, pickerGridRect.y + pickerGridRect.h, 0xFF14161C);
        drawBorder(gfx, pickerGridRect, 0xFF4C5264);
        List<Component> hoverTip = null;
        if (tagMode) {
            if (cachedTagResults.isEmpty()) drawEmptyHint(gfx);
            else {
                int tagRows = Math.max(3, pickerGridRect.h / 16);
                pickerScrollRow = Math.max(0, Math.min(Math.max(0, cachedTagResults.size() - tagRows), pickerScrollRow));
                for (int i = 0; i < tagRows && pickerScrollRow + i < cachedTagResults.size(); i++) {
                    ItemSearchIndex.TagEntry te = cachedTagResults.get(pickerScrollRow + i);
                    Rect rr = new Rect(pickerGridRect.x + 2, pickerGridRect.y + 2 + i * 16, pickerGridRect.w - 4, 15);
                    boolean sel = currentRuleSet().contains(te.tagId);
                    boolean hov = activeDropdown == ActiveDropdown.NONE && rr.contains(mx, my);
                    gfx.fill(rr.x, rr.y, rr.x + rr.w, rr.y + rr.h, sel ? 0xFF2B4A38 : (hov ? 0xFF2B3040 : 0xFF1A1C24));
                    gfx.renderItem(te.iconStack, rr.x, rr.y - 1);
                    String txt = "#" + te.tagId + " (" + te.memberCount + ")";
                    if (this.font.width(txt) > rr.w - 20) txt = this.font.plainSubstrByWidth(txt, rr.w - 26) + "...";
                    gfx.drawString(this.font, txt, rr.x + 18, rr.y + 3, sel ? 0xFF9DF0B5 : 0xFFDCE2F0);
                    if (hov) hoverTip = List.of(Component.literal("#" + te.tagId), Component.translatable("gui.inventorycollections.editor.tag_members", te.memberCount));
                }
            }
        } else if (cachedItemResults.isEmpty()) {
            drawEmptyHint(gfx);
        } else {
            int totalRows = (cachedItemResults.size() + pickerCols - 1) / pickerCols;
            pickerScrollRow = Math.max(0, Math.min(Math.max(0, totalRows - pickerRows), pickerScrollRow));
            Set<String> activeSet = currentRuleSet();
            for (int r = 0; r < pickerRows; r++) {
                for (int c = 0; c < pickerCols; c++) {
                    int idx = (pickerScrollRow + r) * pickerCols + c;
                    if (idx >= cachedItemResults.size()) break;
                    ItemSearchIndex.ItemEntry ie = cachedItemResults.get(idx);
                    Rect sr = new Rect(pickerGridRect.x + 2 + c * 18, pickerGridRect.y + 2 + r * 18, 17, 17);
                    boolean hov = activeDropdown == ActiveDropdown.NONE && sr.contains(mx, my);
                    boolean sel = pickingIcon ? ie.itemId.equals(draftIcon) : (activeTab == RuleTab.ITEM_CAPS ? ie.itemId.equals(selectedCapItemId) : activeSet.contains(ie.itemId));
                    gfx.fill(sr.x, sr.y, sr.x + sr.w, sr.y + sr.h, sel ? 0xFF355C45 : (hov ? 0xFF3C4254 : 0xFF20222B));
                    gfx.renderItem(ie.iconStack, sr.x, sr.y);
                    if (hov) {
                        List<Component> t = new ArrayList<>();
                        t.add(Component.literal(ie.localizedName));
                        if (!ie.englishName.isEmpty() && !ie.englishName.equalsIgnoreCase(ie.localizedName)) t.add(Component.literal("EN: " + ie.englishName));
                        t.add(Component.literal(ie.itemId));
                        t.add(Component.translatable("gui.inventorycollections.picker.tooltip_mod", ie.modDisplayName));
                        hoverTip = t;
                    }
                }
            }
        }

        String displayStatus = !statusMessage.isEmpty() ? statusMessage
                : (confirmDelete ? Component.translatable("gui.inventorycollections.editor.del_warn").getString() : "");
        int displayStatusColor = !statusMessage.isEmpty() ? statusColor : 0xFFFFB070;
        statusTruncated = false;
        if (!displayStatus.isEmpty()) {
            int maxStatusW = statusRect.w;
            String drawTxt = displayStatus;
            if (this.font.width(drawTxt) > maxStatusW) {
                drawTxt = this.font.plainSubstrByWidth(drawTxt, Math.max(8, maxStatusW - 8)) + "...";
                statusTruncated = true;
            }
            gfx.drawString(this.font, drawTxt, statusRect.x, statusRect.y, displayStatusColor);
        }

        drawBtn(gfx, saveBtnRect, Component.translatable("gui.inventorycollections.editor.save").getString(), !busy, saveBtnRect.contains(mx, my), 0xFF9DF0B5);
        drawBtn(gfx, cancelBtnRect, Component.translatable("gui.inventorycollections.editor.cancel").getString(), true, cancelBtnRect.contains(mx, my), 0xFFE8E8F0);

        // Floating dropdown popover (clamped inside modal bounds, rendered above widgets & grid with scrollbar)
        if (activeDropdown != ActiveDropdown.NONE) {
            List<String[]> rows = buildDropdownRows();
            Rect dr = computeDropdownRect(rows.size());
            int visible = Math.max(1, (dr.h - 4) / 13);
            int maxDropScroll = Math.max(0, rows.size() - visible);
            dropdownScroll = Math.max(0, Math.min(maxDropScroll, dropdownScroll));
            gfx.pose().pushPose();
            gfx.pose().translate(0f, 0f, 300f);
            gfx.fill(dr.x, dr.y, dr.x + dr.w, dr.y + dr.h, 0xFA141720);
            drawBorder(gfx, dr, 0xFF8CC4FF);
            for (int i = 0; i < visible && dropdownScroll + i < rows.size(); i++) {
                String[] pair = rows.get(dropdownScroll + i);
                Rect rr = new Rect(dr.x + 2, dr.y + 2 + i * 13, dr.w - (maxDropScroll > 0 ? 7 : 4), 12);
                boolean isSel = activeDropdown == ActiveDropdown.TYPE ? filterCategory.id.equals(pair[0]) : filterModNs.equalsIgnoreCase(pair[0]);
                if (isSel || rr.contains(mx, my)) gfx.fill(rr.x, rr.y, rr.x + rr.w, rr.y + rr.h, isSel ? 0xFF2D4B6A : 0xFF2B3242);
                String txt = pair[1];
                if (this.font.width(txt) > rr.w - 4) txt = this.font.plainSubstrByWidth(txt, Math.max(8, rr.w - 8)) + "..";
                gfx.drawString(this.font, txt, rr.x + 2, rr.y + 2, isSel ? 0xFFFFD466 : 0xFFE2E8F4);
            }
            if (maxDropScroll > 0) {
                int trackH = dr.h - 4;
                int thumbH = Math.max(8, trackH * visible / rows.size());
                int thumbY = dr.y + 2 + (trackH - thumbH) * dropdownScroll / maxDropScroll;
                gfx.fill(dr.x + dr.w - 4, dr.y + 2, dr.x + dr.w - 2, dr.y + dr.h - 2, 0xFF222634);
                gfx.fill(dr.x + dr.w - 4, thumbY, dr.x + dr.w - 2, thumbY + thumbH, 0xFF8CC4FF);
            }
            gfx.pose().popPose();
        } else if (hoverTip != null) {
            gfx.renderTooltip(this.font, hoverTip, Optional.empty(), mx, my);
        } else if (statusTruncated && statusRect.contains(mx, my)) {
            gfx.renderTooltip(this.font, Component.literal(displayStatus), mx, my);
        } else if (iconBtnRect.contains(mx, my)) {
            gfx.renderTooltip(this.font, Component.translatable("gui.inventorycollections.editor.pick_icon_hint"), mx, my);
        } else if (typeFilterRect.contains(mx, my) && !tagMode) {
            gfx.renderTooltip(this.font, Component.translatable("gui.inventorycollections.picker.type_hint"), mx, my);
        } else if (modFilterRect.contains(mx, my)) {
            gfx.renderTooltip(this.font, Component.translatable("gui.inventorycollections.picker.mod_hint"), mx, my);
        } else if (sortBtnRect.contains(mx, my) && !tagMode) {
            gfx.renderTooltip(this.font, Component.translatable("gui.inventorycollections.picker.sort_hint",
                    Component.translatable(sortMode.translationKey)), mx, my);
        } else if (resetFilterRect.contains(mx, my)) {
            gfx.renderTooltip(this.font, Component.translatable("gui.inventorycollections.picker.reset_hint"), mx, my);
        }
    }

    private void drawEmptyHint(GuiGraphics gfx) {
        String t = Component.translatable("gui.inventorycollections.editor.no_results").getString();
        int maxW = Math.max(24, pickerGridRect.w - 10);
        if (this.font.width(t) > maxW) t = this.font.plainSubstrByWidth(t, Math.max(4, maxW - 4)) + "..";
        gfx.drawString(this.font, t, pickerGridRect.x + (pickerGridRect.w - this.font.width(t)) / 2, pickerGridRect.y + (pickerGridRect.h - 8) / 2, 0xFF9098AC);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int btn) {
        if (activeDropdown != ActiveDropdown.NONE) {
            ActiveDropdown prevDropdown = activeDropdown;
            List<String[]> rows = buildDropdownRows();
            Rect dr = computeDropdownRect(rows.size());
            if (dr.contains(mx, my) && btn == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                int visible = Math.max(1, (dr.h - 4) / 13);
                int idx = dropdownScroll + (int) ((my - dr.y - 2) / 13);
                if (idx >= 0 && idx < rows.size() && idx < dropdownScroll + visible) {
                    String val = rows.get(idx)[0];
                    if (prevDropdown == ActiveDropdown.TYPE) {
                        for (ItemPickerClassifier.PickerCategory c : ItemPickerClassifier.PickerCategory.values()) {
                            if (c.id.equals(val)) { filterCategory = c; break; }
                        }
                    } else filterModNs = val;
                    pickerScrollRow = 0;
                }
                activeDropdown = ActiveDropdown.NONE;
                return true;
            }
            activeDropdown = ActiveDropdown.NONE;
            if (btn == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                if (prevDropdown == ActiveDropdown.TYPE && !isTagPickerMode() && typeFilterRect.contains(mx, my)) return true;
                if (prevDropdown == ActiveDropdown.MOD && modFilterRect.contains(mx, my)) return true;
            }
            if (!typeFilterRect.contains(mx, my) && !modFilterRect.contains(mx, my)) return true;
        }
        if (btn == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            if (!isTagPickerMode() && typeFilterRect.contains(mx, my)) {
                filterCategory = filterCategory.next();
                pickerScrollRow = 0;
                return true;
            }
            if (modFilterRect.contains(mx, my)) {
                List<ItemPickerClassifier.ModFacet> mods = ItemSearchIndex.getAvailableMods();
                if (!mods.isEmpty()) {
                    int next = 0;
                    if (!filterModNs.isEmpty()) {
                        for (int i = 0; i < mods.size(); i++) {
                            if (mods.get(i).namespace.equalsIgnoreCase(filterModNs)) { next = i + 1; break; }
                        }
                    }
                    filterModNs = next >= mods.size() ? "" : mods.get(next).namespace;
                    pickerScrollRow = 0;
                }
                return true;
            }
        }
        if (btn == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (!isTagPickerMode() && typeFilterRect.contains(mx, my)) { activeDropdown = ActiveDropdown.TYPE; dropdownScroll = 0; return true; }
            if (modFilterRect.contains(mx, my)) { activeDropdown = ActiveDropdown.MOD; dropdownScroll = 0; return true; }
            if (!isTagPickerMode() && sortBtnRect.contains(mx, my)) { sortMode = sortMode.next(); pickerScrollRow = 0; return true; }
            if (resetFilterRect.contains(mx, my)) { resetPickerFilters(); return true; }
            if (cancelBtnRect.contains(mx, my)) { saveState.cancel(); Minecraft.getInstance().setScreen(parent); return true; }
            if (saveBtnRect.contains(mx, my)) { saveAndClose(); return true; }
            if (saveState.isInFlight()) return true;

            if (iconBtnRect.contains(mx, my)) { pickingIcon = !pickingIcon; pickerScrollRow = 0; return true; }
            if (!createMode && original != null) {
                if (moveUpRect.contains(mx, my)) {
                    pendingOrderDelta--;
                    statusMessage = Component.translatable("gui.inventorycollections.editor.order_draft", pendingOrderDelta).getString();
                    statusColor = 0xFFFFD488;
                    return true;
                }
                if (moveDownRect.contains(mx, my)) {
                    pendingOrderDelta++;
                    statusMessage = Component.translatable("gui.inventorycollections.editor.order_draft", pendingOrderDelta).getString();
                    statusColor = 0xFFFFD488;
                    return true;
                }
                if (deleteBtnRect.contains(mx, my)) {
                    if (!confirmDelete && !original.builtinPreset) { confirmDelete = true; return true; }
                    int reqId = saveState.beginDelete(draftId, System.currentTimeMillis());
                    if (reqId > 0) {
                        statusMessage = Component.translatable("gui.inventorycollections.editor.deleting").getString();
                        statusColor = 0xFFFFD488;
                        VaultNetwork.sendToServer(C2SConfigMutationPayload.deleteOrReset(reqId, draftId));
                    }
                    return true;
                }
            }
            RuleTab[] tabs = RuleTab.values();
            for (int i = 0; i < 5; i++) {
                if (tabRects[i].contains(mx, my)) {
                    activeTab = tabs[i];
                    pickingIcon = false;
                    pickerScrollRow = 0;
                    selectedListScroll = 0;
                    confirmDelete = false;
                    if (activeTab != RuleTab.ITEM_CAPS && itemCapBox != null) itemCapBox.setFocused(false);
                    updateSelectedListLayout();
                    return true;
                }
            }
            if (activeTab == RuleTab.ITEM_CAPS && setItemCapBtnRect.contains(mx, my) && !selectedCapItemId.isEmpty()) {
                long cap = parseCapOrMinusOne(itemCapText);
                if (cap < 0L) {
                    statusMessage = Component.translatable("gui.inventorycollections.editor.bad_cap").getString();
                    statusColor = 0xFFFF6E6E;
                } else {
                    pendingItemCaps.put(selectedCapItemId, cap);
                    statusMessage = Component.translatable("gui.inventorycollections.editor.draft_pending",
                            selectedCapItemId, CountFormatter.formatExact(cap)).getString();
                    statusColor = 0xFFFFD488;
                }
                return true;
            }
            if (selectedListRect.contains(mx, my)) {
                List<String> rules = currentRuleList();
                int idx = selectedListScroll + (int) ((my - selectedListRect.y - 2) / 14);
                if (idx >= 0 && idx < rules.size()) {
                    String target = rules.get(idx);
                    if (activeTab == RuleTab.ITEM_CAPS) { int eq = target.indexOf('='); if (eq > 0) pendingItemCaps.put(target.substring(0, eq), 0L); }
                    else currentRuleSet().remove(target);
                    return true;
                }
            }
            if (pickerGridRect.contains(mx, my)) {
                ensurePickerResults();
                if (isTagPickerMode()) {
                    int idx = pickerScrollRow + (int) ((my - pickerGridRect.y - 2) / 16);
                    if (idx >= 0 && idx < cachedTagResults.size()) { toggleRule(cachedTagResults.get(idx).tagId); return true; }
                } else {
                    int c = (int) ((mx - pickerGridRect.x - 2) / 18), r = (int) ((my - pickerGridRect.y - 2) / 18);
                    if (c >= 0 && c < pickerCols && r >= 0 && r < pickerRows) {
                        int idx = (pickerScrollRow + r) * pickerCols + c;
                        if (idx >= 0 && idx < cachedItemResults.size()) {
                            String itemId = cachedItemResults.get(idx).itemId;
                            if (pickingIcon) { draftIcon = itemId; pickingIcon = false; }
                            else if (activeTab == RuleTab.ITEM_CAPS) {
                                selectedCapItemId = itemId;
                                Long existing = pendingItemCaps.containsKey(itemId)
                                        ? pendingItemCaps.get(itemId)
                                        : ClientVaultCache.getPlayerVariantCaps().get(itemId);
                                itemCapText = existing == null ? "0" : Long.toString(existing);
                                itemCapBox.setValue(itemCapText);
                            } else toggleRule(itemId);
                            return true;
                        }
                    }
                }
            }
        }
        return super.mouseClicked(mx, my, btn);
    }

    private void toggleRule(String id) {
        Set<String> set = currentRuleSet();
        if (!set.remove(id)) {
            if (set.size() < CategoryDefinition.MAX_RULES_PER_LIST) set.add(id);
            else { statusMessage = Component.translatable("cmd.inventorycollections.cat.rule_limit").getString(); statusColor = 0xFFFF6E6E; }
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        int step = scrollY > 0 ? -1 : 1;
        if (activeDropdown != ActiveDropdown.NONE) {
            List<String[]> rows = buildDropdownRows();
            Rect dr = computeDropdownRect(rows.size());
            if (dr.contains(mx, my)) {
                int visible = Math.max(1, (dr.h - 4) / 13);
                int maxScroll = Math.max(0, rows.size() - visible);
                dropdownScroll = Math.max(0, Math.min(maxScroll, dropdownScroll + step));
                return true;
            }
        }
        if (pickerGridRect.contains(mx, my)) { pickerScrollRow = Math.max(0, pickerScrollRow + step); return true; }
        if (selectedListRect.contains(mx, my)) { selectedListScroll = Math.max(0, selectedListScroll + step); return true; }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (activeDropdown != ActiveDropdown.NONE) { activeDropdown = ActiveDropdown.NONE; return true; }
            if (pickingIcon) { pickingIcon = false; return true; }
            saveState.cancel();
            Minecraft.getInstance().setScreen(parent);
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    private static ItemStack resolveItemIcon(String id) {
        if (CategoryDefinition.isValidResourceId(id)) {
            ResourceLocation rl = ResourceLocation.tryParse(id);
            if (rl != null) { Item item = BuiltInRegistries.ITEM.get(rl); if (item != Items.AIR) return new ItemStack(item); }
        }
        return new ItemStack(Items.CHEST);
    }

    private void drawBtn(GuiGraphics gfx, Rect r, String label, boolean enabled, boolean hovered, int color) {
        gfx.fill(r.x, r.y, r.x + r.w, r.y + r.h, !enabled ? 0xFF1D1F26 : (hovered ? 0xFF394154 : 0xFF282C38));
        drawBorder(gfx, r, !enabled ? 0xFF3A3E4A : (hovered ? 0xFF8CC4FF : 0xFF565E73));
        String t = label;
        if (this.font.width(t) > Math.max(8, r.w - 4)) t = this.font.plainSubstrByWidth(t, Math.max(4, r.w - 8)) + "..";
        gfx.drawString(this.font, t, r.x + (r.w - this.font.width(t)) / 2, r.y + (r.h - 8) / 2, enabled ? color : 0xFF6B7080);
    }

    private static void drawBorder(GuiGraphics gfx, Rect r, int color) {
        gfx.fill(r.x, r.y, r.x + r.w, r.y + 1, color);
        gfx.fill(r.x, r.y + r.h - 1, r.x + r.w, r.y + r.h, color);
        gfx.fill(r.x, r.y, r.x + 1, r.y + r.h, color);
        gfx.fill(r.x + r.w - 1, r.y, r.x + r.w, r.y + r.h, color);
    }
}
