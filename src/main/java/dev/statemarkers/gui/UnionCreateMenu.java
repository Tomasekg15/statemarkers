package dev.statemarkers.gui;

import dev.statemarkers.territory.Territory;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.LinkedHashSet;
import java.util.Set;

import static dev.statemarkers.gui.Messages.p;

/** Admin only: choose a name and the countries that become one union, then create it. */
final class UnionCreateMenu extends Menu {

    private String name;
    private Set<String> members = new LinkedHashSet<>();

    UnionCreateMenu(Gui gui, Player viewer) {
        super(gui, viewer, 3, gui.msg.c("ucreate.title"));
        render();
    }

    @Override
    protected void onResume() {
        render();
    }

    private void render() {
        Territory t = gui.plugin.territory();
        fillRange(0, 26);
        navigation();
        set(11, Items.make(Material.NAME_TAG, gui.msg.c("ucreate.name"),
                gui.msg.list(name == null ? "ucreate.name-lore-empty" : "ucreate.name-lore", p("name", name == null ? "" : name)), name != null), e ->
                gui.prompt(viewer, "prompt.union-name", text -> {
                    String n = text.trim();
                    if (n.isEmpty() || n.length() > 32) viewer.sendMessage(gui.msg.c("union.name-invalid"));
                    else if (t.unionNameTaken(n, null)) viewer.sendMessage(gui.msg.c("union.name-taken", p("name", n)));
                    else name = n;
                    render();
                }));
        set(13, Items.make(Material.WHITE_BANNER, gui.msg.c("ucreate.members", p("count", String.valueOf(members.size()))),
                gui.msg.list("ucreate.members-lore"), !members.isEmpty()), e ->
                gui.open(viewer, new CountrySelectMenu(gui, viewer, members, k -> t.unionOf(k) == null, chosen -> members = chosen)));
        boolean ready = name != null && members.size() >= 2;
        set(15, Items.make(ready ? Material.LIME_CONCRETE : Material.GRAY_CONCRETE, gui.msg.c("ucreate.create"),
                gui.msg.list(ready ? "ucreate.create-lore" : "ucreate.create-lore-missing"), ready), e -> {
            if (!gui.isAdmin(viewer)) {
                viewer.sendMessage(gui.msg.c("cmd.no-permission"));
                return;
            }
            if (name == null || members.size() < 2) {
                viewer.sendMessage(gui.msg.c("ucreate.missing"));
                return;
            }
            if (t.unionNameTaken(name, null)) {
                viewer.sendMessage(gui.msg.c("union.name-taken", p("name", name)));
                return;
            }
            Territory.Union u = t.createUnion(name, members);
            viewer.sendMessage(gui.msg.c("ucreate.created", p("name", u.name())));
            gui.replace(viewer, new UnionMenu(gui, viewer, u.id()));
        });
    }
}
