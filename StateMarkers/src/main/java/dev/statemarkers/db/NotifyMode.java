package dev.statemarkers.db;

import java.util.Locale;

/** How a player wants to be told about region changes. Tracking always continues, whatever the mode. */
public enum NotifyMode {
    /** Everything the config enables. */
    DEFAULT,
    /** Nothing at all. */
    OFF,
    /** Only a chat message, no sound. */
    DO_NOT_DISTURB,
    /** Same as DEFAULT, but without sound. */
    SILENT;

    public static NotifyMode parse(String text) {
        if (text == null) return null;
        String t = text.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        if (t.equals("DND")) return DO_NOT_DISTURB;
        try {
            return valueOf(t);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
