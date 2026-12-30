package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.ExpandDirection;
import dev.nullerist.invcoll.core.LayoutCalculator;
import net.minecraftforge.common.ForgeConfigSpec;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Client-side layout configuration (auto-generated as
 * {@code config/inventorycollections-client.toml}).
 * 0.3.0-alpha: adds full bilingual {@code .translation(...)} keys for Forge's config GUI.
 */
public final class InventoryCollectionsClientConfig {
    private static final Logger LOGGER = LogManager.getLogger("InventoryCollections");

    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.IntValue ENTRY_OFFSET_X;
    public static final ForgeConfigSpec.IntValue ENTRY_OFFSET_Y;
    public static final ForgeConfigSpec.BooleanValue LOCKED;
    public static final ForgeConfigSpec.EnumValue<ExpandDirection> EXPAND_DIRECTION;
    public static final ForgeConfigSpec.BooleanValue SHOW_IN_CONTAINER_SCREENS;
    public static final ForgeConfigSpec.BooleanValue SHOW_QUIVER_PRIORITY_NOTIFICATIONS;
    public static final ForgeConfigSpec.BooleanValue DEBUG_SYNC_LOGGING;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        builder.translation("config.inventorycollections.client.layout")
                .comment("Custom Inventory Collections client layout settings (drag entry button in inventory or right-click for menu)")
                .push("layout");

        ENTRY_OFFSET_X = builder
                .translation("config.inventorycollections.client.entryOffsetX")
                .comment("Horizontal offset (GUI px) for the 18x18 collection entry relative to default (guiLeft - 22).")
                .defineInRange("entryOffsetX", LayoutCalculator.DEFAULT_OFFSET_X, -LayoutCalculator.MAX_OFFSET_X, LayoutCalculator.MAX_OFFSET_X);

        ENTRY_OFFSET_Y = builder
                .translation("config.inventorycollections.client.entryOffsetY")
                .comment("Vertical offset (GUI px) for the 18x18 collection entry relative to default (guiTop + 6).")
                .defineInRange("entryOffsetY", LayoutCalculator.DEFAULT_OFFSET_Y, -LayoutCalculator.MAX_OFFSET_Y, LayoutCalculator.MAX_OFFSET_Y);

        LOCKED = builder
                .translation("config.inventorycollections.client.locked")
                .comment("When true, dragging the entry button is disabled (short-click expand/collapse still works).")
                .define("locked", false);

        EXPAND_DIRECTION = builder
                .translation("config.inventorycollections.client.expandDirection")
                .comment("Preferred panel expansion direction: LEFT (default, avoids right-side JEI), RIGHT, or AUTO.")
                .defineEnum("expandDirection", ExpandDirection.LEFT);

        SHOW_IN_CONTAINER_SCREENS = builder
                .translation("config.inventorycollections.client.showInContainerScreens")
                .comment("Show collection rail in compatible container screens (Chest, Ender Chest, Crafting Table, Furnace, etc. with >=27 player slots). Disable if a modded GUI conflicts.")
                .define("showInContainerScreens", true);

        builder.pop();

        builder.translation("config.inventorycollections.client.feedback")
                .comment("Notification & feedback preferences.")
                .push("feedback");

        SHOW_QUIVER_PRIORITY_NOTIFICATIONS = builder
                .translation("config.inventorycollections.client.showQuiverPriorityNotifications")
                .comment("Show a brief actionbar message with the arrow's localized name when changing quiver priority (default OFF to avoid spam).")
                .define("showQuiverPriorityNotifications", false);

        builder.pop();

        builder.translation("config.inventorycollections.client.debug")
                .comment("Optional bounded client diagnostic logging (default OFF; rate-limited).")
                .push("debug");

        DEBUG_SYNC_LOGGING = builder
                .translation("config.inventorycollections.client.debugSyncLogging")
                .comment("Enable bounded diagnostic logs for client delta/snapshot sync and variant mismatches.")
                .define("debugSyncLogging", false);

        builder.pop();
        SPEC = builder.build();
    }

    private InventoryCollectionsClientConfig() {}

    public static int getEntryOffsetX() {
        try {
            return LayoutCalculator.clampConfigOffsetX(ENTRY_OFFSET_X.get());
        } catch (Throwable ignored) {
            return LayoutCalculator.DEFAULT_OFFSET_X;
        }
    }

    public static int getEntryOffsetY() {
        try {
            return LayoutCalculator.clampConfigOffsetY(ENTRY_OFFSET_Y.get());
        } catch (Throwable ignored) {
            return LayoutCalculator.DEFAULT_OFFSET_Y;
        }
    }

    public static boolean isLocked() {
        try {
            return Boolean.TRUE.equals(LOCKED.get());
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static ExpandDirection getExpandDirection() {
        try {
            ExpandDirection d = EXPAND_DIRECTION.get();
            return d == null ? ExpandDirection.LEFT : d;
        } catch (Throwable ignored) {
            return ExpandDirection.LEFT;
        }
    }

    public static boolean isShowInContainerScreens() {
        try {
            return Boolean.TRUE.equals(SHOW_IN_CONTAINER_SCREENS.get());
        } catch (Throwable ignored) {
            return true;
        }
    }

    public static boolean isShowQuiverPriorityNotifications() {
        try {
            return Boolean.TRUE.equals(SHOW_QUIVER_PRIORITY_NOTIFICATIONS.get());
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isDebugSyncLogging() {
        try {
            return Boolean.TRUE.equals(DEBUG_SYNC_LOGGING.get());
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void saveLayout(int offsetX, int offsetY, boolean locked, ExpandDirection direction) {
        int clampedX = LayoutCalculator.clampConfigOffsetX(offsetX);
        int clampedY = LayoutCalculator.clampConfigOffsetY(offsetY);
        ExpandDirection safeDir = direction == null ? ExpandDirection.LEFT : direction;
        try {
            ENTRY_OFFSET_X.set(clampedX);
            ENTRY_OFFSET_Y.set(clampedY);
            LOCKED.set(locked);
            EXPAND_DIRECTION.set(safeDir);
            if (SPEC.isLoaded()) {
                SPEC.save();
            }
        } catch (Throwable t) {
            LOGGER.warn("Failed to persist client layout config: {}", t.getMessage());
        }
    }
}
