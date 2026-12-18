package dev.statemarkers.gui;

import dev.statemarkers.config.Settings;

import java.time.Instant;
import java.util.Locale;

final class Fmt {
    private Fmt() {}

    static String date(Settings s, long epochMs) {
        return s.dateFormat.format(Instant.ofEpochMilli(epochMs));
    }

    /** HH:MM:ss - hours keep growing past 99 instead of wrapping. */
    static String duration(long ms) {
        long total = Math.max(0, ms) / 1000;
        return String.format("%02d:%02d:%02d", total / 3600, (total / 60) % 60, total % 60);
    }

    /** 1234567 -> "1,234,567" */
    static String number(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }
}
