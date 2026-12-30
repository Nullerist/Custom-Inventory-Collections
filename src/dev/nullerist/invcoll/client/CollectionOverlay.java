package dev.nullerist.invcoll.client;

import dev.nullerist.invcoll.C2SConfigMutationPacket;
import dev.nullerist.invcoll.C2SVaultActionPacket;
import dev.nullerist.invcoll.CollectionCatalog;
import dev.nullerist.invcoll.InventoryCollectionsClientConfig;
import dev.nullerist.invcoll.VaultActionHandler;
import dev.nullerist.invcoll.VaultNetwork;
import dev.nullerist.invcoll.core.CategoryDefinition;
import dev.nullerist.invcoll.core.ContainerSlotPolicy;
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
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeUpdateListener;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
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
 * Pure Forge ScreenEvent overlay for Custom Inventory Collections 1.0.1.
 * - ZERO Mixins, zero hard dependencies on JEI / Curios / MouseTweaks / IPN / Sophisticated Backpacks.
 * - Supports vanilla {@code InventoryScreen} AND eligible {@link AbstractContainerScreen}s
 *   (Chest, Ender Chest, Crafting Table, Furnace, and compatible mod GUIs with >= 27 verified
 *   unique active player main-backpack slots). Excludes Creative & Curios screens cleanly.
 * - Unified anchor: expanded panel follows the draggable rail live with dynamic edge flipping.
 * - Unified 12px header toolbar: Edit, dynamically fitted All/Owned toggle, Close all aligned.
 * - Global One-Click Deposit button on the rail (default: main backpack; Shift+Click: includes hotbar).
 * - Uses localized arrow names & default-OFF actionbar notification toggle for quiver priority changes.
 */
public final class CollectionOverlay {
    private static final ResourceLocation ENTRY_ICON_TEX =
            new ResourceLocation("inventorycollections", "textures/gui/collection_entry.png");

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

    private static AbstractContainerScreen<?> asEligibleScreen(Screen screen) {
        if (!(screen instanceof AbstractContainerScreen<?>)) return null;
        AbstractContainerScreen<?> acs = (AbstractContainerScreen<?>) screen;
        Player player = Minecraft.m_91087_().f_91074_;
        if (player == null || acs.m_6262_() == null) return null;
        int playerMainSlots = VaultActionHandler.countPlayerMainSlots(acs.m_6262_(), player);
        Class<?> cls = acs.getClass();
        boolean eligible = ContainerSlotPolicy.isScreenClassEligible(
                cls.getSimpleName(),
                cls.getName(),
                playerMainSlots,
                InventoryCollectionsClientConfig.isShowInContainerScreens()
        );
        return eligible ? acs : null;
    }

    private static boolean isRecipeBookOpen(AbstractContainerScreen<?> acs) {
        if (acs instanceof RecipeUpdateListener) {
            RecipeUpdateListener rul = (RecipeUpdateListener) acs;
            return rul.m_5564_() != null && rul.m_5564_().m_100385_();
        }
        return false;
    }

    private static CategoryDefinition resolveSelectedCategory() {
        if (selectedCategoryId == null) return null;
        CategoryDefinition found = ClientVaultCache.findVisibleCategory(selectedCategoryId);
        if (found == null) selectedCategoryId = null;
        return found;
    }

