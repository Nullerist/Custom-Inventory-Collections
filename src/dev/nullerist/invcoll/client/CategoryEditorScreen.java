package dev.nullerist.invcoll.client;

import dev.nullerist.invcoll.C2SConfigMutationPacket;
import dev.nullerist.invcoll.CollectionCatalog;
import dev.nullerist.invcoll.VaultNetwork;
import dev.nullerist.invcoll.core.CapacityPolicy;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.CountFormatter;
import dev.nullerist.invcoll.core.ItemPickerClassifier;
import dev.nullerist.invcoll.core.LayoutCalculator.Rect;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Lightweight, responsive modal Category Editor for Custom Inventory Collections 0.3.0-alpha.
 * - Zero hard dependency on JEI or other mods.
 * - Dynamic bilingual item & tag picker covering ALL registered Forge items (no 512 cap!).
 * - Draft-only state: closing/canceling discards everything; saving sends a bounded C2S packet
 *   validated by the server before updating the client UI.
 * - Supports Unicode Chinese/English names & Ctrl+V paste (note: GLFW/MC 1.20.1 IME candidate window
 *   positioning depends on the user's OS/input-method mod if not installed).
 */
public final class CategoryEditorScreen extends Screen {
    private enum RuleTab {
        INCLUDE_ITEMS,
        INCLUDE_TAGS,
        EXCLUDE_ITEMS,
        EXCLUDE_TAGS,
        ITEM_CAPS
    }

    private enum ActiveDropdown {
        NONE,
        TYPE,
        MOD
    }

    private final Screen parent;
    private final boolean createMode;
    private final CategoryDefinition original;

    // Draft fields
    private String draftId;
    private String draftName;
    private String draftIcon;
    private int draftOrder;
    private boolean draftEnabled;
    private String draftCapText;
    private final Set<String> incItems = new LinkedHashSet<>();
    private final Set<String> incTags = new LinkedHashSet<>();
    private final Set<String> excItems = new LinkedHashSet<>();
    private final Set<String> excTags = new LinkedHashSet<>();
    // P1 unified Save/Cancel draft buffers: NOTHING is sent until Save is clicked!
    private final Map<String, Long> pendingItemCaps = new LinkedHashMap<>();
    private int pendingOrderDelta = 0;

    // UI state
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

    // Widgets
    private EditBox nameBox;
    private EditBox capBox;
    private EditBox itemCapBox;
    private EditBox searchBox;

    // Picker filter/sort state (0.5.0-beta)
    private ItemPickerClassifier.PickerCategory filterCategory = ItemPickerClassifier.PickerCategory.ALL;
    private String filterModNs = "";
    private ItemPickerClassifier.PickerSortMode sortMode = ItemPickerClassifier.PickerSortMode.DEFAULT;
    private ActiveDropdown activeDropdown = ActiveDropdown.NONE;
    private int dropdownScroll = 0;

    // Cached search results (rebuilt ONLY on query/filter/sort/mode/index change, never per frame!)
    private String cachedQuery = null;
    private boolean cachedTagMode = false;
    private ItemPickerClassifier.PickerCategory cachedCatFilter = null;
    private String cachedModFilter = null;
    private ItemPickerClassifier.PickerSortMode cachedSortMode = null;
    private int cachedIndexVersion = -1;
    private List<ItemSearchIndex.ItemEntry> cachedItemResults = Collections.emptyList();
    private List<ItemSearchIndex.TagEntry> cachedTagResults = Collections.emptyList();

    // Computed layout rectangles
    private int modalX, modalY, modalW, modalH;
    private int leftX, leftW, rightX, rightW;
    private Rect iconBtnRect, moveUpRect, moveDownRect, deleteBtnRect;
    private Rect saveBtnRect, cancelBtnRect;
    private Rect setItemCapBtnRect;
    private final Rect[] tabRects = new Rect[5];
    private Rect selectedListRect, pickerGridRect;
    private Rect typeFilterRect, modFilterRect, sortBtnRect, resetFilterRect;
    private int pickerCols = 6, pickerRows = 6;
    private int visibleSelectedRows = 5;

    public CategoryEditorScreen(Screen parent, CategoryDefinition initialOrNull, boolean createMode) {
        super(Component.m_237115_(createMode ? "gui.inventorycollections.editor.title_new" : "gui.inventorycollections.editor.title_edit"));
        this.parent = parent;
        this.createMode = createMode;
        this.original = initialOrNull;

        if (!createMode && initialOrNull != null) {
            this.draftId = initialOrNull.id;
            this.draftName = initialOrNull.displayName.isEmpty()
                    ? CollectionCatalog.resolveCategoryTitle(initialOrNull).getString()
                    : initialOrNull.displayName;
            this.draftIcon = initialOrNull.iconItemId;
            this.draftOrder = initialOrNull.order;
            this.draftEnabled = initialOrNull.enabled;
            this.draftCapText = initialOrNull.capacityOverride > 0L ? Long.toString(initialOrNull.capacityOverride) : "0";
            this.incItems.addAll(initialOrNull.includeItems);
            this.incTags.addAll(initialOrNull.includeTags);
            this.excItems.addAll(initialOrNull.excludeItems);
            this.excTags.addAll(initialOrNull.excludeTags);
        } else {
            this.draftId = "";
            this.draftName = "";
            this.draftIcon = "minecraft:chest";
            this.draftOrder = 0;
            this.draftEnabled = true;
            this.draftCapText = "0";
        }
    }

    @Override
    public boolean m_7043_() {
        return false; // never pause multiplayer
    }

    @Override
    protected void m_7856_() {
        modalW = Math.min(540, Math.max(320, this.f_96543_ - 20));
        modalH = Math.min(340, Math.max(220, this.f_96544_ - 20));
        modalX = (this.f_96543_ - modalW) / 2;
        modalY = (this.f_96544_ - modalH) / 2;

        leftX = modalX + 8;
        leftW = Math.max(150, (modalW - 24) / 2 - 4);
        rightX = leftX + leftW + 10;
        rightW = modalX + modalW - 8 - rightX;

        nameBox = new EditBox(this.f_96547_, leftX, modalY + 34, leftW - 26, 16, Component.m_237115_("gui.inventorycollections.editor.name"));
        nameBox.m_94199_(CategoryDefinition.MAX_DISPLAY_NAME_LEN);
        nameBox.m_94144_(draftName);
        nameBox.m_94151_(v -> {
            draftName = v == null ? "" : v;
            confirmDelete = false;
        });
        this.m_142416_(nameBox);

        iconBtnRect = new Rect(leftX + leftW - 22, modalY + 33, 20, 18);

        capBox = new EditBox(this.f_96547_, leftX, modalY + 66, 92, 16, Component.m_237115_("gui.inventorycollections.editor.cap"));
        capBox.m_94199_(11);
        capBox.m_94144_(draftCapText);
        capBox.m_94151_(v -> draftCapText = v == null ? "0" : v.trim());
        this.m_142416_(capBox);

        int btnY = modalY + 86;
        moveUpRect = new Rect(leftX, btnY, 44, 15);
        moveDownRect = new Rect(leftX + 47, btnY, 44, 15);
        deleteBtnRect = new Rect(leftX + 94, btnY, Math.max(54, leftW - 94), 15);

        int tabY = modalY + 108;
        int tabW = Math.max(28, (leftW - 8) / 5);
        for (int i = 0; i < 5; i++) {
            tabRects[i] = new Rect(leftX + i * (tabW + 2), tabY, tabW, 14);
        }

        int listTop = tabY + 18;
        int footerTop = modalY + modalH - 24;
        int itemCapRowH = activeTab == RuleTab.ITEM_CAPS ? 22 : 0;
        selectedListRect = new Rect(leftX, listTop + itemCapRowH, leftW, Math.max(36, footerTop - listTop - itemCapRowH - 6));
        visibleSelectedRows = Math.max(2, selectedListRect.h / 14);

        itemCapBox = new EditBox(this.f_96547_, leftX, listTop + 2, Math.max(56, leftW - 52), 15, Component.m_237115_("gui.inventorycollections.editor.item_cap"));
        itemCapBox.m_94199_(11);
        itemCapBox.m_94144_(itemCapText);
        itemCapBox.m_94151_(v -> itemCapText = v == null ? "0" : v.trim());
        itemCapBox.f_93624_ = (activeTab == RuleTab.ITEM_CAPS);
        this.m_142416_(itemCapBox);
        setItemCapBtnRect = new Rect(leftX + leftW - 48, listTop + 2, 48, 15);

        searchBox = new EditBox(this.f_96547_, rightX, modalY + 24, rightW, 16, Component.m_237115_("gui.inventorycollections.editor.search"));
        searchBox.m_94199_(64);
        searchBox.m_94144_(pickerQuery);
        searchBox.m_94151_(v -> {
            pickerQuery = v == null ? "" : v;
            pickerScrollRow = 0;
        });
        this.m_142416_(searchBox);

        int filterY = modalY + 43;
        int resetW = 16;
        int sortW = 18;
        int remW = Math.max(60, rightW - resetW - sortW - 6);
        int typeW = remW / 2;
        int modW = remW - typeW;
        typeFilterRect = new Rect(rightX, filterY, typeW, 14);
        modFilterRect = new Rect(rightX + typeW + 2, filterY, modW, 14);
        sortBtnRect = new Rect(rightX + typeW + 2 + modW + 2, filterY, sortW, 14);
        resetFilterRect = new Rect(sortBtnRect.x + sortW + 2, filterY, resetW, 14);

        int gridTop = modalY + 60;
        int gridH = Math.max(54, footerTop - gridTop - 6);
        pickerGridRect = new Rect(rightX, gridTop, rightW, gridH);
        pickerCols = Math.max(3, rightW / 18);
        pickerRows = Math.max(3, gridH / 18);

        saveBtnRect = new Rect(modalX + modalW - 126, footerTop + 2, 58, 18);
        cancelBtnRect = new Rect(modalX + modalW - 64, footerTop + 2, 56, 18);
    }

    private boolean isTagPickerMode() {
        return !pickingIcon && (activeTab == RuleTab.INCLUDE_TAGS || activeTab == RuleTab.EXCLUDE_TAGS);
    }

    private void ensurePickerResults() {
        boolean tagMode = isTagPickerMode();
        int idxVer = ItemSearchIndex.getIndexVersion();
        if (cachedQuery == null
                || cachedIndexVersion != idxVer
                || cachedTagMode != tagMode
                || cachedCatFilter != filterCategory
                || !filterModNs.equals(cachedModFilter)
                || cachedSortMode != sortMode
                || !pickerQuery.equals(cachedQuery)) {
            cachedQuery = pickerQuery;
            cachedTagMode = tagMode;
            cachedCatFilter = filterCategory;
            cachedModFilter = filterModNs;
            cachedSortMode = sortMode;
            cachedIndexVersion = idxVer;
            if (tagMode) {
                cachedTagResults = ItemSearchIndex.searchTags(pickerQuery, filterModNs);
                cachedItemResults = Collections.emptyList();
            } else {
                cachedItemResults = ItemSearchIndex.searchItems(pickerQuery, filterCategory, filterModNs, sortMode);
                cachedTagResults = Collections.emptyList();
            }
        }
    }

    private String resolveCurrentModLabel() {
        if (filterModNs.isEmpty()) {
            return Component.m_237115_("gui.inventorycollections.picker.mod.all").getString();
        }
        for (ItemPickerClassifier.ModFacet mf : ItemSearchIndex.getAvailableMods()) {
            if (mf.namespace.equalsIgnoreCase(filterModNs)) return mf.displayName;
        }
        return filterModNs;
    }

    private void resetPickerFilters() {
        filterCategory = ItemPickerClassifier.PickerCategory.ALL;
        filterModNs = "";
        sortMode = ItemPickerClassifier.PickerSortMode.DEFAULT;
        pickerQuery = "";
        pickerScrollRow = 0;
        activeDropdown = ActiveDropdown.NONE;
        dropdownScroll = 0;
        if (searchBox != null) searchBox.m_94144_("");
    }

    private Rect computeDropdownRect(int rowCount) {
        Rect anchor = activeDropdown == ActiveDropdown.TYPE ? typeFilterRect : modFilterRect;
        int visibleRows = Math.max(1, Math.min(8, rowCount));
        int h = visibleRows * 13 + 4;
        int w = Math.max(anchor.w, Math.min(rightW, 138));
        int x = Math.max(modalX + 4, Math.min(anchor.x, modalX + modalW - w - 4));
        int y = anchor.y + anchor.h + 1;
        if (y + h > modalY + modalH - 4) {
            y = Math.max(modalY + 4, anchor.y - h - 1);
        }
        return new Rect(x, y, w, h);
    }

    private List<String[]> buildDropdownRows() {
        List<String[]> rows = new ArrayList<>();
        if (activeDropdown == ActiveDropdown.TYPE) {
            Map<ItemPickerClassifier.PickerCategory, Integer> counts = ItemSearchIndex.getCategoryCounts();
            for (ItemPickerClassifier.PickerCategory c : ItemPickerClassifier.PickerCategory.values()) {
                int cnt = counts.getOrDefault(c, 0);
                rows.add(new String[] { c.id, Component.m_237115_(c.translationKey).getString() + " (" + cnt + ")" });
            }
        } else if (activeDropdown == ActiveDropdown.MOD) {
            rows.add(new String[] { "", Component.m_237115_("gui.inventorycollections.picker.mod.all").getString()
                    + " (" + ItemSearchIndex.getAllItems().size() + ")" });
            for (ItemPickerClassifier.ModFacet mf : ItemSearchIndex.getAvailableMods()) {
                rows.add(new String[] { mf.namespace, mf.displayName + " (" + mf.itemCount + ")" });
            }
        }
        return rows;
    }

    private List<String> currentRuleList() {
        switch (activeTab) {
            case INCLUDE_ITEMS: return new ArrayList<>(incItems);
            case INCLUDE_TAGS: return new ArrayList<>(incTags);
            case EXCLUDE_ITEMS: return new ArrayList<>(excItems);
            case EXCLUDE_TAGS: return new ArrayList<>(excTags);
            case ITEM_CAPS:
            default: {
                Map<String, Long> merged = new LinkedHashMap<>(ClientVaultCache.getPlayerVariantCaps());
                for (Map.Entry<String, Long> e : pendingItemCaps.entrySet()) {
                    if (e.getValue() <= 0L) merged.remove(e.getKey());
                    else merged.put(e.getKey(), e.getValue());
                }
                List<String> out = new ArrayList<>();
                for (Map.Entry<String, Long> e : merged.entrySet()) {
                    out.add(e.getKey() + "=" + e.getValue());
                }
                return out;
            }
        }
    }

    private Set<String> currentRuleSet() {
        switch (activeTab) {
            case INCLUDE_ITEMS: return incItems;
            case INCLUDE_TAGS: return incTags;
            case EXCLUDE_ITEMS: return excItems;
            case EXCLUDE_TAGS: return excTags;
            default: return Collections.emptySet();
        }
    }

    private long parseCapOrMinusOne(String raw) {
        if (raw == null || raw.trim().isEmpty()) return 0L;
        try {
            long v = Long.parseLong(raw.trim());
            return v < 0L ? -1L : Math.min(v, ClientVaultCache.getHardCap());
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    private void saveAndClose() {
        if (!ClientVaultCache.isAllowCustomCategories()) {
            statusMessage = Component.m_237115_("cmd.inventorycollections.cat.disabled").getString();
            statusColor = 0xFFFF6E6E;
            return;
        }
        long cap = parseCapOrMinusOne(draftCapText);
        if (cap < 0L) {
            statusMessage = Component.m_237115_("gui.inventorycollections.editor.bad_cap").getString();
            statusColor = 0xFFFF6E6E;
            return;
        }
        String finalName = draftName.trim();
        if (finalName.isEmpty()) {
            statusMessage = Component.m_237115_("gui.inventorycollections.editor.need_name").getString();
            statusColor = 0xFFFF6E6E;
            return;
        }

        int op = createMode ? C2SConfigMutationPacket.OP_CREATE : C2SConfigMutationPacket.OP_UPDATE;
        VaultNetwork.sendToServer(new C2SConfigMutationPacket(
                op,
                createMode ? "" : draftId,
                finalName,
                draftIcon,
                draftOrder,
                draftEnabled,
                cap,
                new ArrayList<>(incItems),
                new ArrayList<>(incTags),
                new ArrayList<>(excItems),
                new ArrayList<>(excTags)
        ));
        if (!createMode && pendingOrderDelta != 0) {
            int steps = Math.abs(pendingOrderDelta);
            int dir = pendingOrderDelta < 0 ? -1 : 1;
            for (int i = 0; i < Math.min(steps, 16); i++) {
                VaultNetwork.sendToServer(C2SConfigMutationPacket.reorder(draftId, dir));
            }
        }
        if (!pendingItemCaps.isEmpty()) {
            VaultNetwork.sendToServer(C2SConfigMutationPacket.batchItemCaps(pendingItemCaps));
        }
        Minecraft.m_91087_().m_91152_(parent);
    }

    @Override
    public void m_88315_(GuiGraphics gfx, int mx, int my, float pt) {
        this.m_280273_(gfx);
        ensurePickerResults();

        // Modal panel
        gfx.m_280509_(modalX, modalY, modalX + modalW, modalY + modalH, 0xF21B1D24);
        drawBorder(gfx, new Rect(modalX, modalY, modalW, modalH), 0xFF7B879E);

        // Header
        String title = createMode
                ? Component.m_237115_("gui.inventorycollections.editor.title_new").getString()
                : Component.m_237110_("gui.inventorycollections.editor.title_edit_id", draftId).getString();
        gfx.m_280488_(this.f_96547_, title, leftX, modalY + 8, 0xFFE8EEFA);

        // Name label + icon button
        gfx.m_280488_(this.f_96547_, Component.m_237115_("gui.inventorycollections.editor.name").getString(), leftX, modalY + 23, 0xFFB8C0D0);
        gfx.m_280509_(iconBtnRect.x, iconBtnRect.y, iconBtnRect.x + iconBtnRect.w, iconBtnRect.y + iconBtnRect.h,
                pickingIcon ? 0xFF39567A : (iconBtnRect.contains(mx, my) ? 0xFF3A3E4C : 0xFF282B36));
        drawBorder(gfx, iconBtnRect, pickingIcon ? 0xFFFFD466 : 0xFF6B7285);
        gfx.m_280203_(resolveItemIcon(draftIcon), iconBtnRect.x + 2, iconBtnRect.y + 1);

        // Capacity label & effective readout
        gfx.m_280488_(this.f_96547_, Component.m_237115_("gui.inventorycollections.editor.cap").getString(), leftX, modalY + 55, 0xFFB8C0D0);
        long parsedCap = parseCapOrMinusOne(draftCapText);
        long effCap = parsedCap > 0L ? Math.min(parsedCap, ClientVaultCache.getHardCap()) : ClientVaultCache.getDefaultCap();
        String effTxt = Component.m_237110_("gui.inventorycollections.editor.cap_effective", CountFormatter.formatExact(effCap)).getString();
        gfx.m_280488_(this.f_96547_, effTxt, leftX + 97, modalY + 70, parsedCap < 0L ? 0xFFFF6E6E : 0xFF8FD49E);

        // Order + Delete/Reset buttons
        boolean canEditExisting = !createMode && original != null;
        drawBtn(gfx, moveUpRect, "▲", canEditExisting, moveUpRect.contains(mx, my), 0xFFE8E8F0);
        drawBtn(gfx, moveDownRect, "▼", canEditExisting, moveDownRect.contains(mx, my), 0xFFE8E8F0);
        if (canEditExisting) {
            boolean isPreset = original.builtinPreset;
            String delLbl = confirmDelete
                    ? Component.m_237115_("gui.inventorycollections.editor.confirm_del").getString()
                    : Component.m_237115_(isPreset ? "gui.inventorycollections.editor.reset_preset" : "gui.inventorycollections.editor.delete").getString();
            drawBtn(gfx, deleteBtnRect, delLbl, true, deleteBtnRect.contains(mx, my), confirmDelete ? 0xFFFF6E6E : (isPreset ? 0xFFFFD488 : 0xFFFFA088));
        }

        // Tabs
        String[] tabLabels = {
                Component.m_237115_("gui.inventorycollections.editor.tab_inc_item").getString(),
                Component.m_237115_("gui.inventorycollections.editor.tab_inc_tag").getString(),
                Component.m_237115_("gui.inventorycollections.editor.tab_exc_item").getString(),
                Component.m_237115_("gui.inventorycollections.editor.tab_exc_tag").getString(),
                Component.m_237115_("gui.inventorycollections.editor.tab_item_cap").getString()
        };
        RuleTab[] tabs = RuleTab.values();
        for (int i = 0; i < 5; i++) {
            boolean act = !pickingIcon && activeTab == tabs[i];
            drawBtn(gfx, tabRects[i], tabLabels[i], true, tabRects[i].contains(mx, my) || act, act ? 0xFF8CC4FF : 0xFFD0D4E0);
        }

        // Item cap quick row
        itemCapBox.f_93624_ = (activeTab == RuleTab.ITEM_CAPS);
        if (activeTab == RuleTab.ITEM_CAPS) {
            drawBtn(gfx, setItemCapBtnRect, Component.m_237115_("gui.inventorycollections.editor.apply").getString(),
                    !selectedCapItemId.isEmpty() && ClientVaultCache.isAllowCapacityOverride(),
                    setItemCapBtnRect.contains(mx, my), 0xFF9DE0A8);
        }

        // Selected rules list
        gfx.m_280509_(selectedListRect.x, selectedListRect.y,
                selectedListRect.x + selectedListRect.w, selectedListRect.y + selectedListRect.h, 0xFF14161C);
        drawBorder(gfx, selectedListRect, 0xFF4C5264);
        List<String> rules = currentRuleList();
        int maxSelScroll = Math.max(0, rules.size() - visibleSelectedRows);
        if (selectedListScroll > maxSelScroll) selectedListScroll = maxSelScroll;
        for (int i = 0; i < visibleSelectedRows && selectedListScroll + i < rules.size(); i++) {
            String r = rules.get(selectedListScroll + i);
            int ry = selectedListRect.y + 2 + i * 14;
            Rect rowRect = new Rect(selectedListRect.x + 2, ry, selectedListRect.w - 4, 13);
            boolean hov = rowRect.contains(mx, my);
            if (hov) gfx.m_280509_(rowRect.x, rowRect.y, rowRect.x + rowRect.w, rowRect.y + rowRect.h, 0xFF282D3B);
            String label = r;
            int maxW = rowRect.w - 14;
            if (this.f_96547_.m_92895_(label) > maxW) label = this.f_96547_.m_92834_(label, maxW - 6) + "...";
            gfx.m_280488_(this.f_96547_, label, rowRect.x + 2, rowRect.y + 2, 0xFFDDE2EC);
            gfx.m_280488_(this.f_96547_, "×", rowRect.x + rowRect.w - 9, rowRect.y + 2, hov ? 0xFFFF7A7A : 0xFF8890A4);
        }

        // Right column picker + filter toolbar
        boolean tagMode = isTagPickerMode();
        String pickerTitle = pickingIcon
                ? Component.m_237115_("gui.inventorycollections.editor.picking_icon").getString()
                : (tagMode
                ? Component.m_237115_("gui.inventorycollections.editor.picker_tags").getString()
                : Component.m_237115_("gui.inventorycollections.editor.picker_items").getString());
        gfx.m_280488_(this.f_96547_, pickerTitle, rightX, modalY + 11, 0xFFD8E0F0);

        String typeLbl = tagMode
                ? Component.m_237115_("gui.inventorycollections.picker.type_na").getString()
                : Component.m_237115_(filterCategory.translationKey).getString();
        boolean typeActive = !tagMode && filterCategory != ItemPickerClassifier.PickerCategory.ALL;
        drawBtn(gfx, typeFilterRect, typeLbl, !tagMode,
                !tagMode && (activeDropdown == ActiveDropdown.TYPE || typeFilterRect.contains(mx, my)),
                typeActive ? 0xFFFFD466 : 0xFFD8E0F0);

        String modLbl = resolveCurrentModLabel();
        boolean modActive = !filterModNs.isEmpty();
        drawBtn(gfx, modFilterRect, modLbl, true,
                activeDropdown == ActiveDropdown.MOD || modFilterRect.contains(mx, my),
                modActive ? 0xFF9DF0B5 : 0xFFD8E0F0);

        drawBtn(gfx, sortBtnRect, "⇅", !tagMode, !tagMode && sortBtnRect.contains(mx, my),
                !tagMode && sortMode != ItemPickerClassifier.PickerSortMode.DEFAULT ? 0xFF8CC4FF : 0xFFD8E0F0);
        boolean anyFilter = typeActive || modActive || !pickerQuery.isEmpty() || sortMode != ItemPickerClassifier.PickerSortMode.DEFAULT;
        drawBtn(gfx, resetFilterRect, "↺", anyFilter, resetFilterRect.contains(mx, my),
                anyFilter ? 0xFFFFC988 : 0xFF707688);

        gfx.m_280509_(pickerGridRect.x, pickerGridRect.y,
                pickerGridRect.x + pickerGridRect.w, pickerGridRect.y + pickerGridRect.h, 0xFF14161C);
        drawBorder(gfx, pickerGridRect, 0xFF4C5264);

        List<Component> hoverTip = null;
        if (tagMode) {
            if (cachedTagResults.isEmpty()) {
                drawCenteredEmptyHint(gfx, Component.m_237115_("gui.inventorycollections.editor.no_results").getString());
            } else {
                int tagRows = Math.max(3, pickerGridRect.h / 16);
                int maxScroll = Math.max(0, cachedTagResults.size() - tagRows);
                if (pickerScrollRow > maxScroll) pickerScrollRow = maxScroll;
                for (int i = 0; i < tagRows && pickerScrollRow + i < cachedTagResults.size(); i++) {
                    ItemSearchIndex.TagEntry te = cachedTagResults.get(pickerScrollRow + i);
                    int ry = pickerGridRect.y + 2 + i * 16;
                    Rect rr = new Rect(pickerGridRect.x + 2, ry, pickerGridRect.w - 4, 15);
                    boolean selected = currentRuleSet().contains(te.tagId);
                    boolean hov = activeDropdown == ActiveDropdown.NONE && rr.contains(mx, my);
                    gfx.m_280509_(rr.x, rr.y, rr.x + rr.w, rr.y + rr.h,
                            selected ? 0xFF2B4A38 : (hov ? 0xFF2B3040 : 0xFF1A1C24));
                    gfx.m_280203_(te.iconStack, rr.x, rr.y - 1);
                    String text = "#" + te.tagId + " (" + te.memberCount + ")";
                    int maxW = rr.w - 20;
                    if (this.f_96547_.m_92895_(text) > maxW) text = this.f_96547_.m_92834_(text, maxW - 6) + "...";
                    gfx.m_280488_(this.f_96547_, text, rr.x + 18, rr.y + 3, selected ? 0xFF9DF0B5 : 0xFFDCE2F0);
                    if (hov) {
                        hoverTip = List.of(
                                Component.m_237113_("#" + te.tagId),
                                Component.m_237110_("gui.inventorycollections.editor.tag_members", te.memberCount)
                        );
                    }
                }
            }
        } else {
            if (cachedItemResults.isEmpty()) {
                drawCenteredEmptyHint(gfx, Component.m_237115_("gui.inventorycollections.editor.no_results").getString());
            } else {
                int totalRows = (cachedItemResults.size() + pickerCols - 1) / pickerCols;
                int maxScroll = Math.max(0, totalRows - pickerRows);
                if (pickerScrollRow > maxScroll) pickerScrollRow = maxScroll;
                Set<String> activeSet = currentRuleSet();
                for (int r = 0; r < pickerRows; r++) {
                    for (int c = 0; c < pickerCols; c++) {
                        int idx = (pickerScrollRow + r) * pickerCols + c;
                        if (idx >= cachedItemResults.size()) break;
                        ItemSearchIndex.ItemEntry ie = cachedItemResults.get(idx);
                        int sx = pickerGridRect.x + 2 + c * 18;
                        int sy = pickerGridRect.y + 2 + r * 18;
                        Rect sr = new Rect(sx, sy, 17, 17);
                        boolean hov = activeDropdown == ActiveDropdown.NONE && sr.contains(mx, my);
                        boolean sel = pickingIcon ? ie.itemId.equals(draftIcon)
                                : (activeTab == RuleTab.ITEM_CAPS ? ie.itemId.equals(selectedCapItemId) : activeSet.contains(ie.itemId));
                        gfx.m_280509_(sr.x, sr.y, sr.x + sr.w, sr.y + sr.h,
                                sel ? 0xFF355C45 : (hov ? 0xFF3C4254 : 0xFF20222B));
                        gfx.m_280203_(ie.iconStack, sr.x, sr.y);
                        if (hov) {
                            List<Component> t = new ArrayList<>();
                            t.add(Component.m_237113_(ie.localizedName));
                            if (!ie.englishName.isEmpty() && !ie.englishName.equalsIgnoreCase(ie.localizedName)) {
                                t.add(Component.m_237113_("EN: " + ie.englishName));
                            }
                            t.add(Component.m_237113_(ie.itemId));
                            t.add(Component.m_237110_("gui.inventorycollections.picker.tooltip_mod", ie.modDisplayName));
                            hoverTip = t;
                        }
                    }
                }
            }
        }

        // Status & Footer buttons
        if (!statusMessage.isEmpty()) {
            gfx.m_280488_(this.f_96547_, statusMessage, leftX, modalY + modalH - 18, statusColor);
        } else if (confirmDelete) {
            gfx.m_280488_(this.f_96547_, Component.m_237115_("gui.inventorycollections.editor.del_warn").getString(),
                    leftX, modalY + modalH - 18, 0xFFFFB070);
        }
        drawBtn(gfx, saveBtnRect, Component.m_237115_("gui.inventorycollections.editor.save").getString(),
                true, saveBtnRect.contains(mx, my), 0xFF9DF0B5);
        drawBtn(gfx, cancelBtnRect, Component.m_237115_("gui.inventorycollections.editor.cancel").getString(),
                true, cancelBtnRect.contains(mx, my), 0xFFE8E8F0);

        super.m_88315_(gfx, mx, my, pt);

        // Floating dropdown popover (clamped inside modal bounds, rendered above grid)
        if (activeDropdown != ActiveDropdown.NONE) {
            List<String[]> rows = buildDropdownRows();
            Rect dr = computeDropdownRect(rows.size());
            int visible = Math.max(1, (dr.h - 4) / 13);
            int maxDropScroll = Math.max(0, rows.size() - visible);
            if (dropdownScroll > maxDropScroll) dropdownScroll = maxDropScroll;
            if (dropdownScroll < 0) dropdownScroll = 0;

            gfx.m_280168_().m_85836_();
            gfx.m_280168_().m_252880_(0f, 0f, 300f);
            gfx.m_280509_(dr.x, dr.y, dr.x + dr.w, dr.y + dr.h, 0xFA141720);
            drawBorder(gfx, dr, 0xFF8CC4FF);
            for (int i = 0; i < visible && dropdownScroll + i < rows.size(); i++) {
                String[] pair = rows.get(dropdownScroll + i);
                int ry = dr.y + 2 + i * 13;
                Rect rr = new Rect(dr.x + 2, ry, dr.w - (maxDropScroll > 0 ? 7 : 4), 12);
                boolean isSel = activeDropdown == ActiveDropdown.TYPE
                        ? filterCategory.id.equals(pair[0])
                        : filterModNs.equalsIgnoreCase(pair[0]);
                boolean hov = rr.contains(mx, my);
                if (isSel || hov) {
                    gfx.m_280509_(rr.x, rr.y, rr.x + rr.w, rr.y + rr.h, isSel ? 0xFF2D4B6A : 0xFF2B3242);
                }
                String txt = pair[1];
                int maxW = Math.max(8, rr.w - 4);
                if (this.f_96547_.m_92895_(txt) > maxW) txt = this.f_96547_.m_92834_(txt, maxW - 4) + "..";
                gfx.m_280488_(this.f_96547_, txt, rr.x + 2, rr.y + 2, isSel ? 0xFFFFD466 : 0xFFE2E8F4);
            }
            if (maxDropScroll > 0) {
                int trackH = dr.h - 4;
                int thumbH = Math.max(8, trackH * visible / rows.size());
                int thumbY = dr.y + 2 + (trackH - thumbH) * dropdownScroll / maxDropScroll;
                gfx.m_280509_(dr.x + dr.w - 4, dr.y + 2, dr.x + dr.w - 2, dr.y + dr.h - 2, 0xFF222634);
                gfx.m_280509_(dr.x + dr.w - 4, thumbY, dr.x + dr.w - 2, thumbY + thumbH, 0xFF8CC4FF);
            }
            gfx.m_280168_().m_85849_();
        } else if (hoverTip != null) {
            gfx.m_280677_(this.f_96547_, hoverTip, Optional.empty(), mx, my);
        } else if (iconBtnRect.contains(mx, my)) {
            gfx.m_280557_(this.f_96547_, Component.m_237115_("gui.inventorycollections.editor.pick_icon_hint"), mx, my);
        } else if (typeFilterRect.contains(mx, my) && !tagMode) {
            gfx.m_280557_(this.f_96547_, Component.m_237115_("gui.inventorycollections.picker.type_hint"), mx, my);
        } else if (modFilterRect.contains(mx, my)) {
            gfx.m_280557_(this.f_96547_, Component.m_237115_("gui.inventorycollections.picker.mod_hint"), mx, my);
        } else if (sortBtnRect.contains(mx, my) && !tagMode) {
            gfx.m_280557_(this.f_96547_, Component.m_237110_("gui.inventorycollections.picker.sort_hint",
                    Component.m_237115_(sortMode.translationKey)), mx, my);
        } else if (resetFilterRect.contains(mx, my)) {
            gfx.m_280557_(this.f_96547_, Component.m_237115_("gui.inventorycollections.picker.reset_hint"), mx, my);
        }
    }

    private void drawCenteredEmptyHint(GuiGraphics gfx, String text) {
        String t = text;
        int maxW = Math.max(24, pickerGridRect.w - 10);
        if (this.f_96547_.m_92895_(t) > maxW) t = this.f_96547_.m_92834_(t, maxW - 4) + "..";
        int tw = this.f_96547_.m_92895_(t);
        gfx.m_280488_(this.f_96547_, t,
                pickerGridRect.x + (pickerGridRect.w - tw) / 2,
                pickerGridRect.y + (pickerGridRect.h - 8) / 2,
                0xFF9098AC);
    }

    @Override
    public boolean m_6375_(double mx, double my, int btn) {
        // Intercept clicks while dropdown is open so nothing leaks to grid behind it
        if (activeDropdown != ActiveDropdown.NONE) {
            List<String[]> rows = buildDropdownRows();
            Rect dr = computeDropdownRect(rows.size());
            if (dr.contains(mx, my) && btn == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                int visible = Math.max(1, (dr.h - 4) / 13);
                int idx = dropdownScroll + (int) ((my - dr.y - 2) / 13);
                if (idx >= 0 && idx < rows.size() && idx < dropdownScroll + visible) {
                    String val = rows.get(idx)[0];
                    if (activeDropdown == ActiveDropdown.TYPE) {
                        for (ItemPickerClassifier.PickerCategory c : ItemPickerClassifier.PickerCategory.values()) {
                            if (c.id.equals(val)) { filterCategory = c; break; }
                        }
                    } else {
                        filterModNs = val;
                    }
                    pickerScrollRow = 0;
                }
                activeDropdown = ActiveDropdown.NONE;
                return true;
            }
            activeDropdown = ActiveDropdown.NONE;
            if (!typeFilterRect.contains(mx, my) && !modFilterRect.contains(mx, my)) {
                return true;
            }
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
            if (!isTagPickerMode() && typeFilterRect.contains(mx, my)) {
                activeDropdown = (activeDropdown == ActiveDropdown.TYPE) ? ActiveDropdown.NONE : ActiveDropdown.TYPE;
                dropdownScroll = 0;
                return true;
            }
            if (modFilterRect.contains(mx, my)) {
                activeDropdown = (activeDropdown == ActiveDropdown.MOD) ? ActiveDropdown.NONE : ActiveDropdown.MOD;
                dropdownScroll = 0;
                return true;
            }
            if (!isTagPickerMode() && sortBtnRect.contains(mx, my)) {
                sortMode = sortMode.next();
                pickerScrollRow = 0;
                return true;
            }
            if (resetFilterRect.contains(mx, my)) {
                resetPickerFilters();
                return true;
            }
            if (cancelBtnRect.contains(mx, my)) {
                Minecraft.m_91087_().m_91152_(parent);
                return true;
            }
            if (saveBtnRect.contains(mx, my)) {
                saveAndClose();
                return true;
            }
            if (iconBtnRect.contains(mx, my)) {
                pickingIcon = !pickingIcon;
                pickerScrollRow = 0;
                return true;
            }
            if (!createMode && original != null) {
                if (moveUpRect.contains(mx, my)) {
                    pendingOrderDelta--;
                    statusMessage = Component.m_237110_("gui.inventorycollections.editor.order_draft", pendingOrderDelta).getString();
                    statusColor = 0xFFFFD488;
                    return true;
                }
                if (moveDownRect.contains(mx, my)) {
                    pendingOrderDelta++;
                    statusMessage = Component.m_237110_("gui.inventorycollections.editor.order_draft", pendingOrderDelta).getString();
                    statusColor = 0xFFFFD488;
                    return true;
                }
                if (deleteBtnRect.contains(mx, my)) {
                    if (!confirmDelete && !original.builtinPreset) {
                        confirmDelete = true;
                        return true;
                    }
                    VaultNetwork.sendToServer(C2SConfigMutationPacket.deleteOrReset(draftId));
                    Minecraft.m_91087_().m_91152_(parent);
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
                    return true;
                }
            }
            if (activeTab == RuleTab.ITEM_CAPS && setItemCapBtnRect.contains(mx, my) && !selectedCapItemId.isEmpty()) {
                long cap = parseCapOrMinusOne(itemCapText);
                if (cap < 0L) {
                    statusMessage = Component.m_237115_("gui.inventorycollections.editor.bad_cap").getString();
                    statusColor = 0xFFFF6E6E;
                } else {
                    pendingItemCaps.put(selectedCapItemId, cap);
                    statusMessage = Component.m_237110_("gui.inventorycollections.editor.draft_pending",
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
                    if (activeTab == RuleTab.ITEM_CAPS) {
                        int eq = target.indexOf('=');
                        if (eq > 0) {
                            pendingItemCaps.put(target.substring(0, eq), 0L);
                        }
                    } else {
                        currentRuleSet().remove(target);
                    }
                    return true;
                }
            }
            if (pickerGridRect.contains(mx, my)) {
                ensurePickerResults();
                if (isTagPickerMode()) {
                    int idx = pickerScrollRow + (int) ((my - pickerGridRect.y - 2) / 16);
                    if (idx >= 0 && idx < cachedTagResults.size()) {
                        toggleRule(cachedTagResults.get(idx).tagId);
                        return true;
                    }
                } else {
                    int c = (int) ((mx - pickerGridRect.x - 2) / 18);
                    int r = (int) ((my - pickerGridRect.y - 2) / 18);
                    if (c >= 0 && c < pickerCols && r >= 0 && r < pickerRows) {
                        int idx = (pickerScrollRow + r) * pickerCols + c;
                        if (idx >= 0 && idx < cachedItemResults.size()) {
                            String itemId = cachedItemResults.get(idx).itemId;
                            if (pickingIcon) {
                                draftIcon = itemId;
                                pickingIcon = false;
                            } else if (activeTab == RuleTab.ITEM_CAPS) {
                                selectedCapItemId = itemId;
                                Long existing = ClientVaultCache.getPlayerVariantCaps().get(itemId);
                                itemCapText = existing == null ? "0" : Long.toString(existing);
                                itemCapBox.m_94144_(itemCapText);
                            } else {
                                toggleRule(itemId);
                            }
                            return true;
                        }
                    }
                }
            }
        }
        return super.m_6375_(mx, my, btn);
    }

    private void toggleRule(String id) {
        Set<String> set = currentRuleSet();
        if (!set.remove(id)) {
            if (set.size() < CategoryDefinition.MAX_RULES_PER_LIST) {
                set.add(id);
            } else {
                statusMessage = Component.m_237115_("cmd.inventorycollections.cat.rule_limit").getString();
                statusColor = 0xFFFF6E6E;
            }
        }
    }

    @Override
    public boolean m_6050_(double mx, double my, double delta) {
        int step = delta > 0 ? -1 : 1;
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
        if (pickerGridRect.contains(mx, my)) {
            pickerScrollRow = Math.max(0, pickerScrollRow + step);
            return true;
        }
        if (selectedListRect.contains(mx, my)) {
            selectedListScroll = Math.max(0, selectedListScroll + step);
            return true;
        }
        return super.m_6050_(mx, my, delta);
    }

    @Override
    public boolean m_7933_(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (activeDropdown != ActiveDropdown.NONE) {
                activeDropdown = ActiveDropdown.NONE;
                return true;
            }
            if (pickingIcon) {
                pickingIcon = false;
                return true;
            }
            Minecraft.m_91087_().m_91152_(parent);
            return true;
        }
        return super.m_7933_(key, scan, mods);
    }

    private static ItemStack resolveItemIcon(String id) {
        if (CategoryDefinition.isValidResourceId(id)) {
            Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(id));
            if (item != null && item != Items.f_41852_) {
                return new ItemStack(item);
            }
        }
        return new ItemStack(Items.f_42694_);
    }

    private void drawBtn(GuiGraphics gfx, Rect r, String label, boolean enabled, boolean hovered, int color) {
        int bg = !enabled ? 0xFF1D1F26 : (hovered ? 0xFF394154 : 0xFF282C38);
        gfx.m_280509_(r.x, r.y, r.x + r.w, r.y + r.h, bg);
        drawBorder(gfx, r, !enabled ? 0xFF3A3E4A : (hovered ? 0xFF8CC4FF : 0xFF565E73));
        String t = label;
        int maxW = Math.max(8, r.w - 4);
        if (this.f_96547_.m_92895_(t) > maxW) t = this.f_96547_.m_92834_(t, maxW - 4) + "..";
        int tw = this.f_96547_.m_92895_(t);
        gfx.m_280488_(this.f_96547_, t, r.x + (r.w - tw) / 2, r.y + (r.h - 8) / 2, enabled ? color : 0xFF6B7080);
    }

    private static void drawBorder(GuiGraphics gfx, Rect r, int color) {
        gfx.m_280509_(r.x, r.y, r.x + r.w, r.y + 1, color);
        gfx.m_280509_(r.x, r.y + r.h - 1, r.x + r.w, r.y + r.h, color);
        gfx.m_280509_(r.x, r.y, r.x + 1, r.y + r.h, color);
        gfx.m_280509_(r.x + r.w - 1, r.y, r.x + r.w, r.y + r.h, color);
    }
}
