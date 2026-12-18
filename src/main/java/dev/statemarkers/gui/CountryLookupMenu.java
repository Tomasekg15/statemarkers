package dev.statemarkers.gui;

import dev.statemarkers.territory.Territory;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.UUID;

/**
 * Look up the entries and exits of a COUNTRY.
 *  - All countries (admin): pick any country from the list.
 *  - Search (admin): type a name, pick from the results.
 *  - My countries (everybody): the countries you own or are trusted in.
 */
final class CountryLookupMenu extends Menu {

    CountryLookupMenu(Gui gui, Player viewer) {
        super(gui, viewer, 3, gui.msg.c("clookup.title"));
        fillRange(0, 26);
        navigation();
        boolean admin = gui.isAdmin(viewer);
        if (admin) {
            set(11, Items.make(Material.FILLED_MAP, gui.msg.c("clookup.all"), gui.msg.list("clookup.all-lore"), false),
                    e -> gui.open(viewer, all(null)));
            set(13, Items.make(Material.SPYGLASS, gui.msg.c("clookup.search"), gui.msg.list("clookup.search-lore"), false),
                    e -> gui.prompt(viewer, "prompt.place", text -> gui.open(viewer, all(text.isBlank() ? null : text))));
        }
        set(admin ? 15 : 13, Items.make(Material.WHITE_BANNER, gui.msg.c("clookup.mine"), gui.msg.list("clookup.mine-lore"), false),
                e -> gui.open(viewer, mine()));
    }

    private PlacePickerMenu all(String query) {
        return new PlacePickerMenu(gui, viewer, "clookup.picker-title", k -> true, false, query, this::openLog, "clookup.click");
    }

    private PlacePickerMenu mine() {
        Territory t = gui.plugin.territory();
        UUID id = viewer.getUniqueId();
        return new PlacePickerMenu(gui, viewer, "clookup.mine-title", k -> t.isOwner(id, k) || t.isTrusted(id, k), false, null,
                this::openLog, "clookup.click");
    }

    private void openLog(PlacePickerMenu.Place place) {
        gui.open(viewer, new VisitListMenu(gui, viewer, place.dbPlace()));
    }
}
