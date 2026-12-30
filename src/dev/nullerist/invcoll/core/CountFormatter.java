package dev.nullerist.invcoll.core;

import java.text.NumberFormat;
import java.util.Locale;

/**
 * Compact slot badge formatter (K / M / B) and exact tooltip integer formatter.
 */
public final class CountFormatter {
    private CountFormatter() {}

    public static String formatBadge(long count) {
        if (count < 0L) return "0";
        if (count < 1_000L) {
            return Long.toString(count);
        }
        if (count < 1_000_000L) {
            return formatScaled(count, 1_000.0, "K");
        }
        if (count < 1_000_000_000L) {
            return formatScaled(count, 1_000_000.0, "M");
        }
        return formatScaled(count, 1_000_000_000.0, "B");
    }

    private static String formatScaled(long count, double divisor, String suffix) {
        double v = count / divisor;
        if (v < 10.0) {
            return String.format(Locale.ROOT, "%.1f%s", Math.floor(v * 10.0) / 10.0, suffix);
        }
        if (v < 100.0) {
            double floored = Math.floor(v * 10.0) / 10.0;
            if (Math.abs(floored - Math.rint(floored)) < 1e-6) {
                return String.format(Locale.ROOT, "%.0f%s", floored, suffix);
            }
            return String.format(Locale.ROOT, "%.1f%s", floored, suffix);
        }
        return String.format(Locale.ROOT, "%.0f%s", Math.floor(v), suffix);
    }

    public static String formatExact(long count) {
        return NumberFormat.getIntegerInstance(Locale.ROOT).format(count);
    }
}
