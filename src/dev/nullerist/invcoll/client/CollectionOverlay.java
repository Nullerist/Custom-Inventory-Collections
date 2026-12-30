package dev.nullerist.invcoll.client;

import dev.nullerist.invcoll.C2SConfigMutationPacket;
import dev.nullerist.invcoll.C2SVaultActionPacket;
import dev.nullerist.invcoll.CollectionCatalog;
import dev.nullerist.invcoll.InventoryCollectionsClientConfig;
import dev.nullerist.invcoll.VaultActionHandler;
import dev.nullerist.invcoll.VaultNetwork;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.CountFormatter;
import dev.nullerist.invcoll.core.ExpandDirection;
import dev.nullerist.invcoll.core.LayoutCalculator;
import dev.nullerist.invcoll.core.SweepWithdrawTracker;
import dev.nullerist.invcoll.core.VaultLedger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.EventPriority;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Pure Forge ScreenEvent overlay for Custom Inventory Collections 0.3.0-alpha.
 * Preserves ALL accepted interactions (16x16 drawer icon, entry drag + context menu,
 * Shift+Left-Drag sweep, right-click half-withdraw, Sophisticated Backpack, Curios auto-suspend).
 *
 * 0.3.0-alpha additions:
 * - Scrollable category rail with up/down arrows (supports up to 64 categories).
 * - Always-reachable '+' button at bottom of expanded rail -> opens {@link CategoryEditorScreen}.
 * - Right-click any non-recovery category button (empty cursor) OR panel header edit button -> edit category.
 */
public final class CollectionOverlay {
    private static final ResourceLocation ENTRY_ICON_TEX =
            new ResourceLocation("inventorycollections", "textures/gui/collection_entry.png");
    private static final int INV_SLOT_MIN = 9;
    private static final int INV_SLOT_MAX = 44;

    private static boolean categoriesExpanded = false;
    private static String selectedCategoryId = null;
    private static boolean ownedOnly = false;
    private static String searchQuery = "";
    private static int scrollRow = 0;
    private static int railScrollOffset = 0;

    // Input ownership & drag state
    private static int ownedMouseButton = -1;
    private static boolean draggingScrollbar = false;
    private static boolean shiftDraggingInventory = false;
    private static final SweepWithdrawTracker SWEEP_WITHDRAW = new SweepWithdrawTracker();
    private static double lastDragX = 0.0;
    private static double lastDragY = 0.0;
    private static final Set<Integer> sweptSlots = new HashSet<>();

    // Entry button drag & context menu state
    private static boolean entryDragCandidate = false;
    private static boolean entryDragging = false;
    private static double dragStartMouseX = 0.0;
    private static double dragStartMouseY = 0.0;
    private static int dragStartOffsetX = 0;
    private static int dragStartOffsetY = 0;
    private static int liveOffsetX = 0;
    private static int liveOffsetY = 0;
    private static boolean contextMenuOpen = false;

    private static EditBox searchBox = null;

    // Lightweight display cache
    private static int cachedRevision = -1;
    private static String cachedCatId = null;
    private static String cachedQuery = null;
    private static boolean cachedOwnedOnly = false;
    private static List<ClientVaultCache.DisplayEntry> cachedEntries = new ArrayList<>();

    private CollectionOverlay() {}

