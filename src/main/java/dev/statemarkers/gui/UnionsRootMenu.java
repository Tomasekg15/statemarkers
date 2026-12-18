package dev.statemarkers.gui;

import org.bukkit.Material;
import org.bukkit.entity.Player;

/** /statemarkers unions - create (admin only) or browse (everybody). */
final class UnionsRootMenu extends Menu {

    UnionsRootMenu(Gui gui, Player viewer) {
        super(gui, viewer, 3, gui.msg.c("unions.title"));
        fillRange(0, 26);
        boolean admin = gui.isAdmin(viewer);
        if (admin) {
            set(11, Items.make(Material.LIME_BANNER, gui.msg.c("unions.create"), gui.msg.list("unions.create-lore"), false),
                    e -> gui.open(viewer, new UnionCreateMenu(gui, viewer)));
        }
        set(admin ? 15 : 13, Items.make(Material.BOOKSHELF, gui.msg.c("unions.browse"), gui.msg.list("unions.browse-lore"), false),
                e -> gui.open(viewer, new UnionListMenu(gui, viewer)));
    }
}
