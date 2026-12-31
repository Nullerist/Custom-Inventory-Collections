package dev.nullerist.invcoll;

import dev.nullerist.invcoll.core.ExpandDirection;
import dev.nullerist.invcoll.core.LayoutCalculator;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Client-side layout configuration ({@code config/inventorycollections-client.toml}) for NeoForge 1.21.1.
 */
public final class InventoryCollectionsClientConfig {
    private static final Logger LOGGER = LogManager.getLogger("InventoryCollections");

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.IntValue ENTRY_OFFSET_X;
    public static final ModConfigSpec.IntValue ENTRY_OFFSET_Y;
    public static final ModConfigSpec.BooleanValue LOCKED;
    public static final ModConfigSpec.EnumValue<ExpandDirection> EXPAND_DIRECTION;
    public static final ModConfigSpec.BooleanValue SHOW_IN_CONTAINER_SCREENS;
    public static final ModConfigSpec.BooleanValue SHOW_QUIVER_PRIORITY_NOTIFICATIONS;
    public static final ModConfigSpec.BooleanValue DEBUG_SYNC_LOGGING;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.translation("config.inventorycollections.client.layout").push("layout");
        ENTRY_OFFSET_X = builder.translation("config.inventorycollections.client.entryOffsetX")
                .defineInRange("entryOffsetX", LayoutCalculator.DEFAULT_OFFSET_X, -LayoutCalculator.MAX_OFFSET_X, LayoutCalculator.MAX_OFFSET_X);
        ENTRY_OFFSET_Y = builder.translation("config.inventorycollections.client.entryOffsetY")
                .defineInRange("entryOffsetY", LayoutCalculator.DEFAULT_OFFSET_Y, -LayoutCalculator.MAX_OFFSET_Y, LayoutCalculator.MAX_OFFSET_Y);
        LOCKED = builder.translation("config.inventorycollections.client.locked").define("locked", false);
        EXPAND_DIRECTION = builder.translation("config.inventorycollections.client.expandDirection")
                .defineEnum("expandDirection", ExpandDirection.LEFT);
        SHOW_IN_CONTAINER_SCREENS = builder.translation("config.inventorycollections.client.showInContainerScreens")
                .define("showInContainerScreens", true);
        builder.pop();

        builder.translation("config.inventorycollections.client.feedback").push("feedback");
        SHOW_QUIVER_PRIORITY_NOTIFICATIONS = builder.translation("config.inventorycollections.client.showQuiverPriorityNotifications")
                .define("showQuiverPriorityNotifications", false);
        builder.pop();

        builder.translation("config.inventorycollections.client.debug").push("debug");
        DEBUG_SYNC_LOGGING = builder.translation("config.inventorycollections.client.debugSyncLogging")
                .define("debugSyncLogging", false);
        builder.pop();
        SPEC = builder.build();
    }

    private InventoryCollectionsClientConfig() {}

    public static int getEntryOffsetX() {
        try { return LayoutCalculator.clampConfigOffsetX(ENTRY_OFFSET_X.get()); } catch (Throwable ignored) { return LayoutCalculator.DEFAULT_OFFSET_X; }
    }
    public static int getEntryOffsetY() {
        try { return LayoutCalculator.clampConfigOffsetY(ENTRY_OFFSET_Y.get()); } catch (Throwable ignored) { return LayoutCalculator.DEFAULT_OFFSET_Y; }
    }
    public static boolean isLocked() {
        try { return Boolean.TRUE.equals(LOCKED.get()); } catch (Throwable ignored) { return false; }
    }
    public static ExpandDirection getExpandDirection() {
        try {
            ExpandDirection d = EXPAND_DIRECTION.get();
            return d == null ? ExpandDirection.LEFT : d;
        } catch (Throwable ignored) { return ExpandDirection.LEFT; }
    }
    public static boolean isShowInContainerScreens() {
        try { return Boolean.TRUE.equals(SHOW_IN_CONTAINER_SCREENS.get()); } catch (Throwable ignored) { return true; }
    }
    public static boolean isShowQuiverPriorityNotifications() {
        try { return Boolean.TRUE.equals(SHOW_QUIVER_PRIORITY_NOTIFICATIONS.get()); } catch (Throwable ignored) { return false; }
    }
    public static boolean isDebugSyncLogging() {
        try { return Boolean.TRUE.equals(DEBUG_SYNC_LOGGING.get()); } catch (Throwable ignored) { return false; }
    }

    public static void saveLayout(int offsetX, int offsetY, boolean locked, ExpandDirection direction) {
        try {
            ENTRY_OFFSET_X.set(LayoutCalculator.clampConfigOffsetX(offsetX));
            ENTRY_OFFSET_Y.set(LayoutCalculator.clampConfigOffsetY(offsetY));
            LOCKED.set(locked);
            EXPAND_DIRECTION.set(direction == null ? ExpandDirection.LEFT : direction);
            if (SPEC.isLoaded()) SPEC.save();
        } catch (Throwable t) {
            LOGGER.warn("Failed to persist client layout config: {}", t.getMessage());
        }
    }
}
