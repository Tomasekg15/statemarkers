package dev.statemarkers.gui;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.List;

/** "Are you sure?" - Cancel goes back, Confirm runs the action (the action decides where to go afterwards). */
final class ConfirmMenu extends Menu {

    ConfirmMenu(Gui gui, Player viewer, Component title, List<Component> question, Runnable onConfirm) {
        super(gui, viewer, 3, title);
        fillRange(0, 26);
        set(13, Items.make(Material.PAPER, gui.msg.c("confirm.question"), question, false));
        set(11, Items.make(Material.RED_CONCRETE, gui.msg.c("confirm.cancel"), gui.msg.list("confirm.cancel-lore"), false), e -> gui.back(viewer));
        set(15, Items.make(Material.LIME_CONCRETE, gui.msg.c("confirm.accept"), gui.msg.list("confirm.accept-lore"), true), e -> onConfirm.run());
    }
}
