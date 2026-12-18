package dev.statemarkers.gui;

import dev.statemarkers.db.NotifyMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** /statemarkers mode - choose how you want to be told about borders. Open to everybody. */
final class ModeMenu extends Menu {

    private static final NotifyMode[] ORDER = {NotifyMode.DEFAULT, NotifyMode.SILENT, NotifyMode.DO_NOT_DISTURB, NotifyMode.OFF};
    private static final int[] SLOTS = {10, 12, 14, 16};

    ModeMenu(Gui gui, Player viewer) {
        super(gui, viewer, 3, gui.msg.c("mode.title"));
        render();
    }

    private static Material icon(NotifyMode mode) {
        return switch (mode) {
            case DEFAULT -> Material.NOTE_BLOCK;
            case SILENT -> Material.FEATHER;
            case DO_NOT_DISTURB -> Material.PAPER;
            case OFF -> Material.BARRIER;
        };
    }

    private void render() {
        fillRange(0, 26);
        NotifyMode current = gui.plugin.modeOf(viewer.getUniqueId());
        for (int i = 0; i < ORDER.length; i++) {
            NotifyMode mode = ORDER[i];
            String id = mode.name().toLowerCase(Locale.ROOT);
            List<net.kyori.adventure.text.Component> lore = new ArrayList<>(gui.msg.list("mode." + id + ".lore"));
            lore.add(net.kyori.adventure.text.Component.empty());
            lore.addAll(gui.msg.list(mode == current ? "mode.selected" : "mode.select-hint"));
            set(SLOTS[i], Items.make(icon(mode), gui.msg.c("mode." + id + ".name"), lore, mode == current), e -> {
                gui.setMode(viewer, mode);
                render();
            });
        }
    }
}
