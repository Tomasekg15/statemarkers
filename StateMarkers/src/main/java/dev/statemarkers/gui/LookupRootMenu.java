package dev.statemarkers.gui;

import org.bukkit.Material;
import org.bukkit.entity.Player;

/** What admins see first: look at one player, at yourself, or at everybody. */
final class LookupRootMenu extends Menu {

    LookupRootMenu(Gui gui, Player viewer) {
        super(gui, viewer, 3, gui.msg.c("lookup.root-title"));
        fillRange(0, 26);
        set(11, Items.head(viewer.getUniqueId(), gui.msg.c("lookup.root-players"), gui.msg.list("lookup.root-players-lore")),
                e -> gui.open(viewer, new PlayerPickerMenu(gui, viewer)));
        set(13, Items.make(Material.WRITABLE_BOOK, gui.msg.c("lookup.root-me"), gui.msg.list("lookup.root-me-lore"), false),
                e -> gui.open(viewer, new VisitListMenu(gui, viewer, viewer.getUniqueId(), viewer.getName())));
        set(15, Items.make(Material.KNOWLEDGE_BOOK, gui.msg.c("lookup.root-global"), gui.msg.list("lookup.root-global-lore"), false),
                e -> gui.open(viewer, new VisitListMenu(gui, viewer, null, null)));
    }
}
