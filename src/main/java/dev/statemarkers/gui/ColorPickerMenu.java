package dev.statemarkers.gui;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;

import java.util.function.Consumer;
import java.util.regex.Pattern;

import static dev.statemarkers.gui.Messages.p;

/**
 * Colour picker: 16 vanilla colours (top), an RGB mixer (middle), a hex box, and Apply / Reset.
 * Mixer buttons: click = 10, right-click = 1, shift-click = 50, shift-right-click = 5 (up above the value, down below it).
 */
final class ColorPickerMenu extends Menu {

    private static final String[] NAMES = {"black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold", "gray",
            "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white"};
    private static final int[] RGB = {0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF};
    private static final int PREVIEW = 8, HEX = 17, APPLY = 49, RESET = 50;
    private static final int[] COLUMNS = {2, 4, 6};   // R, G, B
    private static final Pattern HEX_PATTERN = Pattern.compile("#?([0-9a-fA-F]{6})");

    private final int[] c = new int[3];
    private final Consumer<Integer> onApply;
    private final Runnable onReset;

    /** @param onReset what "back to default" does, or null to hide that button */
    ColorPickerMenu(Gui gui, Player viewer, int start, Consumer<Integer> onApply, Runnable onReset) {
        super(gui, viewer, 6, gui.msg.c("color.title"));
        this.onApply = onApply;
        this.onReset = onReset;
        setValue(start);
        render();
    }

    private void setValue(int rgb) {
        c[0] = (rgb >> 16) & 0xFF;
        c[1] = (rgb >> 8) & 0xFF;
        c[2] = rgb & 0xFF;
    }

    private int value() {
        return (c[0] << 16) | (c[1] << 8) | c[2];
    }

    private static int step(InventoryClickEvent e) {
        return switch (e.getClick()) {
            case SHIFT_LEFT -> 50;
            case SHIFT_RIGHT -> 5;
            case RIGHT -> 1;
            default -> 10;
        };
    }

    private void render() {
        fillRange(0, 44);
        navigation();

        // 16 vanilla colours
        for (int i = 0; i < NAMES.length; i++) {
            int rgb = RGB[i];
            int slot = i < 8 ? i : 9 + (i - 8);
            set(slot, Items.dye(rgb, gui.msg.c("color.vanilla." + NAMES[i]), gui.msg.list("color.vanilla-lore", p("hex", CountryAdminMenu.hex(rgb))), false), e -> {
                setValue(rgb);
                render();
            });
        }

        // preview + hex box
        set(PREVIEW, Items.dye(value(), gui.msg.c("color.preview", p("hex", CountryAdminMenu.hex(value()))), gui.msg.list("color.preview-lore"), true));
        set(HEX, Items.make(Material.NAME_TAG, gui.msg.c("color.hex"), gui.msg.list("color.hex-lore"), false), e ->
                gui.prompt(viewer, "prompt.hex", text -> {
                    var m = HEX_PATTERN.matcher(text.trim());
                    if (m.matches()) setValue(Integer.parseInt(m.group(1), 16));
                    else viewer.sendMessage(gui.msg.c("color.hex-invalid"));
                    render();
                }));

        // RGB mixer
        String[] ids = {"r", "g", "b"};
        Material[] dyes = {Material.RED_DYE, Material.GREEN_DYE, Material.BLUE_DYE};
        for (int i = 0; i < 3; i++) {
            int channel = i;
            int col = COLUMNS[i];
            set(18 + col, Items.make(Material.LIME_CONCRETE, gui.msg.c("color.up", p("channel", ids[i].toUpperCase())), gui.msg.list("color.step-lore"), false), e -> {
                c[channel] = Math.min(255, c[channel] + step(e));
                render();
            });
            set(27 + col, Items.make(dyes[i], gui.msg.c("color.channel", p("channel", ids[i].toUpperCase()), p("value", String.valueOf(c[i]))),
                    gui.msg.list("color.channel-lore"), false));
            set(36 + col, Items.make(Material.RED_CONCRETE, gui.msg.c("color.down", p("channel", ids[i].toUpperCase())), gui.msg.list("color.step-lore"), false), e -> {
                c[channel] = Math.max(0, c[channel] - step(e));
                render();
            });
        }

        set(APPLY, Items.make(Material.LIME_CONCRETE, gui.msg.c("color.apply", p("hex", CountryAdminMenu.hex(value()))), gui.msg.list("color.apply-lore"), true), e -> {
            onApply.accept(value());
            gui.back(viewer);
        });
        if (onReset != null) {
            set(RESET, Items.make(Material.BARRIER, gui.msg.c("color.reset"), gui.msg.list("color.reset-lore"), false), e -> {
                onReset.run();
                gui.back(viewer);
            });
        }
    }
}
