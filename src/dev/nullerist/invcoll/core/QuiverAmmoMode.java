package dev.nullerist.invcoll.core;

/**
 * Automatic ammo supply priority mode for BowItem / CrossbowItem integration.
 * NOTE: Held mainhand/offhand explicit ammo (such as offhand Firework Rockets) ALWAYS takes priority.
 */
public enum QuiverAmmoMode {
    QUIVER_FIRST("config.inventorycollections.quiverMode.quiver_first"),
    INVENTORY_FIRST("config.inventorycollections.quiverMode.inventory_first"),
    DISABLED("config.inventorycollections.quiverMode.disabled");

    private final String translationKey;

    QuiverAmmoMode(String translationKey) {
        this.translationKey = translationKey;
    }

    public String translationKey() {
        return translationKey;
    }

    public static QuiverAmmoMode byName(String raw) {
        if (raw == null) return QUIVER_FIRST;
        for (QuiverAmmoMode m : values()) {
            if (m.name().equalsIgnoreCase(raw.trim())) {
                return m;
            }
        }
        return QUIVER_FIRST;
    }
}
