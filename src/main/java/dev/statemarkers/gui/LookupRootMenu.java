package dev.statemarkers.gui;

import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * The lookup hub. Everybody: own visits, own profile, other players' profiles, countries.
 * Admins also: any player's visit log, and the global log of everybody.
 */
final class LookupRootMenu extends Menu {

    LookupRootMenu(Gui gui, Player viewer) {
        super(gui, viewer, 3, gui.msg.c("lookup.root-title"));
        fillRange(0, 26);
        boolean admin = gui.isAdmin(viewer);

        set(10, Items.head(viewer.getUniqueId(), gui.msg.c("lookup.root-me"), gui.msg.list("lookup.root-me-lore")),
                e -> gui.open(viewer, new VisitListMenu(gui, viewer, viewer.getUniqueId(), viewer.getName())));
        set(11, Items.head(viewer.getUniqueId(), gui.msg.c("lookup.root-profile-me"), gui.msg.list("lookup.root-profile-me-lore")),
                e -> gui.open(viewer, new ProfileMenu(gui, viewer, viewer.getUniqueId(), viewer.getName())));
        set(12, Items.make(Material.BOOK, gui.msg.c("lookup.root-profile-all"), gui.msg.list("lookup.root-profile-all-lore"), false),
                e -> gui.open(viewer, new PlayerPickerMenu(gui, viewer, "players.title-profiles", "players.click-profile", false,
                        pl -> gui.open(viewer, new ProfileMenu(gui, viewer, pl.uuid(), pl.name())))));
        set(14, Items.make(Material.FILLED_MAP, gui.msg.c("lookup.root-countries"), gui.msg.list("lookup.root-countries-lore"), false),
                e -> gui.open(viewer, new CountryLookupMenu(gui, viewer)));

        if (admin) {
            set(15, Items.make(Material.WRITABLE_BOOK, gui.msg.c("lookup.root-players"), gui.msg.list("lookup.root-players-lore"), false),
                    e -> gui.open(viewer, new PlayerPickerMenu(gui, viewer, "players.title", "players.click-visits", true,
                            pl -> gui.open(viewer, new VisitListMenu(gui, viewer, pl.uuid(), pl.name())))));
            set(16, Items.make(Material.KNOWLEDGE_BOOK, gui.msg.c("lookup.root-global"), gui.msg.list("lookup.root-global-lore"), false),
                    e -> gui.open(viewer, new VisitListMenu(gui, viewer, null, null)));
        }
    }
}
