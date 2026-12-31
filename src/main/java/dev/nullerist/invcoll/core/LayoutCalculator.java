package dev.nullerist.invcoll.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pure-Java adaptive layout solver for Custom Inventory Collections 0.3.0-alpha.
 * - Free dragging in empty screen margins with strict non-overlap against vanilla slots.
 * - Scrollable/paginated category rail supporting up to 64 categories with an ALWAYS-reachable '+' create button.
 * - Compact edit button in the panel header next to owned-only toggle & close button.
 * - Expansion direction preference ({@link ExpandDirection#LEFT}, {@link ExpandDirection#RIGHT}, {@link ExpandDirection#AUTO}).
 */
public final class LayoutCalculator {
    public static final int SLOT_SIZE = 18;
    public static final int BTN_SIZE = 18;
    public static final int BTN_GAP = 2;
    public static final int SCROLL_ARROW_H = 9;
    public static final int SCROLLBAR_W = 6;
    public static final int HEADER_H = 38;
    public static final int HEADER_BTN_H = 12;
    public static final int HEADER_BTN_GAP = 2;
    public static final int HEADER_BTN_Y_OFF = 4;
    public static final int PAD = 5;
    public static final int MIN_PANEL_W = PAD * 2 + SLOT_SIZE + 2 + SCROLLBAR_W;

    public static final int DEFAULT_OFFSET_X = 0;
    public static final int DEFAULT_OFFSET_Y = 0;
    public static final int MAX_OFFSET_X = 600;
    public static final int MAX_OFFSET_Y = 400;
    public static final double DRAG_THRESHOLD_PX = 5.0;

    public static final int MENU_W = 108;
    public static final int MENU_ITEM_H = 14;
    public static final int MENU_PAD = 3;
    public static final int RECIPE_BOOK_W = 147;

    public static final class Rect {
        public final int x;
        public final int y;
        public final int w;
        public final int h;

        public Rect(int x, int y, int w, int h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }

        public boolean contains(double px, double py) {
            return w > 0 && h > 0 && px >= x && px < x + w && py >= y && py < y + h;
        }

        public boolean intersects(Rect other) {
            if (w <= 0 || h <= 0 || other.w <= 0 || other.h <= 0) return false;
            return x < other.x + other.w && x + w > other.x && y < other.y + other.h && y + h > other.y;
        }

        @Override
        public String toString() {
            return "[" + x + "," + y + " " + w + "x" + h + "]";
        }
    }

    public static final class ComputedLayout {
        public final Rect entryRect;
        public final List<Rect> categoryRects;
        public final int railScrollOffset;
        public final int maxRailScroll;
        public final boolean railScrollable;
        public final Rect railScrollUpRect;
        public final Rect railScrollDownRect;
        public final Rect addCategoryRect;
        public final Rect depositAllRect;
        public final Rect editCategoryRect;
        public final boolean panelVisible;
        public final boolean panelTooNarrow;
        public final ExpandDirection resolvedDirection;
        public final Rect panelRect;
        public final Rect closeRect;
        public final Rect ownedToggleRect;
        public final Rect searchRect;
        public final Rect gridRect;
        public final Rect scrollbarRect;
        public final int columns;
        public final int visibleRows;
        public final Rect vanillaInventoryRect;
        public final boolean contextMenuVisible;
        public final Rect contextMenuRect;
        public final Rect menuLockRect;
        public final Rect menuDirRect;
        public final Rect menuResetRect;

        public ComputedLayout(
                Rect entryRect,
                List<Rect> categoryRects,
                int railScrollOffset,
                int maxRailScroll,
                boolean railScrollable,
                Rect railScrollUpRect,
                Rect railScrollDownRect,
                Rect addCategoryRect,
                Rect editCategoryRect,
                boolean panelVisible,
                boolean panelTooNarrow,
                ExpandDirection resolvedDirection,
                Rect panelRect,
                Rect closeRect,
                Rect ownedToggleRect,
                Rect searchRect,
                Rect gridRect,
                Rect scrollbarRect,
                int columns,
                int visibleRows,
                Rect vanillaInventoryRect,
                boolean contextMenuVisible,
                Rect contextMenuRect,
                Rect menuLockRect,
                Rect menuDirRect,
                Rect menuResetRect
        ) {
            this(entryRect, categoryRects, railScrollOffset, maxRailScroll, railScrollable,
                    railScrollUpRect, railScrollDownRect, addCategoryRect, new Rect(0, 0, 0, 0), editCategoryRect,
                    panelVisible, panelTooNarrow, resolvedDirection, panelRect, closeRect, ownedToggleRect,
                    searchRect, gridRect, scrollbarRect, columns, visibleRows, vanillaInventoryRect,
                    contextMenuVisible, contextMenuRect, menuLockRect, menuDirRect, menuResetRect);
        }

        public ComputedLayout(
                Rect entryRect,
                List<Rect> categoryRects,
                int railScrollOffset,
                int maxRailScroll,
                boolean railScrollable,
                Rect railScrollUpRect,
                Rect railScrollDownRect,
                Rect addCategoryRect,
                Rect depositAllRect,
                Rect editCategoryRect,
                boolean panelVisible,
                boolean panelTooNarrow,
                ExpandDirection resolvedDirection,
                Rect panelRect,
                Rect closeRect,
                Rect ownedToggleRect,
                Rect searchRect,
                Rect gridRect,
                Rect scrollbarRect,
                int columns,
                int visibleRows,
                Rect vanillaInventoryRect,
                boolean contextMenuVisible,
                Rect contextMenuRect,
                Rect menuLockRect,
                Rect menuDirRect,
                Rect menuResetRect
        ) {
            this.entryRect = entryRect;
            this.categoryRects = Collections.unmodifiableList(categoryRects);
            this.railScrollOffset = railScrollOffset;
            this.maxRailScroll = maxRailScroll;
            this.railScrollable = railScrollable;
            this.railScrollUpRect = railScrollUpRect;
            this.railScrollDownRect = railScrollDownRect;
            this.addCategoryRect = addCategoryRect;
            this.depositAllRect = depositAllRect;
            this.editCategoryRect = editCategoryRect;
            this.panelVisible = panelVisible;
            this.panelTooNarrow = panelTooNarrow;
            this.resolvedDirection = resolvedDirection == null ? ExpandDirection.LEFT : resolvedDirection;
            this.panelRect = panelRect;
            this.closeRect = closeRect;
            this.ownedToggleRect = ownedToggleRect;
            this.searchRect = searchRect;
            this.gridRect = gridRect;
            this.scrollbarRect = scrollbarRect;
            this.columns = columns;
            this.visibleRows = visibleRows;
            this.vanillaInventoryRect = vanillaInventoryRect;
            this.contextMenuVisible = contextMenuVisible;
            this.contextMenuRect = contextMenuRect;
            this.menuLockRect = menuLockRect;
            this.menuDirRect = menuDirRect;
            this.menuResetRect = menuResetRect;
        }

        public int pageCapacity() {
            return Math.max(0, columns * visibleRows);
        }

        public Rect slotRect(int localIndex) {
            if (!panelVisible || columns <= 0 || localIndex < 0 || localIndex >= pageCapacity()) {
                return null;
            }
            int col = localIndex % columns;
            int row = localIndex / columns;
            return new Rect(gridRect.x + col * SLOT_SIZE, gridRect.y + row * SLOT_SIZE, SLOT_SIZE, SLOT_SIZE);
        }

        public boolean isMouseOverPanel(double mx, double my) {
            return panelVisible && panelRect.contains(mx, my);
        }

        public boolean isMouseOverRail(double mx, double my) {
            if (railScrollUpRect.contains(mx, my) || railScrollDownRect.contains(mx, my)) return true;
            if (depositAllRect.contains(mx, my)) return true;
            if (addCategoryRect.contains(mx, my)) return true;
            for (Rect r : categoryRects) {
                if (r.contains(mx, my)) return true;
            }
            return false;
        }

        public boolean isMouseOverContextMenu(double mx, double my) {
            return contextMenuVisible && contextMenuRect.contains(mx, my);
        }

        public boolean isMouseOverAnyUi(double mx, double my) {
            if (isMouseOverContextMenu(mx, my)) return true;
            if (entryRect.contains(mx, my)) return true;
            if (isMouseOverRail(mx, my)) return true;
            return isMouseOverPanel(mx, my);
        }

        public Rect thumbRect(int totalRows, int scrollRow) {
            if (!panelVisible || scrollbarRect.h <= 0 || totalRows <= visibleRows) {
                return new Rect(scrollbarRect.x, scrollbarRect.y, scrollbarRect.w, scrollbarRect.h);
            }
            int maxScroll = totalRows - visibleRows;
            int thumbH = Math.max(12, (int) Math.round(scrollbarRect.h * (visibleRows / (double) totalRows)));
            int travel = Math.max(0, scrollbarRect.h - thumbH);
            int clamped = Math.max(0, Math.min(maxScroll, scrollRow));
            int ty = scrollbarRect.y + (maxScroll == 0 ? 0 : (int) Math.round(travel * (clamped / (double) maxScroll)));
            return new Rect(scrollbarRect.x, ty, scrollbarRect.w, thumbH);
        }
    }

    private LayoutCalculator() {}

    public static boolean exceedsDragThreshold(double startX, double startY, double curX, double curY) {
        return Math.hypot(curX - startX, curY - startY) >= DRAG_THRESHOLD_PX;
    }

    public static int clampConfigOffsetX(int ox) {
        return Math.max(-MAX_OFFSET_X, Math.min(MAX_OFFSET_X, ox));
    }

    public static int clampConfigOffsetY(int oy) {
        return Math.max(-MAX_OFFSET_Y, Math.min(MAX_OFFSET_Y, oy));
    }

    public static int[] clampEntryOffset(
            int screenW,
            int screenH,
            int guiLeft,
            int guiTop,
            int imageW,
            int imageH,
            boolean recipeBookVisible,
            int rawOffsetX,
            int rawOffsetY
    ) {
        int baseX = guiLeft - BTN_SIZE - 4;
        int baseY = guiTop + 6;
        int minX = 2;
        int maxX = Math.max(minX, screenW - BTN_SIZE - 2);
        int minY = 4;
        int maxY = Math.max(minY, screenH - BTN_SIZE - 4);

        int cx = clamp(baseX + clampConfigOffsetX(rawOffsetX), minX, maxX);
        int cy = clamp(baseY + clampConfigOffsetY(rawOffsetY), minY, maxY);

        Rect vanillaRect = new Rect(guiLeft, guiTop, imageW, imageH);
        Rect candidate = new Rect(cx, cy, BTN_SIZE, BTN_SIZE);

        if (candidate.intersects(vanillaRect)) {
            int[][] snapCandidates = {
                { guiLeft - BTN_SIZE - 2, cy },
                { guiLeft + imageW + 2, cy },
                { cx, guiTop - BTN_SIZE - 2 },
                { cx, guiTop + imageH + 2 }
            };
            int bestX = cx;
            int bestY = cy;
            double bestDist = Double.MAX_VALUE;
            for (int[] sc : snapCandidates) {
                int sx = clamp(sc[0], minX, maxX);
                int sy = clamp(sc[1], minY, maxY);
                Rect sr = new Rect(sx, sy, BTN_SIZE, BTN_SIZE);
                if (!sr.intersects(vanillaRect)) {
                    double d = Math.hypot(sx - cx, sy - cy);
                    if (d < bestDist) {
                        bestDist = d;
                        bestX = sx;
                        bestY = sy;
                    }
                }
            }
            cx = bestX;
            cy = bestY;
        }

        return new int[] {
            clampConfigOffsetX(cx - baseX),
            clampConfigOffsetY(cy - baseY)
        };
    }

    public static ComputedLayout compute(
            int screenW, int screenH, int guiLeft, int guiTop, int imageW, int imageH,
            boolean recipeBookVisible, int categoryCount, boolean categoriesExpanded, boolean panelOpen
    ) {
        return compute(screenW, screenH, guiLeft, guiTop, imageW, imageH, recipeBookVisible,
                categoryCount, categoriesExpanded, panelOpen, 0, 0, ExpandDirection.LEFT, false, 0, false, false);
    }

    public static ComputedLayout compute(
            int screenW, int screenH, int guiLeft, int guiTop, int imageW, int imageH,
            boolean recipeBookVisible, int categoryCount, boolean categoriesExpanded, boolean panelOpen,
            int entryOffsetX, int entryOffsetY
    ) {
        return compute(screenW, screenH, guiLeft, guiTop, imageW, imageH, recipeBookVisible,
                categoryCount, categoriesExpanded, panelOpen, entryOffsetX, entryOffsetY, ExpandDirection.LEFT, false, 0, false, false);
    }

    public static ComputedLayout compute(
            int screenW, int screenH, int guiLeft, int guiTop, int imageW, int imageH,
            boolean recipeBookVisible, int categoryCount, boolean categoriesExpanded, boolean panelOpen,
            int entryOffsetX, int entryOffsetY, ExpandDirection requestedDir, boolean contextMenuOpen
    ) {
        return compute(screenW, screenH, guiLeft, guiTop, imageW, imageH, recipeBookVisible,
                categoryCount, categoriesExpanded, panelOpen, entryOffsetX, entryOffsetY, requestedDir, contextMenuOpen, 0, false, false);
    }

    public static ComputedLayout compute(
            int screenW,
            int screenH,
            int guiLeft,
            int guiTop,
            int imageW,
            int imageH,
            boolean recipeBookVisible,
            int categoryCount,
            boolean categoriesExpanded,
            boolean panelOpen,
            int entryOffsetX,
            int entryOffsetY,
            ExpandDirection requestedDir,
            boolean contextMenuOpen,
            int requestedRailScroll,
            boolean showAddButton,
            boolean showEditButton
    ) {
        return compute(screenW, screenH, guiLeft, guiTop, imageW, imageH, recipeBookVisible,
                categoryCount, categoriesExpanded, panelOpen, entryOffsetX, entryOffsetY,
                requestedDir, contextMenuOpen, requestedRailScroll, showAddButton, showEditButton, false);
    }

    public static int resolveOwnedButtonWidth(int panelW, int cols, boolean showEditButton, int measuredLabelWidthPx) {
        int innerW = Math.max(0, panelW - PAD * 2);
        int editReserve = (showEditButton && cols >= 3) ? (HEADER_BTN_H + HEADER_BTN_GAP) : 0;
        int minTitleW = (cols >= 5) ? 26 : (cols == 4 ? 14 : (cols == 3 ? 8 : (cols == 2 ? 6 : 0)));
        int titleReserve = minTitleW > 0 ? (minTitleW + HEADER_BTN_GAP) : 0;
        int maxAllowedW = Math.max(12, innerW - HEADER_BTN_H - HEADER_BTN_GAP - editReserve - titleReserve);
        int desiredW = measuredLabelWidthPx > 0
                ? Math.max(14, measuredLabelWidthPx + 6)
                : (cols >= 3 ? 24 : (cols == 2 ? 20 : 12));
        return clamp(desiredW, 12, maxAllowedW);
    }

    public static ComputedLayout compute(
            int screenW,
            int screenH,
            int guiLeft,
            int guiTop,
            int imageW,
            int imageH,
            boolean recipeBookVisible,
            int categoryCount,
            boolean categoriesExpanded,
            boolean panelOpen,
            int entryOffsetX,
            int entryOffsetY,
            ExpandDirection requestedDir,
            boolean contextMenuOpen,
            int requestedRailScroll,
            boolean showAddButton,
            boolean showEditButton,
            boolean showDepositAllButton
    ) {
        return compute(screenW, screenH, guiLeft, guiTop, imageW, imageH, recipeBookVisible,
                categoryCount, categoriesExpanded, panelOpen, entryOffsetX, entryOffsetY,
                requestedDir, contextMenuOpen, requestedRailScroll, showAddButton, showEditButton,
                showDepositAllButton, 0);
    }

    public static ComputedLayout compute(
            int screenW,
            int screenH,
            int guiLeft,
            int guiTop,
            int imageW,
            int imageH,
            boolean recipeBookVisible,
            int categoryCount,
            boolean categoriesExpanded,
            boolean panelOpen,
            int entryOffsetX,
            int entryOffsetY,
            ExpandDirection requestedDir,
            boolean contextMenuOpen,
            int requestedRailScroll,
            boolean showAddButton,
            boolean showEditButton,
            boolean showDepositAllButton,
            int measuredOwnedLabelWidthPx
    ) {
        Rect empty = new Rect(0, 0, 0, 0);
        Rect vanillaRect = new Rect(guiLeft, guiTop, imageW, imageH);
        Rect recipeBookRect = recipeBookVisible
                ? new Rect(Math.max(0, guiLeft - RECIPE_BOOK_W), guiTop, Math.min(RECIPE_BOOK_W, guiLeft), imageH)
                : empty;

        int[] clampedOffset = clampEntryOffset(screenW, screenH, guiLeft, guiTop, imageW, imageH,
                recipeBookVisible, entryOffsetX, entryOffsetY);
        int baseX = guiLeft - BTN_SIZE - 4;
        int baseY = guiTop + 6;
        int entryX = clamp(baseX + clampedOffset[0], 2, Math.max(2, screenW - BTN_SIZE - 2));
        int entryY = clamp(baseY + clampedOffset[1], 4, Math.max(4, screenH - BTN_SIZE - 4));
        Rect entryRect = new Rect(entryX, entryY, BTN_SIZE, BTN_SIZE);

        // Context menu (3 rows: Lock/Unlock, Direction, Reset)
        Rect menuRect = empty, menuLockRect = empty, menuDirRect = empty, menuResetRect = empty;
        boolean menuVisible = false;
        if (contextMenuOpen) {
            int mh = MENU_PAD * 2 + MENU_ITEM_H * 3;
            int mx = entryX + BTN_SIZE + 2;
            if (mx + MENU_W > screenW - 2) {
                mx = entryX - MENU_W - 2;
            }
            mx = clamp(mx, 2, Math.max(2, screenW - MENU_W - 2));
            int my = clamp(entryY, 2, Math.max(2, screenH - mh - 2));
            menuRect = new Rect(mx, my, Math.min(MENU_W, Math.max(40, screenW - 4)), mh);
            int iw = Math.max(10, menuRect.w - MENU_PAD * 2);
            menuLockRect = new Rect(menuRect.x + MENU_PAD, menuRect.y + MENU_PAD, iw, MENU_ITEM_H);
            menuDirRect = new Rect(menuRect.x + MENU_PAD, menuRect.y + MENU_PAD + MENU_ITEM_H, iw, MENU_ITEM_H);
            menuResetRect = new Rect(menuRect.x + MENU_PAD, menuRect.y + MENU_PAD + MENU_ITEM_H * 2, iw, MENU_ITEM_H);
            menuVisible = true;
        }

        // Scrollable / paginated category rail + always-reachable '+' button
        List<Rect> catRects = new ArrayList<>();
        int railScrollOffset = 0;
        int maxRailScroll = 0;
        boolean railScrollable = false;
        Rect railUpRect = empty;
        Rect railDownRect = empty;
        Rect addRect = empty;
        Rect depositAllRect = empty;

        if (categoriesExpanded) {
            int belowStart = entryY + BTN_SIZE + BTN_GAP;
            int belowBottom = screenH - 2;
            if (entryX + BTN_SIZE > vanillaRect.x && entryX < vanillaRect.x + vanillaRect.w && entryY + BTN_SIZE <= vanillaRect.y) {
                belowBottom = Math.min(belowBottom, vanillaRect.y - 2);
            }
            int availBelow = Math.max(0, belowBottom - belowStart);

            int aboveTop = 2;
            if (entryX + BTN_SIZE > vanillaRect.x && entryX < vanillaRect.x + vanillaRect.w && entryY >= vanillaRect.y + vanillaRect.h) {
                aboveTop = Math.max(aboveTop, vanillaRect.y + vanillaRect.h + 2);
            }
            int availAbove = Math.max(0, (entryY - BTN_GAP) - aboveTop);

            boolean stackBelow = availBelow >= availAbove || availBelow >= BTN_SIZE * 2;
            int depReserve = showDepositAllButton ? (BTN_SIZE + BTN_GAP) : 0;
            int addReserve = showAddButton ? (BTN_SIZE + BTN_GAP) : 0;
            int totalAvail = stackBelow ? availBelow : availAbove;
            int maxNoScroll = Math.max(0, (totalAvail - depReserve - addReserve + BTN_GAP) / (BTN_SIZE + BTN_GAP));

            int visibleCount;
            if (categoryCount <= maxNoScroll) {
                visibleCount = categoryCount;
                railScrollable = false;
            } else {
                railScrollable = true;
                int arrowReserve = (SCROLL_ARROW_H + BTN_GAP) * 2;
                int availForCats = Math.max(0, totalAvail - depReserve - addReserve - arrowReserve);
                visibleCount = Math.max(0, (availForCats + BTN_GAP) / (BTN_SIZE + BTN_GAP));
                if (visibleCount == 0 && categoryCount > 0 && totalAvail >= BTN_SIZE + arrowReserve) {
                    visibleCount = 1;
                }
            }
            maxRailScroll = Math.max(0, categoryCount - visibleCount);
            railScrollOffset = clamp(requestedRailScroll, 0, maxRailScroll);

            if (stackBelow) {
                int y = belowStart;
                if (showDepositAllButton) {
                    Rect candDep = new Rect(entryX, y, BTN_SIZE, BTN_SIZE);
                    if (y + BTN_SIZE <= screenH - 2 && !candDep.intersects(vanillaRect)) {
                        depositAllRect = candDep;
                        y += BTN_SIZE + BTN_GAP;
                    }
                }
                if (railScrollable) {
                    railUpRect = new Rect(entryX, y, BTN_SIZE, SCROLL_ARROW_H);
                    y += SCROLL_ARROW_H + BTN_GAP;
                }
                for (int i = 0; i < visibleCount; i++) {
                    Rect r = new Rect(entryX, y, BTN_SIZE, BTN_SIZE);
                    if (y + BTN_SIZE <= screenH - 2 && !r.intersects(vanillaRect)) {
                        catRects.add(r);
                    }
                    y += BTN_SIZE + BTN_GAP;
                }
                if (railScrollable) {
                    railDownRect = new Rect(entryX, y, BTN_SIZE, SCROLL_ARROW_H);
                    y += SCROLL_ARROW_H + BTN_GAP;
                }
                if (showAddButton) {
                    int addY = Math.min(Math.max(2, screenH - BTN_SIZE - 2), y);
                    Rect candidateAdd = new Rect(entryX, addY, BTN_SIZE, BTN_SIZE);
                    if (!candidateAdd.intersects(vanillaRect)) {
                        addRect = candidateAdd;
                    } else {
                        int sideX = entryX - BTN_SIZE - 2;
                        if (sideX < 2) sideX = entryX + BTN_SIZE + 2;
                        sideX = clamp(sideX, 2, Math.max(2, screenW - BTN_SIZE - 2));
                        Rect sideAdd = new Rect(sideX, entryY, BTN_SIZE, BTN_SIZE);
                        if (!sideAdd.intersects(vanillaRect)) addRect = sideAdd;
                    }
                }
            } else {
                // Stack upward when near bottom of screen
                int bottomY = entryY - BTN_GAP;
                if (showDepositAllButton) {
                    int depY = Math.max(2, bottomY - BTN_SIZE);
                    Rect candDep = new Rect(entryX, depY, BTN_SIZE, BTN_SIZE);
                    if (!candDep.intersects(vanillaRect)) {
                        depositAllRect = candDep;
                        bottomY = depY - BTN_GAP;
                    }
                }
                if (showAddButton) {
                    int addY = Math.max(2, bottomY - BTN_SIZE);
                    Rect candidateAdd = new Rect(entryX, addY, BTN_SIZE, BTN_SIZE);
                    if (!candidateAdd.intersects(vanillaRect)) {
                        addRect = candidateAdd;
                    }
                    bottomY = addY - BTN_GAP;
                }
                if (railScrollable) {
                    railDownRect = new Rect(entryX, Math.max(2, bottomY - SCROLL_ARROW_H), BTN_SIZE, SCROLL_ARROW_H);
                    bottomY = railDownRect.y - BTN_GAP;
                }
                List<Rect> temp = new ArrayList<>();
                for (int i = 0; i < visibleCount; i++) {
                    int cy = bottomY - BTN_SIZE;
                    if (cy < 2) break;
                    Rect r = new Rect(entryX, cy, BTN_SIZE, BTN_SIZE);
                    if (!r.intersects(vanillaRect)) {
                        temp.add(r);
                    }
                    bottomY = cy - BTN_GAP;
                }
                Collections.reverse(temp);
                catRects.addAll(temp);
                if (railScrollable) {
                    railUpRect = new Rect(entryX, Math.max(2, bottomY - SCROLL_ARROW_H), BTN_SIZE, SCROLL_ARROW_H);
                }
                if (showAddButton && addRect.w == 0) {
                    int sideX = entryX - BTN_SIZE - 2;
                    if (sideX < 2) sideX = entryX + BTN_SIZE + 2;
                    sideX = clamp(sideX, 2, Math.max(2, screenW - BTN_SIZE - 2));
                    Rect sideAdd = new Rect(sideX, entryY, BTN_SIZE, BTN_SIZE);
                    if (!sideAdd.intersects(vanillaRect)) addRect = sideAdd;
                }
            }
            // Fallback placement for Deposit-All button on ultra-tiny vertical screens
            if (showDepositAllButton && depositAllRect.w == 0) {
                int sideX = entryX - BTN_SIZE - 2;
                if (sideX < 2) sideX = entryX + BTN_SIZE + 2;
                sideX = clamp(sideX, 2, Math.max(2, screenW - BTN_SIZE - 2));
                Rect sideDep = new Rect(sideX, entryY, BTN_SIZE, BTN_SIZE);
                if (!sideDep.intersects(vanillaRect) && !sideDep.intersects(addRect)) {
                    depositAllRect = sideDep;
                }
            }
        }

        ExpandDirection pref = requestedDir == null ? ExpandDirection.LEFT : requestedDir;
        if (!panelOpen || !categoriesExpanded) {
            ExpandDirection fallbackDir = (pref == ExpandDirection.RIGHT) ? ExpandDirection.RIGHT : ExpandDirection.LEFT;
            return new ComputedLayout(entryRect, catRects, railScrollOffset, maxRailScroll, railScrollable,
                    railUpRect, railDownRect, addRect, depositAllRect, empty,
                    false, false, fallbackDir,
                    empty, empty, empty, empty, empty, empty, 0, 0, vanillaRect,
                    menuVisible, menuRect, menuLockRect, menuDirRect, menuResetRect);
        }

        // Unified anchor: panelY follows entryY live during drag, clamped safely inside viewport
        int maxPanelH = Math.max(HEADER_H + SLOT_SIZE + PAD, Math.min(imageH, screenH - 12));
        int rows = Math.max(1, Math.min(8, (maxPanelH - HEADER_H - PAD) / SLOT_SIZE));
        int panelH = HEADER_H + rows * SLOT_SIZE + PAD;
        int panelY = clamp(entryY - 2, 4, Math.max(4, screenH - panelH - 4));

        int leftBound = 2;
        if (verticalOverlaps(panelY, panelH, vanillaRect.y, vanillaRect.h) && entryX >= vanillaRect.x + vanillaRect.w) {
            leftBound = Math.max(leftBound, vanillaRect.x + vanillaRect.w + 4);
        }
        if (recipeBookVisible && verticalOverlaps(panelY, panelH, recipeBookRect.y, recipeBookRect.h)) {
            if (entryX >= recipeBookRect.x + recipeBookRect.w) {
                leftBound = Math.max(leftBound, recipeBookRect.x + recipeBookRect.w + 4);
            }
        }
        int availLeft = (entryX - 4) - leftBound;

        int rightBound = screenW - 2;
        if (verticalOverlaps(panelY, panelH, vanillaRect.y, vanillaRect.h) && entryX + BTN_SIZE <= vanillaRect.x) {
            rightBound = Math.min(rightBound, vanillaRect.x - 4);
        }
        int availRight = rightBound - (entryX + BTN_SIZE + 4);

        // Dynamic edge flip: preserves user preference whenever space permits, and flips cleanly
        // to the opposite side when dragged against a screen edge (never detaches or vanishes mid-drag!).
        ExpandDirection resolved;
        int chosenAvail;
        int minPreferredLeft = recipeBookVisible ? (PAD * 2 + SLOT_SIZE * 2 + 2 + SCROLLBAR_W) : MIN_PANEL_W;
        if (pref == ExpandDirection.RIGHT) {
            if (availRight >= MIN_PANEL_W) {
                resolved = ExpandDirection.RIGHT;
                chosenAvail = availRight;
            } else if (availLeft >= minPreferredLeft) {
                resolved = ExpandDirection.LEFT;
                chosenAvail = availLeft;
            } else {
                resolved = ExpandDirection.RIGHT;
                chosenAvail = availRight;
            }
        } else {
            // LEFT and AUTO both prefer LEFT (avoids right-side JEI), flipping to RIGHT if edge-constrained
            if (availLeft >= minPreferredLeft) {
                resolved = ExpandDirection.LEFT;
                chosenAvail = availLeft;
            } else if (availRight >= MIN_PANEL_W) {
                resolved = ExpandDirection.RIGHT;
                chosenAvail = availRight;
            } else {
                resolved = ExpandDirection.LEFT;
                chosenAvail = availLeft;
            }
        }

        if (chosenAvail < MIN_PANEL_W || (recipeBookVisible && resolved == ExpandDirection.LEFT && chosenAvail < minPreferredLeft)) {
            return new ComputedLayout(entryRect, catRects, railScrollOffset, maxRailScroll, railScrollable,
                    railUpRect, railDownRect, addRect, depositAllRect, empty,
                    false, true, resolved,
                    empty, empty, empty, empty, empty, empty, 0, 0, vanillaRect,
                    menuVisible, menuRect, menuLockRect, menuDirRect, menuResetRect);
        }

        int maxCols = (chosenAvail - PAD * 2 - 2 - SCROLLBAR_W) / SLOT_SIZE;
        int cols = Math.max(1, Math.min(5, maxCols));
        int panelW = PAD * 2 + cols * SLOT_SIZE + 2 + SCROLLBAR_W;
        int panelX = resolved == ExpandDirection.LEFT
                ? clamp(entryX - panelW - 4, leftBound, Math.max(leftBound, entryX - panelW - 4))
                : clamp(entryX + BTN_SIZE + 4, entryX + BTN_SIZE + 4, Math.max(entryX + BTN_SIZE + 4, rightBound - panelW));

        Rect panelRect = new Rect(panelX, panelY, panelW, panelH);
        if (panelRect.intersects(vanillaRect)) {
            return new ComputedLayout(entryRect, catRects, railScrollOffset, maxRailScroll, railScrollable,
                    railUpRect, railDownRect, addRect, depositAllRect, empty,
                    false, true, resolved,
                    empty, empty, empty, empty, empty, empty, 0, 0, vanillaRect,
                    menuVisible, menuRect, menuLockRect, menuDirRect, menuResetRect);
        }

        // Unified header toolbar: Edit, All/Owned toggle (dynamically fitted), Close all aligned at identical y & height (12px) with 2px gap
        int hdrY = panelY + HEADER_BTN_Y_OFF;
        Rect closeRect = new Rect(panelX + panelW - PAD - HEADER_BTN_H, hdrY, HEADER_BTN_H, HEADER_BTN_H);
        int ownedW = resolveOwnedButtonWidth(panelW, cols, showEditButton, measuredOwnedLabelWidthPx);
        Rect ownedRect = new Rect(closeRect.x - HEADER_BTN_GAP - ownedW, hdrY, ownedW, HEADER_BTN_H);
        Rect editRect = showEditButton && (ownedRect.x - HEADER_BTN_GAP - HEADER_BTN_H >= panelX + PAD + 8)
                ? new Rect(ownedRect.x - HEADER_BTN_GAP - HEADER_BTN_H, hdrY, HEADER_BTN_H, HEADER_BTN_H)
                : empty;
        Rect searchRect = new Rect(panelX + PAD, panelY + 19, panelW - PAD * 2, 14);
        Rect gridRect = new Rect(panelX + PAD, panelY + HEADER_H, cols * SLOT_SIZE, rows * SLOT_SIZE);
        Rect scrollRect = new Rect(gridRect.x + gridRect.w + 2, gridRect.y, SCROLLBAR_W, gridRect.h);

        return new ComputedLayout(
                entryRect, catRects, railScrollOffset, maxRailScroll, railScrollable,
                railUpRect, railDownRect, addRect, depositAllRect, editRect,
                true, false, resolved,
                panelRect, closeRect, ownedRect, searchRect, gridRect, scrollRect,
                cols, rows, vanillaRect,
                menuVisible, menuRect, menuLockRect, menuDirRect, menuResetRect
        );
    }

    private static boolean verticalOverlaps(int y1, int h1, int y2, int h2) {
        return y1 < y2 + h2 && y1 + h1 > y2;
    }

    private static int clamp(int v, int min, int max) {
        if (max < min) return min;
        return Math.max(min, Math.min(max, v));
    }
}
