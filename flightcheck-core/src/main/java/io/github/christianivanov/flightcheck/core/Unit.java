package io.github.christianivanov.flightcheck.core;

import java.util.Locale;

/** What a metric value measures, and how to print it. */
public enum Unit {
    BYTES,
    NANOS,
    COUNT,
    RATIO;

    /** Human-readable value, for example {@code 1.5 MiB}, {@code 3.20 ms} or {@code 12.5 %}. */
    public String format(double value) {
        return switch (this) {
            case BYTES -> bytes(value);
            case NANOS -> nanos(value);
            case COUNT -> trimmed(value);
            case RATIO -> String.format(Locale.ROOT, "%.1f %%", value * 100);
        };
    }

    private static String bytes(double value) {
        String[] units = {"B", "KiB", "MiB", "GiB", "TiB"};
        int unit = 0;
        double scaled = value;
        while (Math.abs(scaled) >= 1024 && unit < units.length - 1) {
            scaled /= 1024;
            unit++;
        }
        return unit == 0
                ? trimmed(scaled) + " B"
                : String.format(Locale.ROOT, "%.1f %s", scaled, units[unit]);
    }

    private static String nanos(double value) {
        double abs = Math.abs(value);
        if (abs >= 1e9) {
            return String.format(Locale.ROOT, "%.2f s", value / 1e9);
        }
        if (abs >= 1e6) {
            return String.format(Locale.ROOT, "%.2f ms", value / 1e6);
        }
        if (abs >= 1e3) {
            return String.format(Locale.ROOT, "%.1f µs", value / 1e3);
        }
        return trimmed(value) + " ns";
    }

    private static String trimmed(double value) {
        return value == Math.rint(value) && Math.abs(value) < 1e15
                ? Long.toString((long) value)
                : String.format(Locale.ROOT, "%.2f", value);
    }
}
