package dev.nullerist.invcoll.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/**
 * Stable identity for an exact item variant inside a collection vault.
 * {@code canonicalNbt} must be produced deterministically (sorted compound keys,
 * top-level {@code id} and {@code Count} stripped, all {@code tag} and {@code ForgeCaps} preserved).
 *
 * <p>{@link #variantId()} returns a fixed 64-character lowercase SHA-256 hex digest of
 * {@code itemId + '\0' + canonicalNbt}, allowing arbitrarily large NBT variants (> 4096 chars)
 * to be addressed safely over the network without truncation.</p>
 */
public final class VariantKey {
    private final String itemId;
    private final String canonicalNbt;
    private final String variantId;

    public VariantKey(String itemId, String canonicalNbt) {
        if (itemId == null || itemId.isEmpty()) {
            throw new IllegalArgumentException("itemId must not be empty");
        }
        this.itemId = itemId;
        this.canonicalNbt = canonicalNbt == null ? "" : canonicalNbt;
        this.variantId = computeVariantId(this.itemId, this.canonicalNbt);
    }

    public String itemId() {
        return itemId;
    }

    public String canonicalNbt() {
        return canonicalNbt;
    }

    public String variantId() {
        return variantId;
    }

    public boolean hasExtraNbt() {
        return !canonicalNbt.isEmpty();
    }

    public String toCompactString() {
        return canonicalNbt.isEmpty() ? itemId : itemId + canonicalNbt;
    }

    public static String computeVariantId(String itemId, String canonicalNbt) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(itemId.getBytes(StandardCharsets.UTF_8));
            md.update((byte) 0);
            if (canonicalNbt != null && !canonicalNbt.isEmpty()) {
                md.update(canonicalNbt.getBytes(StandardCharsets.UTF_8));
            }
            byte[] digest = md.digest();
            char[] hex = new char[digest.length * 2];
            final char[] digits = "0123456789abcdef".toCharArray();
            for (int i = 0; i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                hex[i * 2] = digits[v >>> 4];
                hex[i * 2 + 1] = digits[v & 0x0F];
            }
            return new String(hex);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof VariantKey)) return false;
        VariantKey that = (VariantKey) o;
        return itemId.equals(that.itemId) && canonicalNbt.equals(that.canonicalNbt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(itemId, canonicalNbt);
    }

    @Override
    public String toString() {
        return toCompactString();
    }
}
