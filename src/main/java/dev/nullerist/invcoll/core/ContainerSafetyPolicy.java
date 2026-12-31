package dev.nullerist.invcoll.core;

/**
 * Pure-Java safety guard preventing nested containers (shulker boxes, bundles,
 * Forge IItemHandler bags, items with non-empty embedded inventory NBT) from entering
 * the virtual collection vault by default.
 */
public final class ContainerSafetyPolicy {
    private ContainerSafetyPolicy() {}

    public static boolean isBlocked(
            boolean isShulkerBlockItem,
            boolean isBundleItem,
            boolean hasItemHandlerCap,
            boolean hasNestedInventoryNbt,
            boolean blockNestedContainers
    ) {
        if (!blockNestedContainers) {
            return false;
        }
        return isShulkerBlockItem || isBundleItem || hasItemHandlerCap || hasNestedInventoryNbt;
    }
}
