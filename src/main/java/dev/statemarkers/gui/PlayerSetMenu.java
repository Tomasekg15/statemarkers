package dev.statemarkers.gui;

import dev.statemarkers.db.Rows;
import dev.statemarkers.territory.Territory;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static dev.statemarkers.gui.Messages.p;

/**
 * Edits one of a country's player lists (owners / trusted / forbidden).
 * Click a head to remove that player, use the button at the bottom to add one. Players who may not edit just see the list.
 * Nothing here ever blocks anybody from entering - the lists are only used for information.
 */
final class PlayerSetMenu extends Menu {

    private static final int MAX = 45;

    private final String country;
    private final Territory.Role role;

    PlayerSetMenu(Gui gui, Player viewer, String country, Territory.Role role) {
        super(gui, viewer, 6, gui.msg.c("setmenu.title-" + role.name().toLowerCase(Locale.ROOT),
                p("country", gui.plugin.territory().displayName(country))));
        this.country = country;
        this.role = role;
        render();
    }

    @Override
    protected void onResume() {
        render();
    }

    private boolean canEdit() {
        Territory t = gui.plugin.territory();
        return switch (role) {
            case OWNER -> t.canEditOwners(viewer);
            case TRUSTED -> t.canEditTrusted(viewer, country);
            case FORBIDDEN -> t.canEditForbidden(viewer);
        };
    }

    private void render() {
        Territory t = gui.plugin.territory();
        clearRange(0, 44);
        navigation();
        if (!t.canViewLog(viewer, country)) {
            set(22, Items.make(Material.BARRIER, gui.msg.c("visits.no-access"), gui.msg.list("visits.no-access-lore"), false));
            return;
        }
        boolean edit = canEdit();
        Territory.Country c = t.existing(country);
        List<UUID> members = new ArrayList<>();
        if (c != null) {
            members.addAll(switch (role) {
                case OWNER -> c.owners();
                case TRUSTED -> c.trusted();
                case FORBIDDEN -> c.forbidden();
            });
        }
        members.sort((a, b) -> t.nameOf(a).compareToIgnoreCase(t.nameOf(b)));

        if (members.isEmpty()) {
            set(22, Items.make(Material.BARRIER, gui.msg.c("setmenu.empty"), gui.msg.list("setmenu.empty-lore"), false));
        }
        for (int i = 0; i < Math.min(MAX, members.size()); i++) {
            UUID id = members.get(i);
            String name = t.nameOf(id);
            set(i, Items.head(id, gui.msg.c("setmenu.member", p("player", name)), edit ? gui.msg.list("setmenu.member-remove") : null), e -> {
                if (!canEdit()) return;
                if (t.removeRole(country, id, role)) viewer.sendMessage(gui.msg.c("setmenu.removed", p("player", name)));
                render();
            });
        }
        if (edit) {
            set(49, Items.make(Material.LIME_CONCRETE, gui.msg.c("setmenu.add"), gui.msg.list("setmenu.add-lore"), false),
                    e -> gui.open(viewer, new PlayerPickerMenu(gui, viewer, "players.title-add", "players.click-add", false, this::add)));
        }
    }

    private void add(Rows.Player pick) {
        if (!canEdit()) return;
        Territory t = gui.plugin.territory();
        t.noteName(pick.uuid(), pick.name());
        Territory.Result r = t.addRole(country, pick.uuid(), role);
        String key = switch (r) {
            case OK -> "setmenu.added";
            case ALREADY -> "setmenu.already";
            case IS_OWNER -> "setmenu.is-owner";
            case IS_TRUSTED -> "setmenu.is-trusted";
        };
        viewer.sendMessage(gui.msg.c(key, p("player", pick.name())));
        gui.back(viewer); // back to this list (onResume redraws it)
    }
}
