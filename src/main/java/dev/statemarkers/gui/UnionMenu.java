package dev.statemarkers.gui;

import dev.statemarkers.territory.Territory;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Set;

import static dev.statemarkers.gui.Messages.p;

/**
 * One union: its member countries (click one to open its log if you may see it), and the buttons
 *   rename / colour - admins and owners/trusted players of a member country,
 *   change members / delete - admins only.
 */
final class UnionMenu extends Menu {

    private static final int RENAME = 38, COLOR = 40, MEMBERS = 42, DELETE = 44, INFO = 49, MAX_SHOWN = 27;

    private final String id;

    UnionMenu(Gui gui, Player viewer, String id) {
        super(gui, viewer, 6, gui.msg.c("union.title", p("name", nameOf(gui, id))));
        this.id = id;
        render();
    }

    private static String nameOf(Gui gui, String id) {
        Territory.Union u = gui.plugin.territory().union(id);
        return u == null ? "?" : u.name();
    }

    @Override
    protected void onResume() {
        render();
    }

    private void render() {
        Territory t = gui.plugin.territory();
        Territory.Union u = t.union(id);
        clearRange(0, 44);
        navigation();
        if (u == null) {
            set(22, Items.make(Material.BARRIER, gui.msg.c("union.gone"), gui.msg.list("union.gone-lore"), false));
            return;
        }
        boolean admin = gui.isAdmin(viewer);
        boolean edit = t.canEditUnion(viewer, u);
        int rgb = u.color() != null ? u.color() : gui.plugin.settings().unionColor;

        // member countries
        int slot = 0;
        for (String key : u.members()) {
            if (slot >= MAX_SHOWN) break;
            var owners = t.owners(key);
            set(slot++, Items.make(t.iconOf(key), gui.msg.c("top.place-name", p("place", t.displayName(key))),
                    gui.msg.list("union.member-lore", p("owners", owners.isEmpty() ? gui.msg.plain("visits.no-owners") : t.namesOf(owners)),
                            p("access", gui.msg.plain(t.canViewLog(viewer, key) ? "union.member-open" : "union.member-noaccess"))), false), e -> {
                if (t.canViewLog(viewer, key)) gui.open(viewer, new VisitListMenu(gui, viewer, key));
            });
        }

        // buttons
        String lock = "union.locked";
        set(RENAME, Items.make(Material.NAME_TAG, gui.msg.c("union.rename"), gui.msg.list(edit ? "union.rename-lore" : lock), false), e -> rename());
        set(COLOR, Items.dye(rgb, gui.msg.c("union.color"), gui.msg.list(edit ? "union.color-lore" : lock, p("hex", CountryAdminMenu.hex(rgb))), false), e -> recolor());
        if (admin) {
            set(MEMBERS, Items.make(Material.WHITE_BANNER, gui.msg.c("union.members"), gui.msg.list("union.members-lore"), false), e -> editMembers());
            set(DELETE, Items.make(Material.TNT, gui.msg.c("union.delete"), gui.msg.list("union.delete-lore"), false), e -> delete());
        }

        var owners = t.ownersOfUnion(u);
        set(INFO, Items.dye(rgb, gui.msg.c("union.info", p("name", u.name())), gui.msg.list("union.info-lore",
                p("count", String.valueOf(u.members().size())),
                p("owners", owners.isEmpty() ? gui.msg.plain("visits.no-owners") : t.namesOf(owners)),
                p("hex", CountryAdminMenu.hex(rgb))), false));
    }

    private void rename() {
        Territory t = gui.plugin.territory();
        Territory.Union u = t.union(id);
        if (u == null || !t.canEditUnion(viewer, u)) {
            viewer.sendMessage(gui.msg.c("cmd.no-permission"));
            return;
        }
        gui.prompt(viewer, "prompt.union-name", text -> {
            Territory.Union now = t.union(id);
            if (now == null || !t.canEditUnion(viewer, now)) return;
            String n = text.trim();
            if (n.isEmpty() || n.length() > 32) {
                viewer.sendMessage(gui.msg.c("union.name-invalid"));
            } else if (t.unionNameTaken(n, id)) {
                viewer.sendMessage(gui.msg.c("union.name-taken", p("name", n)));
            } else {
                t.renameUnion(id, n);
                viewer.sendMessage(gui.msg.c("union.renamed", p("name", n)));
            }
            gui.replace(viewer, new UnionMenu(gui, viewer, id)); // new title
        });
    }

    private void recolor() {
        Territory t = gui.plugin.territory();
        Territory.Union u = t.union(id);
        if (u == null || !t.canEditUnion(viewer, u)) {
            viewer.sendMessage(gui.msg.c("cmd.no-permission"));
            return;
        }
        int start = u.color() != null ? u.color() : gui.plugin.settings().unionColor;
        gui.open(viewer, new ColorPickerMenu(gui, viewer, start, rgb -> t.setUnionColor(id, rgb), () -> t.setUnionColor(id, null)));
    }

    private void editMembers() {
        Territory t = gui.plugin.territory();
        Territory.Union u = t.union(id);
        if (u == null || !gui.isAdmin(viewer)) return;
        gui.open(viewer, new CountrySelectMenu(gui, viewer, u.members(),
                k -> t.unionOf(k) == null || id.equals(t.unionOf(k).id()),
                chosen -> {
                    if (chosen.isEmpty()) viewer.sendMessage(gui.msg.c("union.members-empty"));
                    else t.setUnionMembers(id, chosen);
                }));
    }

    private void delete() {
        Territory t = gui.plugin.territory();
        Territory.Union u = t.union(id);
        if (u == null || !gui.isAdmin(viewer)) return;
        List<Component> question = gui.msg.list("union.delete-question", p("name", u.name()));
        gui.open(viewer, new ConfirmMenu(gui, viewer, gui.msg.c("union.delete-title"), question, () -> {
            if (!gui.isAdmin(viewer)) return;
            t.deleteUnion(id);
            viewer.sendMessage(gui.msg.c("union.deleted", p("name", u.name())));
            gui.back(viewer); // confirm -> this menu (shows "gone")
            gui.back(viewer); // -> the list
        }));
    }
}