    private static LayoutCalculator.ComputedLayout computeLayout(AbstractContainerScreen<?> acs) {
        List<CategoryDefinition> cats = ClientVaultCache.getVisibleCategories();
        CategoryDefinition sel = resolveSelectedCategory();
        int ox = entryDragging ? liveOffsetX : InventoryCollectionsClientConfig.getEntryOffsetX();
        int oy = entryDragging ? liveOffsetY : InventoryCollectionsClientConfig.getEntryOffsetY();
        boolean showAdd = ClientVaultCache.isAllowCustomCategories();
        boolean showEdit = sel != null && !sel.isRecoveryView() && ClientVaultCache.isAllowCustomCategories();
        Font font = Minecraft.m_91087_().f_91062_;
        int ownedLabelW = font == null ? 0 : Math.max(
                font.m_92895_(Component.m_237115_("gui.inventorycollections.toggle.owned").getString()),
                font.m_92895_(Component.m_237115_("gui.inventorycollections.toggle.all").getString())
        );
        LayoutCalculator.ComputedLayout layout = LayoutCalculator.compute(
                acs.f_96543_, acs.f_96544_,
                acs.getGuiLeft(), acs.getGuiTop(), acs.getXSize(), acs.getYSize(),
                isRecipeBookOpen(acs), cats.size(), categoriesExpanded, sel != null,
                ox, oy, InventoryCollectionsClientConfig.getExpandDirection(), contextMenuOpen,
                railScrollOffset, showAdd, showEdit, true, ownedLabelW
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

    /**
     * Strictly resolves ONLY player-owned storage slots (hotbar 0..8 + main backpack 9..35).
     * NEVER matches chest/furnace/crafting/result/armor/offhand slots!
     */
    private static Slot findPlayerStorageSlotAt(AbstractContainerScreen<?> acs, double mx, double my) {
        Player player = Minecraft.m_91087_().f_91074_;
        if (player == null) return null;
        int gl = acs.getGuiLeft();
        int gt = acs.getGuiTop();
        for (Slot slot : acs.m_6262_().f_38839_) {
            if (slot == null || slot.f_40218_ != player.m_150109_()) continue;
            if (!slot.m_6659_()) continue;
            if (!ContainerSlotPolicy.isPlayerStorageIndex(slot.getSlotIndex())) continue;
            int sx = gl + slot.f_40220_;
            int sy = gt + slot.f_40221_;
            if (mx >= sx - 1 && mx < sx + 17 && my >= sy - 1 && my < sy + 17) return slot;
        }
        return null;
    }

    private static void trySweepDepositSlot(AbstractContainerScreen<?> acs, CategoryDefinition sel, Slot slot) {
        Player player = Minecraft.m_91087_().f_91074_;
        if (player == null || slot == null || sel == null || sel.isRecoveryView()) return;
        if (slot.f_40218_ != player.m_150109_() || !ContainerSlotPolicy.isPlayerStorageIndex(slot.getSlotIndex())) return;
        int menuIdx = slot.f_40219_;
        if (sweptSlots.contains(menuIdx)) return;
        if (!slot.m_6657_()) return;
        if (!CollectionCatalog.matchesCategory(slot.m_7993_(), sel)) return;
        sweptSlots.add(menuIdx);
        VaultNetwork.sendToServer(new C2SVaultActionPacket(
                VaultActionHandler.Action.QUICK_DEPOSIT_SLOT.code,
                acs.m_6262_().f_38840_, sel.id, "", menuIdx, false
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
        AbstractContainerScreen<?> acs = asEligibleScreen(event.getScreen());
        if (acs == null) return;
        ensureSearchBox(computeLayout(acs));
        ClientVaultCache.requestInitialSync(System.currentTimeMillis());
    }

    private static void onScreenClosing(ScreenEvent.Closing event) {
        resetInputState();
    }

    private static void onRenderPost(ScreenEvent.Render.Post event) {
        AbstractContainerScreen<?> acs = asEligibleScreen(event.getScreen());
        if (acs == null) return;
        ClientVaultCache.tickPendingResync(System.currentTimeMillis());
        if (SWEEP_WITHDRAW.isActive() && (!Screen.m_96638_() || !acs.m_6262_().m_142621_().m_41619_())) {
            SWEEP_WITHDRAW.cancel();
        }
        GuiGraphics gfx = event.getGuiGraphics();
        Font font = Minecraft.m_91087_().f_91062_;
        int mx = event.getMouseX();
        int my = event.getMouseY();
        float pt = event.getPartialTick();

        List<CategoryDefinition> cats = ClientVaultCache.getVisibleCategories();
        CategoryDefinition sel = resolveSelectedCategory();
        LayoutCalculator.ComputedLayout layout = computeLayout(acs);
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

        // Scrollable category rail + global One-Click Deposit + always-reachable '+' button
        if (categoriesExpanded) {
            if (layout.depositAllRect.w > 0) {
                boolean hovDep = !entryDragging && layout.depositAllRect.contains(mx, my);
                boolean shiftHeld = Screen.m_96638_();
                drawSlotButton(gfx, layout.depositAllRect, shiftHeld && hovDep, hovDep);
                drawDepositAllIcon(gfx, layout.depositAllRect, hovDep ? (shiftHeld ? 0xFFFFD466 : 0xFF9DF0B5) : 0xFFD8E4F8);
            }
            if (layout.railScrollable) {
                drawMiniArrow(gfx, font, layout.railScrollUpRect, "▲", layout.railScrollOffset > 0, !entryDragging && layout.railScrollUpRect.contains(mx, my));
                drawMiniArrow(gfx, font, layout.railScrollDownRect, "▼", layout.railScrollOffset < layout.maxRailScroll, !entryDragging && layout.railScrollDownRect.contains(mx, my));
            }
            for (int i = 0; i < layout.categoryRects.size(); i++) {
                int catIdx = layout.railScrollOffset + i;
                if (catIdx >= cats.size()) break;
                CategoryDefinition c = cats.get(catIdx);
                LayoutCalculator.Rect r = layout.categoryRects.get(i);
                boolean active = sel != null && sel.id.equals(c.id);
                drawSlotButton(gfx, r, active, !entryDragging && r.contains(mx, my));
                gfx.m_280203_(CollectionCatalog.resolveCategoryIcon(c), r.x + 1, r.y + 1);
            }
            if (layout.addCategoryRect.w > 0) {
                boolean hovAdd = !entryDragging && layout.addCategoryRect.contains(mx, my);
                drawSlotButton(gfx, layout.addCategoryRect, false, hovAdd);
                drawCenteredText(gfx, font, layout.addCategoryRect, "+", hovAdd ? 0xFF9DF0B5 : 0xFFE8E8F0);
            }
        }

        // Collection panel (unified anchor follows rail live; unified 12px header toolbar)
        if (layout.panelVisible && sel != null) {
            LayoutCalculator.Rect pr = layout.panelRect;
            gfx.m_280509_(pr.x, pr.y, pr.x + pr.w, pr.y + pr.h, 0xF0222228);
            drawBorder(gfx, pr, sel.isRecoveryView() ? 0xFFD69A4C : 0xFF6B6E7A);

            int titleLimitX = layout.editCategoryRect.w > 0 ? layout.editCategoryRect.x : layout.ownedToggleRect.x;
            int maxTitleW = titleLimitX - pr.x - LayoutCalculator.PAD - 2;
            if (maxTitleW >= 8) {
                String title = CollectionCatalog.resolveCategoryTitle(sel).getString();
                if (font.m_92895_(title) > maxTitleW) {
                    title = font.m_92834_(title, Math.max(4, maxTitleW - 6)) + "..";
                }
                int titleY = layout.closeRect.y + (layout.closeRect.h - 8) / 2;
                gfx.m_280488_(font, title, pr.x + LayoutCalculator.PAD, titleY, sel.isRecoveryView() ? 0xFFFFD488 : 0xFFE8E8F0);
            }

            if (layout.editCategoryRect.w > 0) {
                boolean hovEdit = !entryDragging && layout.editCategoryRect.contains(mx, my);
                drawHeaderButton(gfx, font, layout.editCategoryRect, "✎", false, hovEdit, 0xFFE8E8F0);
            }

            boolean hovOwned = !entryDragging && layout.ownedToggleRect.contains(mx, my);
            String ownLbl = Component.m_237115_(ownedOnly ? "gui.inventorycollections.toggle.owned" : "gui.inventorycollections.toggle.all").getString();
            int availOwnW = layout.ownedToggleRect.w - 2;
            if (font.m_92895_(ownLbl) > availOwnW) {
                if (ownLbl.length() > 3 && font.m_92895_(ownLbl.substring(0, 3)) <= availOwnW) {
                    ownLbl = ownLbl.substring(0, 3);
                } else {
                    ownLbl = ownLbl.substring(0, 1);
                }
            }
            drawHeaderButton(gfx, font, layout.ownedToggleRect, ownLbl, ownedOnly, hovOwned, 0xFFFFFFFF);

            boolean hovClose = !entryDragging && layout.closeRect.contains(mx, my);
            drawHeaderButton(gfx, font, layout.closeRect, "×", false, hovClose, hovClose ? 0xFFFFC0C0 : 0xFFE8E8F0, hovClose ? 0xFFAA3B3B : 0xFF3A3C48);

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
                boolean hovered = !entryDragging && sr.contains(mx, my);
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
                if (layout.depositAllRect.contains(mx, my)) {
                    List<Component> tip = new ArrayList<>();
                    tip.add(Component.m_237115_("gui.inventorycollections.deposit_all.title"));
                    tip.add(Component.m_237115_("gui.inventorycollections.deposit_all.hint_default"));
                    tip.add(Component.m_237115_("gui.inventorycollections.deposit_all.hint_shift"));
                    gfx.m_280677_(font, tip, Optional.empty(), mx, my);
                } else if (layout.addCategoryRect.contains(mx, my)) {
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
                                                CollectionCatalog.formatStackDisplayName(ps, pref.key().itemId()),
                                                CountFormatter.formatExact(pref.count())));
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

    private static void drawDepositAllIcon(GuiGraphics gfx, LayoutCalculator.Rect r, int color) {
        int cx = r.x + r.w / 2;
        // Clean original procedural inbox / down-arrow glyph (centered inside 18x18)
        gfx.m_280509_(cx - 1, r.y + 3, cx + 1, r.y + 10, color);
        gfx.m_280509_(cx - 3, r.y + 8, cx + 3, r.y + 10, color);
        gfx.m_280509_(cx - 2, r.y + 10, cx + 2, r.y + 11, color);
        gfx.m_280509_(cx - 1, r.y + 11, cx + 1, r.y + 12, color);
        // Tray base
        gfx.m_280509_(r.x + 4, r.y + 13, r.x + 14, r.y + 15, color);
        gfx.m_280509_(r.x + 4, r.y + 11, r.x + 6, r.y + 14, color);
        gfx.m_280509_(r.x + 12, r.y + 11, r.x + 14, r.y + 14, color);
    }

    private static void drawHeaderButton(GuiGraphics gfx, Font font, LayoutCalculator.Rect r, String label, boolean active, boolean hovered, int fg) {
        int bg = active ? 0xFF3E6E4A : (hovered ? 0xFF45516A : 0xFF32343F);
        drawHeaderButton(gfx, font, r, label, active, hovered, fg, bg);
    }

    private static void drawHeaderButton(GuiGraphics gfx, Font font, LayoutCalculator.Rect r, String label, boolean active, boolean hovered, int fg, int bg) {
        gfx.m_280509_(r.x, r.y, r.x + r.w, r.y + r.h, bg);
        drawBorder(gfx, r, active ? 0xFF6CCF83 : (hovered ? 0xFF8CC4FF : 0xFF5A5D6A));
        drawCenteredText(gfx, font, r, label, fg);
    }

    private static void drawCenteredText(GuiGraphics gfx, Font font, LayoutCalculator.Rect r, String label, int color) {
        int tw = font.m_92895_(label);
        int tx = r.x + (r.w - tw) / 2;
        int ty = r.y + (r.h - 8) / 2;
        gfx.m_280488_(font, label, tx, ty, color);
    }

    private static void drawMiniArrow(GuiGraphics gfx, Font font, LayoutCalculator.Rect r, String sym, boolean enabled, boolean hovered) {
        gfx.m_280509_(r.x, r.y, r.x + r.w, r.y + r.h, hovered && enabled ? 0xFF394154 : 0xFF222530);
        drawBorder(gfx, r, enabled ? 0xFF5A6275 : 0xFF363945);
        drawCenteredText(gfx, font, r, sym, enabled ? 0xFFDDE4F2 : 0xFF5B6070);
    }

    private static void drawMenuRow(GuiGraphics gfx, Font font, LayoutCalculator.Rect r, String label, boolean hovered, int color) {
        if (hovered) gfx.m_280509_(r.x, r.y, r.x + r.w, r.y + r.h, 0xFF31445E);
        String text = label;
        int maxW = Math.max(8, r.w - 6);
        if (font.m_92895_(text) > maxW) text = font.m_92834_(text, maxW - 6) + "...";
        gfx.m_280488_(font, text, r.x + 3, r.y + (r.h - 8) / 2, color);
    }

    private static void onMousePressed(ScreenEvent.MouseButtonPressed.Pre event) {
        AbstractContainerScreen<?> acs = asEligibleScreen(event.getScreen());
        if (acs == null) return;
        double mx = event.getMouseX();
        double my = event.getMouseY();
        int btn = event.getButton();
        List<CategoryDefinition> cats = ClientVaultCache.getVisibleCategories();
        CategoryDefinition sel = resolveSelectedCategory();
        LayoutCalculator.ComputedLayout layout = computeLayout(acs);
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
                if (acs.m_6262_().m_142621_().m_41619_()) {
                    // Initialize drag from clamped live coordinates to prevent any first-pixel jump!
                    int[] clamped = LayoutCalculator.clampEntryOffset(
                            acs.f_96543_, acs.f_96544_,
                            acs.getGuiLeft(), acs.getGuiTop(), acs.getXSize(), acs.getYSize(),
                            isRecipeBookOpen(acs),
                            InventoryCollectionsClientConfig.getEntryOffsetX(),
                            InventoryCollectionsClientConfig.getEntryOffsetY()
                    );
                    entryDragCandidate = true;
                    entryDragging = false;
                    dragStartMouseX = mx;
                    dragStartMouseY = my;
                    dragStartOffsetX = clamped[0];
                    dragStartOffsetY = clamped[1];
                    liveOffsetX = clamped[0];
                    liveOffsetY = clamped[1];
                }
                event.setCanceled(true);
                return;
            }
            if (btn == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                ownedMouseButton = btn;
                if (acs.m_6262_().m_142621_().m_41619_()) contextMenuOpen = !contextMenuOpen;
                event.setCanceled(true);
                return;
            }
        }

        if (categoriesExpanded) {
            if (btn == GLFW.GLFW_MOUSE_BUTTON_LEFT && layout.depositAllRect.contains(mx, my)) {
                ownedMouseButton = btn;
                if (acs.m_6262_().m_142621_().m_41619_()) {
                    VaultNetwork.sendToServer(new C2SVaultActionPacket(
                            VaultActionHandler.Action.DEPOSIT_ALL_MATCHING.code,
                            acs.m_6262_().f_38840_, "", "", -1, Screen.m_96638_()
                    ));
                }
                event.setCanceled(true);
                return;
            }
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
                if (acs.m_6262_().m_142621_().m_41619_() && !Screen.m_96638_()) {
                    Minecraft.m_91087_().m_91152_(new CategoryEditorScreen(acs, null, true));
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
                        if (acs.m_6262_().m_142621_().m_41619_() && !Screen.m_96638_()
                                && !clicked.isRecoveryView() && ClientVaultCache.isAllowCustomCategories()) {
                            Minecraft.m_91087_().m_91152_(new CategoryEditorScreen(acs, clicked, false));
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
                    Minecraft.m_91087_().m_91152_(new CategoryEditorScreen(acs, sel, false));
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
                int containerId = acs.m_6262_().f_38840_;
                ItemStack carried = acs.m_6262_().m_142621_();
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
                        // Default OFF notification toggle avoids chat spam.
                        boolean notify = InventoryCollectionsClientConfig.isShowQuiverPriorityNotifications();
                        VaultNetwork.sendToServer(C2SConfigMutationPacket.setQuiverPriority(
                                clickedEntry.key.variantId(), rightClick ? 0 : 1, notify));
                    } else {
                        int maxStack = Math.max(1, clickedEntry.stack.m_41741_());
                        if (shift && !rightClick) {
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

            if (!sel.isRecoveryView() && btn == GLFW.GLFW_MOUSE_BUTTON_LEFT && Screen.m_96638_() && acs.m_6262_().m_142621_().m_41619_()) {
                Slot hit = findPlayerStorageSlotAt(acs, mx, my);
                if (hit != null && hit.m_6657_() && CollectionCatalog.matchesCategory(hit.m_7993_(), sel)) {
                    shiftDraggingInventory = true;
                    ownedMouseButton = btn;
                    sweptSlots.clear();
                    lastDragX = mx;
                    lastDragY = my;
                    trySweepDepositSlot(acs, sel, hit);
                    event.setCanceled(true);
                    return;
                }
            }
        }
    }

    private static void onMouseDragged(ScreenEvent.MouseDragged.Pre event) {
        AbstractContainerScreen<?> acs = asEligibleScreen(event.getScreen());
        if (acs == null) return;
        int btn = event.getMouseButton();
        double mx = event.getMouseX();
        double my = event.getMouseY();

        if (entryDragCandidate || entryDragging) {
            boolean canDrag = btn == GLFW.GLFW_MOUSE_BUTTON_LEFT
                    && acs.m_6262_().m_142621_().m_41619_()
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
                        acs.f_96543_, acs.f_96544_,
                        acs.getGuiLeft(), acs.getGuiTop(), acs.getXSize(), acs.getYSize(),
                        isRecipeBookOpen(acs), rawOx, rawOy
                );
                liveOffsetX = clamped[0];
                liveOffsetY = clamped[1];
            }
            event.setCanceled(true);
            return;
        }

        if (draggingScrollbar) {
            CategoryDefinition sel = resolveSelectedCategory();
            LayoutCalculator.ComputedLayout layout = computeLayout(acs);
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
            LayoutCalculator.ComputedLayout layout = computeLayout(acs);
            if (btn != GLFW.GLFW_MOUSE_BUTTON_LEFT
                    || !Screen.m_96638_()
                    || !acs.m_6262_().m_142621_().m_41619_()
                    || sel == null
                    || !layout.panelVisible) {
                SWEEP_WITHDRAW.cancel();
                if (ownedMouseButton == btn) event.setCanceled(true);
                return;
            }
            double dx = mx - lastDragX;
            double dy = my - lastDragY;
            int steps = Math.max(1, (int) Math.ceil(Math.sqrt(dx * dx + dy * dy) / 4.0));
            int containerId = acs.m_6262_().f_38840_;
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
                Slot hit = findPlayerStorageSlotAt(acs, lastDragX + dx * t, lastDragY + dy * t);
                if (hit != null) trySweepDepositSlot(acs, sel, hit);
            }
            lastDragX = mx;
            lastDragY = my;
            event.setCanceled(true);
            return;
        }

        if (ownedMouseButton != -1 && ownedMouseButton == btn) event.setCanceled(true);
    }

    private static void onMouseReleased(ScreenEvent.MouseButtonReleased.Pre event) {
        AbstractContainerScreen<?> acs = asEligibleScreen(event.getScreen());
        if (acs == null) {
            resetInputState();
            return;
        }
        int btn = event.getButton();
        double mx = event.getMouseX();
        double my = event.getMouseY();
        LayoutCalculator.ComputedLayout layout = computeLayout(acs);

        if ((entryDragging || entryDragCandidate) && btn == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (entryDragging) {
                InventoryCollectionsClientConfig.saveLayout(
                        liveOffsetX, liveOffsetY,
                        InventoryCollectionsClientConfig.isLocked(),
                        InventoryCollectionsClientConfig.getExpandDirection()
                );
            } else if (acs.m_6262_().m_142621_().m_41619_()) {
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
        AbstractContainerScreen<?> acs = asEligibleScreen(event.getScreen());
        if (acs == null) return;
        LayoutCalculator.ComputedLayout layout = computeLayout(acs);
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
        if (asEligibleScreen(event.getScreen()) == null) return;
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
        if (asEligibleScreen(event.getScreen()) == null) return;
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
