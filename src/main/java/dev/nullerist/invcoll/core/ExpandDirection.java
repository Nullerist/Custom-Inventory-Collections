package dev.nullerist.invcoll.core;

/**
 * Expansion direction preference for the collection panel.
 */
public enum ExpandDirection {
    LEFT("gui.inventorycollections.dir.left"),
    RIGHT("gui.inventorycollections.dir.right"),
    AUTO("gui.inventorycollections.dir.auto");

    private final String translationKey;

    ExpandDirection(String translationKey) {
        this.translationKey = translationKey;
    }

    public String translationKey() {
        return translationKey;
    }

    public ExpandDirection next() {
        switch (this) {
            case LEFT:
                return RIGHT;
            case RIGHT:
                return AUTO;
            case AUTO:
            default:
                return LEFT;
        }
    }

    public static ExpandDirection byName(String name) {
        if (name == null) return LEFT;
        for (ExpandDirection d : values()) {
            if (d.name().equalsIgnoreCase(name.trim())) {
                return d;
            }
        }
        return LEFT;
    }
}