    public static void register() {
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, CollectionOverlay::onScreenInit);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, CollectionOverlay::onScreenClosing);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, CollectionOverlay::onClientLogout);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, CollectionOverlay::onRenderPost);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGH, CollectionOverlay::onMousePressed);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGH, CollectionOverlay::onMouseReleased);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGH, CollectionOverlay::onMouseDragged);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGH, CollectionOverlay::onMouseScrolled);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGH, CollectionOverlay::onKeyPressed);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGH, CollectionOverlay::onCharTyped);
    }

    private static void resetInputState() {
        ownedMouseButton = -1;
        draggingScrollbar = false;
        shiftDraggingInventory = false;
        SWEEP_WITHDRAW.cancel();
        sweptSlots.clear();
        entryDragCandidate = false;
        entryDragging = false;
        contextMenuOpen = false;
        if (searchBox != null) searchBox.m_93692_(false);
    }

    private static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        resetInputState();
        selectedCategoryId = null;
        railScrollOffset = 0;
        ClientVaultCache.resetOnDisconnect();
    }

    private static boolean isRecipeBookOpen(InventoryScreen inv) {
        return inv.m_5564_() != null && inv.m_5564_().m_100385_();
    }

    private static CategoryDefinition resolveSelectedCategory() {
        if (selectedCategoryId == null) return null;
        CategoryDefinition found = ClientVaultCache.findVisibleCategory(selectedCategoryId);
        if (found == null) selectedCategoryId = null;
        return found;
    }

    private static LayoutCalculator.ComputedLayout computeLayout(InventoryScreen inv) {
        List<CategoryDefinition> cats = ClientVaultCache.getVisibleCategories();
        CategoryDefinition sel = resolveSelectedCategory();
        int ox = entryDragging ? liveOffsetX : InventoryCollectionsClientConfig.getEntryOffsetX();
        int oy = entryDragging ? liveOffsetY : InventoryCollectionsClientConfig.getEntryOffsetY();
        boolean showAdd = ClientVaultCache.isAllowCustomCategories();
        boolean showEdit = sel != null && !sel.isRecoveryView() && ClientVaultCache.isAllowCustomCategories();
        LayoutCalculator.ComputedLayout layout = LayoutCalculator.compute(
                inv.f_96543_, inv.f_96544_,
                inv.getGuiLeft(), inv.getGuiTop(), inv.getXSize(), inv.getYSize(),
                isRecipeBookOpen(inv), cats.size(), categoriesExpanded, sel != null,
                ox, oy, InventoryCollectionsClientConfig.getExpandDirection(), contextMenuOpen,
                railScrollOffset, showAdd, showEdit
        );
        railScrollOffset = layout.railScrollOffset;
        return layout;
    }

    private static void ensureSearchBox(LayoutCalculator.ComputedLayout layout) {
        Font font = Minecraft.m_91087_().f_91062_;
        if (searchBox == null) {
            searchBox = new EditBox(font, 0, 0, 60, 12, Component.m_237115_("gui.inventorycollections.search"));
            searchBox.m_94199_(64);
            searchBox.m_94144_(searchQuery);
            searchBox.m_94151_(val -> {
                searchQuery = val == null ? "" : val;
                scrollRow = 0;
                SWEEP_WITHDRAW.cancel();
            });
        }
        if (layout.panelVisible) {
            searchBox.m_252865_(layout.searchRect.x);
            searchBox.m_253211_(layout.searchRect.y);
            searchBox.m_93674_(layout.searchRect.w);
        }
    }

    private static List<ClientVaultCache.DisplayEntry> getEntries(CategoryDefinition sel) {
        int rev = ClientVaultCache.getRevision();
        String curId = sel == null ? null : sel.id;
        boolean catChanged = (curId == null ? cachedCatId != null : !curId.equals(cachedCatId));
        if (rev != cachedRevision || catChanged || ownedOnly != cachedOwnedOnly || !searchQuery.equals(cachedQuery)) {
            cachedRevision = rev;
            cachedCatId = curId;
            cachedOwnedOnly = ownedOnly;
            cachedQuery = searchQuery;
            cachedEntries = sel == null
                    ? new ArrayList<>()
                    : ClientVaultCache.buildDisplayEntries(sel, searchQuery, ownedOnly);
        }
        return cachedEntries;
    }

    private static int maxScrollRow(int totalItems, int cols, int visibleRows) {
        if (cols <= 0 || totalItems <= 0) return 0;
        int totalRows = (totalItems + cols - 1) / cols;
        return Math.max(0, totalRows - visibleRows);
    }

    private static Slot findMainInventorySlotAt(InventoryScreen inv, double mx, double my) {
        int gl = inv.getGuiLeft();
        int gt = inv.getGuiTop();
        for (int idx = INV_SLOT_MIN; idx <= INV_SLOT_MAX; idx++) {
            Slot slot = inv.m_6262_().m_38853_(idx);
            if (slot == null) continue;
            int sx = gl + slot.f_40220_;
            int sy = gt + slot.f_40221_;
            if (mx >= sx - 1 && mx < sx + 17 && my >= sy - 1 && my < sy + 17) return slot;
        }
        return null;
    }

    private static void trySweepDepositSlot(InventoryScreen inv, CategoryDefinition sel, Slot slot) {
        if (slot == null || sel == null || sel.isRecoveryView()) return;
        int idx = slot.f_40219_;
        if (idx < INV_SLOT_MIN || idx > INV_SLOT_MAX) return;
        if (sweptSlots.contains(idx)) return;
        if (!slot.m_6657_()) return;
        if (!CollectionCatalog.matchesCategory(slot.m_7993_(), sel)) return;
        sweptSlots.add(idx);
        VaultNetwork.sendToServer(new C2SVaultActionPacket(
                VaultActionHandler.Action.QUICK_DEPOSIT_SLOT.code,
                inv.m_6262_().f_38840_, sel.id, "", idx, false
        ));
    }

    private static final class GridHit {
        final int localSlot;
        final ClientVaultCache.DisplayEntry entry;

        GridHit(int localSlot, ClientVaultCache.DisplayEntry entry) {
            this.localSlot = localSlot;
            this.entry = entry;
        }
    }

    private static GridHit findGridEntryAt(LayoutCalculator.ComputedLayout layout, CategoryDefinition sel, double mx, double my) {
        if (!layout.panelVisible || sel == null || !layout.gridRect.contains(mx, my)) return null;
        List<ClientVaultCache.DisplayEntry> entries = getEntries(sel);
        for (int local = 0; local < layout.pageCapacity(); local++) {
            LayoutCalculator.Rect sr = layout.slotRect(local);
            if (sr != null && sr.contains(mx, my)) {
                int dataIdx = scrollRow * layout.columns + local;
                if (dataIdx >= 0 && dataIdx < entries.size()) {
                    return new GridHit(local, entries.get(dataIdx));
                }
                return null;
            }
        }
        return null;
    }

    private static void onScreenInit(ScreenEvent.Init.Post event) {
        resetInputState();
        if (!(event.getScreen() instanceof InventoryScreen)) return;
        InventoryScreen inv = (InventoryScreen) event.getScreen();
        ensureSearchBox(computeLayout(inv));
        ClientVaultCache.requestInitialSync(System.currentTimeMillis());
    }

    private static void onScreenClosing(ScreenEvent.Closing event) {
        resetInputState();
    }

    private static void onRenderPost(ScreenEvent.Render.Post event) {
        if (!(event.getScreen() instanceof InventoryScreen)) return;
        ClientVaultCache.tickPendingResync(System.currentTimeMillis());
        InventoryScreen inv = (InventoryScreen) event.getScreen();
        if (SWEEP_WITHDRAW.isActive() && (!Screen.m_96638_() || !inv.m_6262_().m_142621_().m_41619_())) {
            SWEEP_WITHDRAW.cancel();
        }
        GuiGraphics gfx = event.getGuiGraphics();
        Font font = Minecraft.m_91087_().f_91062_;
        int mx = event.getMouseX();
        int my = event.getMouseY();
        float pt = event.getPartialTick();

        List<CategoryDefinition> cats = ClientVaultCache.getVisibleCategories();
        CategoryDefinition sel = resolveSelectedCategory();
        LayoutCalculator.ComputedLayout layout = computeLayout(inv);
        ensureSearchBox(layout);
        boolean locked = InventoryCollectionsClientConfig.isLocked();
        ExpandDirection prefDir = InventoryCollectionsClientConfig.getExpandDirection();

        // Entry toggle (18x18) with preserved original 16x16 drawer icon
        if (entryDragging) {
            gfx.m_280509_(layout.entryRect.x, layout.entryRect.y,
                    layout.entryRect.x + layout.entryRect.w, layout.entryRect.y + layout.entryRect.h, 0xFF3A3520);
            drawBorder(gfx, layout.entryRect, 0xFFFFD466);
        } else if (locked) {
            gfx.m_280509_(layout.entryRect.x, layout.entryRect.y,
                    layout.entryRect.x + layout.entryRect.w, layout.entryRect.y + layout.entryRect.h,
                    categoriesExpanded ? 0xFF28374A : (layout.entryRect.contains(mx, my) ? 0xFF323946 : 0xFF222630));
            drawBorder(gfx, layout.entryRect, 0xFF7FA6C9);
        } else {
            drawSlotButton(gfx, layout.entryRect, categoriesExpanded, layout.entryRect.contains(mx, my));
        }
        gfx.m_280163_(ENTRY_ICON_TEX, layout.entryRect.x + 1, layout.entryRect.y + 1, 0f, 0f, 16, 16, 16, 16);
        if (locked && !entryDragging) {
            gfx.m_280509_(layout.entryRect.x + 14, layout.entryRect.y + 1,
                    layout.entryRect.x + 17, layout.entryRect.y + 4, 0xFF8CC4FF);
        }

        // Scrollable category rail + always-reachable '+' create button
        if (categoriesExpanded) {
            if (layout.railScrollable) {
                drawMiniArrow(gfx, font, layout.railScrollUpRect, "▲", layout.railScrollOffset > 0, layout.railScrollUpRect.contains(mx, my));
                drawMiniArrow(gfx, font, layout.railScrollDownRect, "▼", layout.railScrollOffset < layout.maxRailScroll, layout.railScrollDownRect.contains(mx, my));
            }
            for (int i = 0; i < layout.categoryRects.size(); i++) {
                int catIdx = layout.railScrollOffset + i;
                if (catIdx >= cats.size()) break;
                CategoryDefinition c = cats.get(catIdx);
                LayoutCalculator.Rect r = layout.categoryRects.get(i);
                boolean active = sel != null && sel.id.equals(c.id);
                drawSlotButton(gfx, r, active, r.contains(mx, my));
                gfx.m_280203_(CollectionCatalog.resolveCategoryIcon(c), r.x + 1, r.y + 1);
            }
            if (layout.addCategoryRect.w > 0) {
                boolean hovAdd = layout.addCategoryRect.contains(mx, my);
                drawSlotButton(gfx, layout.addCategoryRect, false, hovAdd);
                gfx.m_280488_(font, "+", layout.addCategoryRect.x + 6, layout.addCategoryRect.y + 5, hovAdd ? 0xFF9DF0B5 : 0xFFE8E8F0);
            }
        }

        // Collection panel
        if (layout.panelVisible && sel != null) {
            LayoutCalculator.Rect pr = layout.panelRect;
            gfx.m_280509_(pr.x, pr.y, pr.x + pr.w, pr.y + pr.h, 0xF0222228);
            drawBorder(gfx, pr, sel.isRecoveryView() ? 0xFFD69A4C : 0xFF6B6E7A);

            int titleLimitX = layout.editCategoryRect.w > 0 ? layout.editCategoryRect.x : layout.ownedToggleRect.x;
            String title = CollectionCatalog.resolveCategoryTitle(sel).getString();
            int maxTitleW = Math.max(12, titleLimitX - pr.x - 6);
            if (font.m_92895_(title) > maxTitleW) {
                title = font.m_92834_(title, Math.max(4, maxTitleW - 6)) + "..";
            }
            gfx.m_280488_(font, title, pr.x + 5, pr.y + 5, sel.isRecoveryView() ? 0xFFFFD488 : 0xFFE8E8F0);

            if (layout.editCategoryRect.w > 0) {
                boolean hovEdit = layout.editCategoryRect.contains(mx, my);
                gfx.m_280509_(layout.editCategoryRect.x, layout.editCategoryRect.y,
                        layout.editCategoryRect.x + layout.editCategoryRect.w,
                        layout.editCategoryRect.y + layout.editCategoryRect.h,
                        hovEdit ? 0xFF45516A : 0xFF32343F);
                drawBorder(gfx, layout.editCategoryRect, hovEdit ? 0xFF8CC4FF : 0xFF5A5D6A);
                gfx.m_280488_(font, "✎", layout.editCategoryRect.x + 2, layout.editCategoryRect.y + 2, 0xFFE8E8F0);
            }

            boolean hovOwned = layout.ownedToggleRect.contains(mx, my);
            gfx.m_280509_(layout.ownedToggleRect.x, layout.ownedToggleRect.y,
                    layout.ownedToggleRect.x + layout.ownedToggleRect.w,
                    layout.ownedToggleRect.y + layout.ownedToggleRect.h,
                    ownedOnly ? 0xFF3E6E4A : (hovOwned ? 0xFF454754 : 0xFF32343F));
            drawBorder(gfx, layout.ownedToggleRect, ownedOnly ? 0xFF6CCF83 : 0xFF5A5D6A);
            String ownLbl = ownedOnly ? "有" : "全";
            int lw = font.m_92895_(ownLbl);
            gfx.m_280488_(font, ownLbl, layout.ownedToggleRect.x + (layout.ownedToggleRect.w - lw) / 2, layout.ownedToggleRect.y + 2, 0xFFFFFFFF);

            boolean hovClose = layout.closeRect.contains(mx, my);
            gfx.m_280509_(layout.closeRect.x, layout.closeRect.y, layout.closeRect.x + layout.closeRect.w, layout.closeRect.y + layout.closeRect.h, hovClose ? 0xFFAA3B3B : 0xFF3A3C48);
            gfx.m_280488_(font, "x", layout.closeRect.x + 2, layout.closeRect.y + 1, 0xFFFFFFFF);

            searchBox.m_88315_(gfx, mx, my, pt);

            List<ClientVaultCache.DisplayEntry> entries = getEntries(sel);
            int totalRows = layout.columns > 0 ? (entries.size() + layout.columns - 1) / layout.columns : 0;
            int maxScroll = maxScrollRow(entries.size(), layout.columns, layout.visibleRows);
            if (scrollRow > maxScroll) scrollRow = maxScroll;
            if (scrollRow < 0) scrollRow = 0;

            int startIdx = scrollRow * layout.columns;
            ClientVaultCache.DisplayEntry hoveredEntry = null;
            gfx.m_280588_(layout.gridRect.x, layout.gridRect.y, layout.gridRect.x + layout.gridRect.w, layout.gridRect.y + layout.gridRect.h);
            for (int local = 0; local < layout.pageCapacity(); local++) {
                LayoutCalculator.Rect sr = layout.slotRect(local);
                if (sr == null) continue;
                int dataIdx = startIdx + local;
                boolean hovered = sr.contains(mx, my);
                gfx.m_280509_(sr.x, sr.y, sr.x + sr.w, sr.y + sr.h, hovered ? 0xFF3F4352 : 0xFF2C2E38);
                gfx.m_280509_(sr.x + 1, sr.y + 1, sr.x + sr.w - 1, sr.y + sr.h - 1, hovered ? 0xFF343846 : 0xFF1E2028);
                if (dataIdx < entries.size()) {
                    ClientVaultCache.DisplayEntry de = entries.get(dataIdx);
                    gfx.m_280203_(de.stack, sr.x + 1, sr.y + 1);
                    if (de.isOwned()) {
                        gfx.m_280302_(font, de.stack, sr.x + 1, sr.y + 1, CountFormatter.formatBadge(de.count));
                        if ("quiver".equals(sel.id)) {
                            int rank = ClientVaultCache.getQuiverPriorityRank(de.key.variantId());
                            if (rank > 0 && rank <= 9) {
                                gfx.m_280168_().m_85836_();
                                gfx.m_280168_().m_252880_(0f, 0f, 260f);
                                gfx.m_280488_(font, "#" + rank, sr.x + 1, sr.y + 1, rank == 1 ? 0xFFFFD466 : 0xFF9DE0FF);
                                gfx.m_280168_().m_85849_();
                            }
                        }
                    } else {
                        gfx.m_280168_().m_85836_();
                        gfx.m_280168_().m_252880_(0f, 0f, 200f);
                        gfx.m_280509_(sr.x + 1, sr.y + 1, sr.x + sr.w - 1, sr.y + sr.h - 1, 0xAA18181E);
                        gfx.m_280168_().m_85849_();
                    }
                    if (hovered) hoveredEntry = de;
                }
            }
            gfx.m_280618_();

            LayoutCalculator.Rect sbr = layout.scrollbarRect;
            gfx.m_280509_(sbr.x, sbr.y, sbr.x + sbr.w, sbr.y + sbr.h, 0xFF1A1B22);
            LayoutCalculator.Rect tr = layout.thumbRect(totalRows, scrollRow);
            gfx.m_280509_(tr.x, tr.y, tr.x + tr.w, tr.y + tr.h, draggingScrollbar ? 0xFFB0B6C8 : 0xFF6E7384);

            if (!entryDragging && !contextMenuOpen && hoveredEntry != null) {
                List<Component> lines = new ArrayList<>(hoveredEntry.stack.m_41651_(Minecraft.m_91087_().f_91074_, TooltipFlag.f_256730_));
                if (hoveredEntry.isOwned()) {
                    lines.add(Component.m_237110_("gui.inventorycollections.tooltip.owned",
                            CountFormatter.formatExact(hoveredEntry.count),
                            CountFormatter.formatExact(hoveredEntry.effectiveCap)));
                } else {
                    lines.add(Component.m_237110_("gui.inventorycollections.tooltip.ghost",
                            CountFormatter.formatExact(hoveredEntry.effectiveCap)));
                }
                if (sel.isRecoveryView()) {
                    lines.add(Component.m_237115_("msg.inventorycollections.recovery_withdraw_only"));
                } else {
                    lines.add(Component.m_237115_("gui.inventorycollections.tooltip.controls"));
                    if ("quiver".equals(sel.id) && hoveredEntry.isOwned()) {
                        int rank = ClientVaultCache.getQuiverPriorityRank(hoveredEntry.key.variantId());
                        if (rank > 0) {
                            lines.add(Component.m_237110_("gui.inventorycollections.quiver.rank", rank));
                        }
                        lines.add(Component.m_237115_("gui.inventorycollections.quiver.pin_hint"));
                    }
                }
                gfx.m_280677_(font, lines, Optional.empty(), mx, my);
            } else if (!entryDragging && !contextMenuOpen && layout.editCategoryRect.contains(mx, my)) {
                gfx.m_280557_(font, Component.m_237115_("gui.inventorycollections.editor.open_hint"), mx, my);
            }
        }

        // Right-click position menu
        if (contextMenuOpen && layout.contextMenuVisible) {
            gfx.m_280168_().m_85836_();
            gfx.m_280168_().m_252880_(0f, 0f, 350f);
            LayoutCalculator.Rect mr = layout.contextMenuRect;
            gfx.m_280509_(mr.x, mr.y, mr.x + mr.w, mr.y + mr.h, 0xF51B1D24);
            drawBorder(gfx, mr, 0xFF8CC4FF);
            String lockText = Component.m_237115_(locked ? "gui.inventorycollections.menu.unlock" : "gui.inventorycollections.menu.lock").getString();
            String dirText = Component.m_237110_("gui.inventorycollections.menu.direction", Component.m_237115_(prefDir.translationKey())).getString();
            String resetText = Component.m_237115_("gui.inventorycollections.menu.reset").getString();
            drawMenuRow(gfx, font, layout.menuLockRect, lockText, layout.menuLockRect.contains(mx, my), locked ? 0xFF8CC4FF : 0xFFE8E8F0);
            drawMenuRow(gfx, font, layout.menuDirRect, dirText, layout.menuDirRect.contains(mx, my), 0xFFE8E8F0);
            drawMenuRow(gfx, font, layout.menuResetRect, resetText, layout.menuResetRect.contains(mx, my), 0xFFFFC988);
            gfx.m_280168_().m_85849_();
        }

        // Rail tooltips
        if (!entryDragging && !contextMenuOpen) {
            if (layout.entryRect.contains(mx, my)) {
                List<Component> tip = new ArrayList<>();
                tip.add(Component.m_237115_("gui.inventorycollections.entry"));
                tip.add(Component.m_237115_(locked ? "gui.inventorycollections.entry_hint_locked" : "gui.inventorycollections.entry_hint_unlocked"));
                tip.add(Component.m_237110_("gui.inventorycollections.menu.direction", Component.m_237115_(prefDir.translationKey())));
                if (layout.panelTooNarrow) tip.add(Component.m_237115_("gui.inventorycollections.narrow_warning"));
                if (ClientVaultCache.getOmittedWarningCount() > 0) {
                    tip.add(Component.m_237110_("gui.inventorycollections.sync_oversized_notice",
                            ClientVaultCache.getOmittedWarningCount(),
                            CountFormatter.formatExact(ClientVaultCache.getOmittedItemTotal())));
                }
                gfx.m_280677_(font, tip, Optional.empty(), mx, my);
            } else if (categoriesExpanded) {
                if (layout.addCategoryRect.contains(mx, my)) {
                    gfx.m_280557_(font, Component.m_237115_("gui.inventorycollections.editor.add_hint"), mx, my);
                } else {
                    for (int i = 0; i < layout.categoryRects.size(); i++) {
                        int catIdx = layout.railScrollOffset + i;
                        if (catIdx >= cats.size()) break;
                        if (layout.categoryRects.get(i).contains(mx, my)) {
                            CategoryDefinition c = cats.get(catIdx);
                            List<Component> tip = new ArrayList<>();
                            tip.add(CollectionCatalog.resolveCategoryTitle(c));
                            if ("quiver".equals(c.id)) {
                                tip.add(Component.m_237110_("gui.inventorycollections.quiver.mode",
                                        Component.m_237115_(ClientVaultCache.getQuiverAmmoMode().translationKey())));
                                VaultLedger.VaultEntry<net.minecraft.nbt.CompoundTag> pref = ClientVaultCache.findPreferredQuiverEntry(null);
                                if (pref != null && pref.payload() != null) {
                                    ItemStack ps = CollectionCatalog.deserializeSingleStack(pref.payload());
                                    if (!ps.m_41619_()) {
                                        tip.add(Component.m_237110_("gui.inventorycollections.quiver.preferred",
                                                ps.m_41786_(), CountFormatter.formatExact(pref.count())));
                                    }
                                }
                            }
                            if (!c.isRecoveryView() && ClientVaultCache.isAllowCustomCategories()) {
                                tip.add(Component.m_237115_("gui.inventorycollections.editor.rc_hint"));
                            }
                            gfx.m_280677_(font, tip, Optional.empty(), mx, my);
                            break;
                        }
                    }
                }
            }
        }
    }

    private static void drawMiniArrow(GuiGraphics gfx, Font font, LayoutCalculator.Rect r, String sym, boolean enabled, boolean hovered) {
        gfx.m_280509_(r.x, r.y, r.x + r.w, r.y + r.h, hovered && enabled ? 0xFF394154 : 0xFF222530);
        drawBorder(gfx, r, enabled ? 0xFF5A6275 : 0xFF363945);
        gfx.m_280488_(font, sym, r.x + 5, r.y + 1, enabled ? 0xFFDDE4F2 : 0xFF5B6070);
    }

    private static void drawMenuRow(GuiGraphics gfx, Font font, LayoutCalculator.Rect r, String label, boolean hovered, int color) {
        if (hovered) gfx.m_280509_(r.x, r.y, r.x + r.w, r.y + r.h, 0xFF31445E);
        String text = label;
        int maxW = Math.max(8, r.w - 6);
        if (font.m_92895_(text) > maxW) text = font.m_92834_(text, maxW - 6) + "...";
        gfx.m_280488_(font, text, r.x + 3, r.y + 3, color);
    }

    private static void onMousePressed(ScreenEvent.MouseButtonPressed.Pre event) {
        if (!(event.getScreen() instanceof InventoryScreen)) return;
        InventoryScreen inv = (InventoryScreen) event.getScreen();
        double mx = event.getMouseX();
        double my = event.getMouseY();
        int btn = event.getButton();
        List<CategoryDefinition> cats = ClientVaultCache.getVisibleCategories();
        CategoryDefinition sel = resolveSelectedCategory();
        LayoutCalculator.ComputedLayout layout = computeLayout(inv);
        ensureSearchBox(layout);

        if (contextMenuOpen && layout.contextMenuVisible) {
            ownedMouseButton = btn;
            if (btn == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                int ox = InventoryCollectionsClientConfig.getEntryOffsetX();
                int oy = InventoryCollectionsClientConfig.getEntryOffsetY();
                boolean locked = InventoryCollectionsClientConfig.isLocked();
                ExpandDirection dir = InventoryCollectionsClientConfig.getExpandDirection();
                if (layout.menuLockRect.contains(mx, my)) {
                    InventoryCollectionsClientConfig.saveLayout(ox, oy, !locked, dir);
                } else if (layout.menuDirRect.contains(mx, my)) {
                    InventoryCollectionsClientConfig.saveLayout(ox, oy, locked, dir.next());
                } else if (layout.menuResetRect.contains(mx, my)) {
                    InventoryCollectionsClientConfig.saveLayout(
                            LayoutCalculator.DEFAULT_OFFSET_X, LayoutCalculator.DEFAULT_OFFSET_Y, false, ExpandDirection.LEFT);
                }
            }
            contextMenuOpen = false;
            event.setCanceled(true);
            return;
        }

        if (btn == GLFW.GLFW_MOUSE_BUTTON_MIDDLE && layout.isMouseOverAnyUi(mx, my)) {
            ownedMouseButton = btn;
            event.setCanceled(true);
            return;
        }

        if (layout.entryRect.contains(mx, my)) {
            if (btn == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                ownedMouseButton = btn;
                if (inv.m_6262_().m_142621_().m_41619_()) {
                    entryDragCandidate = true;
                    entryDragging = false;
                    dragStartMouseX = mx;
                    dragStartMouseY = my;
                    dragStartOffsetX = InventoryCollectionsClientConfig.getEntryOffsetX();
                    dragStartOffsetY = InventoryCollectionsClientConfig.getEntryOffsetY();
                    liveOffsetX = dragStartOffsetX;
                    liveOffsetY = dragStartOffsetY;
                }
                event.setCanceled(true);
                return;
            }
            if (btn == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                ownedMouseButton = btn;
                if (inv.m_6262_().m_142621_().m_41619_()) contextMenuOpen = !contextMenuOpen;
                event.setCanceled(true);
                return;
            }
        }

        if (categoriesExpanded) {
            if (btn == GLFW.GLFW_MOUSE_BUTTON_LEFT && layout.railScrollable) {
                if (layout.railScrollUpRect.contains(mx, my)) {
                    railScrollOffset = Math.max(0, railScrollOffset - 1);
                    ownedMouseButton = btn;
                    event.setCanceled(true);
                    return;
                }
                if (layout.railScrollDownRect.contains(mx, my)) {
                    railScrollOffset = Math.min(layout.maxRailScroll, railScrollOffset + 1);
                    ownedMouseButton = btn;
                    event.setCanceled(true);
                    return;
                }
            }
            if (btn == GLFW.GLFW_MOUSE_BUTTON_LEFT && layout.addCategoryRect.contains(mx, my)) {
                ownedMouseButton = btn;
                if (inv.m_6262_().m_142621_().m_41619_() && !Screen.m_96638_()) {
                    Minecraft.m_91087_().m_91152_(new CategoryEditorScreen(inv, null, true));
                }
                event.setCanceled(true);
                return;
            }
            for (int i = 0; i < layout.categoryRects.size(); i++) {
                int catIdx = layout.railScrollOffset + i;
                if (catIdx >= cats.size()) break;
                if (layout.categoryRects.get(i).contains(mx, my)) {
                    CategoryDefinition clicked = cats.get(catIdx);
                    if (btn == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                        ownedMouseButton = btn;
                        if (inv.m_6262_().m_142621_().m_41619_() && !Screen.m_96638_()
                                && !clicked.isRecoveryView() && ClientVaultCache.isAllowCustomCategories()) {
                            Minecraft.m_91087_().m_91152_(new CategoryEditorScreen(inv, clicked, false));
                        }
                        event.setCanceled(true);
                        return;
                    }
                    if (btn == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                        selectedCategoryId = (sel != null && sel.id.equals(clicked.id)) ? null : clicked.id;
                        scrollRow = 0;
                        SWEEP_WITHDRAW.cancel();
                        if (selectedCategoryId == null && searchBox != null) searchBox.m_93692_(false);
                        ownedMouseButton = btn;
                        event.setCanceled(true);
                        return;
                    }
                }
            }
        }

        if (layout.panelVisible && sel != null) {
            if (btn == GLFW.GLFW_MOUSE_BUTTON_LEFT && layout.editCategoryRect.contains(mx, my)) {
                ownedMouseButton = btn;
                if (!sel.isRecoveryView() && ClientVaultCache.isAllowCustomCategories()) {
                    Minecraft.m_91087_().m_91152_(new CategoryEditorScreen(inv, sel, false));
                }
                event.setCanceled(true);
                return;
            }
            if (layout.searchRect.contains(mx, my)) {
                SWEEP_WITHDRAW.cancel();
                searchBox.m_93692_(true);
                if (btn == GLFW.GLFW_MOUSE_BUTTON_RIGHT) searchBox.m_94144_("");
                else searchBox.m_6375_(mx, my, btn);
                ownedMouseButton = btn;
                event.setCanceled(true);
                return;
            } else {
                searchBox.m_93692_(false);
            }

            if (btn == GLFW.GLFW_MOUSE_BUTTON_LEFT && layout.closeRect.contains(mx, my)) {
                selectedCategoryId = null;
                SWEEP_WITHDRAW.cancel();
                ownedMouseButton = btn;
                event.setCanceled(true);
                return;
            }
            if (btn == GLFW.GLFW_MOUSE_BUTTON_LEFT && layout.ownedToggleRect.contains(mx, my)) {
                ownedOnly = !ownedOnly;
                scrollRow = 0;
                SWEEP_WITHDRAW.cancel();
                ownedMouseButton = btn;
                event.setCanceled(true);
                return;
            }
            if (btn == GLFW.GLFW_MOUSE_BUTTON_LEFT && layout.scrollbarRect.contains(mx, my)) {
                draggingScrollbar = true;
                ownedMouseButton = btn;
                updateScrollFromMouse(my, layout, sel);
                event.setCanceled(true);
                return;
            }

            if (layout.gridRect.contains(mx, my) && (btn == GLFW.GLFW_MOUSE_BUTTON_LEFT || btn == GLFW.GLFW_MOUSE_BUTTON_RIGHT)) {
                int containerId = inv.m_6262_().f_38840_;
                ItemStack carried = inv.m_6262_().m_142621_();
                boolean rightClick = (btn == GLFW.GLFW_MOUSE_BUTTON_RIGHT);
                boolean shift = Screen.m_96638_();

                GridHit hit = findGridEntryAt(layout, sel, mx, my);
                ClientVaultCache.DisplayEntry clickedEntry = hit == null ? null : hit.entry;

                if (!carried.m_41619_()) {
                    VaultNetwork.sendToServer(new C2SVaultActionPacket(
                            VaultActionHandler.Action.DEPOSIT_CARRIED.code, containerId, sel.id, "", -1, rightClick));
                } else if (clickedEntry != null && clickedEntry.isOwned()) {
                    if ("quiver".equals(sel.id) && Screen.m_96637_()) {
                        // Ctrl + L-Click pins to priority #1; Ctrl + R-Click unpins.
                        VaultNetwork.sendToServer(C2SConfigMutationPacket.setQuiverPriority(
                                clickedEntry.key.variantId(), rightClick ? 0 : 1));
                    } else {
                        int maxStack = Math.max(1, clickedEntry.stack.m_41741_());
                        if (shift && !rightClick) {
                            // P1: Start Shift+Left-Drag quick withdraw tracked by stable variantId.
                            SWEEP_WITHDRAW.begin(hit.localSlot, scrollRow, clickedEntry.key.variantId());
                            lastDragX = mx;
                            lastDragY = my;
                            VaultNetwork.sendToServer(new C2SVaultActionPacket(
                                    VaultActionHandler.Action.QUICK_WITHDRAW_TO_INV.code, containerId, sel.id, clickedEntry.key.variantId(), -1, false));
                        } else if (shift) {
                            VaultNetwork.sendToServer(new C2SVaultActionPacket(
                                    VaultActionHandler.Action.QUICK_WITHDRAW_TO_INV.code, containerId, sel.id, clickedEntry.key.variantId(), -1, true));
                        } else if (rightClick && VaultLedger.shouldHalfWithdrawToInventory(clickedEntry.count, maxStack)) {
                            VaultNetwork.sendToServer(new C2SVaultActionPacket(
                                    VaultActionHandler.Action.QUICK_WITHDRAW_TO_INV.code, containerId, sel.id, clickedEntry.key.variantId(), -1, true));
                        } else {
                            VaultNetwork.sendToServer(new C2SVaultActionPacket(
                                    VaultActionHandler.Action.WITHDRAW_TO_CARRIED.code, containerId, sel.id, clickedEntry.key.variantId(), -1, rightClick));
                        }
                    }
                }
                ownedMouseButton = btn;
                event.setCanceled(true);
                return;
            }

            if (layout.isMouseOverPanel(mx, my)) {
                ownedMouseButton = btn;
                event.setCanceled(true);
                return;
            }

            if (!sel.isRecoveryView() && btn == GLFW.GLFW_MOUSE_BUTTON_LEFT && Screen.m_96638_() && inv.m_6262_().m_142621_().m_41619_()) {
                Slot hit = findMainInventorySlotAt(inv, mx, my);
                if (hit != null && hit.m_6657_() && CollectionCatalog.matchesCategory(hit.m_7993_(), sel)) {
                    shiftDraggingInventory = true;
                    ownedMouseButton = btn;
                    sweptSlots.clear();
                    lastDragX = mx;
                    lastDragY = my;
                    trySweepDepositSlot(inv, sel, hit);
                    event.setCanceled(true);
                    return;
                }
            }
        }
    }

    private static void onMouseDragged(ScreenEvent.MouseDragged.Pre event) {
        if (!(event.getScreen() instanceof InventoryScreen)) return;
        InventoryScreen inv = (InventoryScreen) event.getScreen();
        int btn = event.getMouseButton();
        double mx = event.getMouseX();
        double my = event.getMouseY();

        if (entryDragCandidate || entryDragging) {
            boolean canDrag = btn == GLFW.GLFW_MOUSE_BUTTON_LEFT
                    && inv.m_6262_().m_142621_().m_41619_()
                    && !Screen.m_96638_()
                    && !InventoryCollectionsClientConfig.isLocked();
            if (!canDrag) {
                if (entryDragging) { entryDragging = false; entryDragCandidate = false; }
                if (ownedMouseButton == btn) event.setCanceled(true);
                return;
            }
            if (!entryDragging && LayoutCalculator.exceedsDragThreshold(dragStartMouseX, dragStartMouseY, mx, my)) {
                entryDragging = true;
            }
            if (entryDragging) {
                int rawOx = dragStartOffsetX + (int) Math.round(mx - dragStartMouseX);
                int rawOy = dragStartOffsetY + (int) Math.round(my - dragStartMouseY);
                int[] clamped = LayoutCalculator.clampEntryOffset(
                        inv.f_96543_, inv.f_96544_,
                        inv.getGuiLeft(), inv.getGuiTop(), inv.getXSize(), inv.getYSize(),
                        isRecipeBookOpen(inv), rawOx, rawOy
                );
                liveOffsetX = clamped[0];
                liveOffsetY = clamped[1];
            }
            event.setCanceled(true);
            return;
        }

        if (draggingScrollbar) {
            CategoryDefinition sel = resolveSelectedCategory();
            LayoutCalculator.ComputedLayout layout = computeLayout(inv);
            if (layout.panelVisible && sel != null) {
                updateScrollFromMouse(my, layout, sel);
                event.setCanceled(true);
            } else {
                draggingScrollbar = false;
            }
            return;
        }

        if (SWEEP_WITHDRAW.isActive()) {
            CategoryDefinition sel = resolveSelectedCategory();
            LayoutCalculator.ComputedLayout layout = computeLayout(inv);
            if (btn != GLFW.GLFW_MOUSE_BUTTON_LEFT
                    || !Screen.m_96638_()
                    || !inv.m_6262_().m_142621_().m_41619_()
                    || sel == null
                    || !layout.panelVisible) {
                SWEEP_WITHDRAW.cancel();
                if (ownedMouseButton == btn) event.setCanceled(true);
                return;
            }
            double dx = mx - lastDragX;
            double dy = my - lastDragY;
            int steps = Math.max(1, (int) Math.ceil(Math.sqrt(dx * dx + dy * dy) / 4.0));
            int containerId = inv.m_6262_().f_38840_;
            for (int i = 0; i <= steps; i++) {
                double t = i / (double) steps;
                GridHit hit = findGridEntryAt(layout, sel, lastDragX + dx * t, lastDragY + dy * t);
                if (hit != null && hit.entry != null && hit.entry.isOwned()) {
                    String vid = hit.entry.key.variantId();
                    if (SWEEP_WITHDRAW.tryAdvance(hit.localSlot, scrollRow, vid)) {
                        VaultNetwork.sendToServer(new C2SVaultActionPacket(
                                VaultActionHandler.Action.QUICK_WITHDRAW_TO_INV.code, containerId, sel.id, vid, -1, false));
                    }
                }
            }
            lastDragX = mx;
            lastDragY = my;
            event.setCanceled(true);
            return;
        }

        if (shiftDraggingInventory) {
            CategoryDefinition sel = resolveSelectedCategory();
            if (btn != GLFW.GLFW_MOUSE_BUTTON_LEFT || !Screen.m_96638_() || sel == null) {
                shiftDraggingInventory = false;
                sweptSlots.clear();
                return;
            }
            double dx = mx - lastDragX;
            double dy = my - lastDragY;
            int steps = Math.max(1, (int) Math.ceil(Math.sqrt(dx * dx + dy * dy) / 4.0));
            for (int i = 0; i <= steps; i++) {
                double t = i / (double) steps;
                Slot hit = findMainInventorySlotAt(inv, lastDragX + dx * t, lastDragY + dy * t);
                if (hit != null) trySweepDepositSlot(inv, sel, hit);
            }
            lastDragX = mx;
            lastDragY = my;
            event.setCanceled(true);
            return;
        }

        if (ownedMouseButton != -1 && ownedMouseButton == btn) event.setCanceled(true);
    }

    private static void onMouseReleased(ScreenEvent.MouseButtonReleased.Pre event) {
        if (!(event.getScreen() instanceof InventoryScreen)) {
            ownedMouseButton = -1;
            draggingScrollbar = false;
            shiftDraggingInventory = false;
            SWEEP_WITHDRAW.cancel();
            sweptSlots.clear();
            entryDragCandidate = false;
            entryDragging = false;
            contextMenuOpen = false;
            return;
        }
        InventoryScreen inv = (InventoryScreen) event.getScreen();
        int btn = event.getButton();
        double mx = event.getMouseX();
        double my = event.getMouseY();
        LayoutCalculator.ComputedLayout layout = computeLayout(inv);

        if ((entryDragging || entryDragCandidate) && btn == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (entryDragging) {
                InventoryCollectionsClientConfig.saveLayout(
                        liveOffsetX, liveOffsetY,
                        InventoryCollectionsClientConfig.isLocked(),
                        InventoryCollectionsClientConfig.getExpandDirection()
                );
            } else if (inv.m_6262_().m_142621_().m_41619_()) {
                categoriesExpanded = !categoriesExpanded;
                if (!categoriesExpanded) {
                    selectedCategoryId = null;
                    if (searchBox != null) searchBox.m_93692_(false);
                }
            }
            entryDragging = false;
            entryDragCandidate = false;
            if (ownedMouseButton == btn) ownedMouseButton = -1;
            event.setCanceled(true);
            return;
        }

        boolean ours = (ownedMouseButton != -1 && ownedMouseButton == btn)
                || draggingScrollbar || shiftDraggingInventory || SWEEP_WITHDRAW.isActive() || layout.isMouseOverAnyUi(mx, my);
        if (ours) {
            if (ownedMouseButton == btn) ownedMouseButton = -1;
            draggingScrollbar = false;
            shiftDraggingInventory = false;
            SWEEP_WITHDRAW.cancel();
            sweptSlots.clear();
            event.setCanceled(true);
        }
    }

    private static void updateScrollFromMouse(double my, LayoutCalculator.ComputedLayout layout, CategoryDefinition sel) {
        int max = maxScrollRow(getEntries(sel).size(), layout.columns, layout.visibleRows);
        if (max <= 0 || layout.scrollbarRect.h <= 0) { scrollRow = 0; return; }
        double ratio = Math.max(0.0, Math.min(1.0, (my - layout.scrollbarRect.y) / (double) layout.scrollbarRect.h));
        scrollRow = (int) Math.round(ratio * max);
    }

    private static void onMouseScrolled(ScreenEvent.MouseScrolled.Pre event) {
        if (!(event.getScreen() instanceof InventoryScreen)) return;
        InventoryScreen inv = (InventoryScreen) event.getScreen();
        LayoutCalculator.ComputedLayout layout = computeLayout(inv);
        double mx = event.getMouseX();
        double my = event.getMouseY();
        int delta = event.getScrollDelta() > 0 ? -1 : 1;

        if (categoriesExpanded && layout.railScrollable && layout.isMouseOverRail(mx, my)) {
            railScrollOffset = Math.max(0, Math.min(layout.maxRailScroll, railScrollOffset + delta));
            event.setCanceled(true);
            return;
        }
        if (SWEEP_WITHDRAW.isActive()) {
            SWEEP_WITHDRAW.cancel();
        }
        CategoryDefinition sel = resolveSelectedCategory();
        if (sel == null || !layout.isMouseOverPanel(mx, my)) return;
        int max = maxScrollRow(getEntries(sel).size(), layout.columns, layout.visibleRows);
        if (max > 0) scrollRow = Math.max(0, Math.min(max, scrollRow + delta));
        event.setCanceled(true);
    }

    private static void onKeyPressed(ScreenEvent.KeyPressed.Pre event) {
        if (!(event.getScreen() instanceof InventoryScreen)) return;
        int key = event.getKeyCode();
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (entryDragging) { entryDragging = false; entryDragCandidate = false; event.setCanceled(true); return; }
            if (contextMenuOpen) { contextMenuOpen = false; event.setCanceled(true); return; }
        }
        if (searchBox == null || !searchBox.m_93696_()) return;
        if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            searchBox.m_93692_(false);
            event.setCanceled(true);
            return;
        }
        searchBox.m_7933_(key, event.getScanCode(), event.getModifiers());
        event.setCanceled(true);
    }

    private static void onCharTyped(ScreenEvent.CharacterTyped.Pre event) {
        if (!(event.getScreen() instanceof InventoryScreen)) return;
        if (searchBox == null || !searchBox.m_93696_()) return;
        searchBox.m_5534_(event.getCodePoint(), event.getModifiers());
        event.setCanceled(true);
    }

    private static void drawSlotButton(GuiGraphics gfx, LayoutCalculator.Rect r, boolean active, boolean hovered) {
        int border = active ? 0xFF8CC4FF : (hovered ? 0xFF9EA3B5 : 0xFF565866);
        int bg = active ? 0xFF2D3E55 : (hovered ? 0xFF393C49 : 0xFF242630);
        gfx.m_280509_(r.x, r.y, r.x + r.w, r.y + r.h, bg);
        drawBorder(gfx, r, border);
    }

    private static void drawBorder(GuiGraphics gfx, LayoutCalculator.Rect r, int color) {
        gfx.m_280509_(r.x, r.y, r.x + r.w, r.y + 1, color);
        gfx.m_280509_(r.x, r.y + r.h - 1, r.x + r.w, r.y + r.h, color);
        gfx.m_280509_(r.x, r.y, r.x + 1, r.y + r.h, color);
        gfx.m_280509_(r.x + r.w - 1, r.y, r.x + r.w, r.y + r.h, color);
    }
}
