package dev.statemarkers.gui;

import dev.statemarkers.territory.Territory;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

import static dev.statemarkers.gui.Messages.p;

/** Everybody can browse the unions. Each entry is dyed in the union's map colour. */
final class UnionListMenu extends Menu {

    private static final int PAGE = 45;

    private int page;

    UnionListMenu(Gui gui, Player viewer) {
        super(gui, viewer, 6, gui.msg.c("ulist.title"));
        render();
    }

    @Override
    protected void onResume() {
        render();
    }

    private void render() {
        Territory t = gui.plugin.territory();
        List<Territory.Union> list = t.unionList();
        int pages = Math.max(1, (list.size() + PAGE - 1) / PAGE);
        if (page >= pages) page = pages - 1;

        clearRange(0, 44);
        if (list.isEmpty()) set(22, Items.make(Material.BARRIER, gui.msg.c("ulist.empty"), gui.msg.list("ulist.empty-lore"), false));
        for (int i = page * PAGE; i < Math.min(list.size(), (page + 1) * PAGE); i++) {
            Territory.Union u = list.get(i);
            int rgb = u.color() != null ? u.color() : gui.plugin.settings().unionColor;
            var owners = t.ownersOfUnion(u);
            List<Component> lore = new ArrayList<>(gui.msg.list("ulist.lore", p("count", String.valueOf(u.members().size())),
                    p("owners", owners.isEmpty() ? gui.msg.plain("visits.no-owners") : t.namesOf(owners))));
            set(i - page * PAGE, Items.dye(rgb, gui.msg.c("ulist.name", p("name", u.name())), lore, false),
                    e -> gui.open(viewer, new UnionMenu(gui, viewer, u.id())));
        }

        navigation();
        set(51, Items.make(Material.PAPER, gui.msg.c("nav.page", p("page", String.valueOf(page + 1)), p("pages", String.valueOf(pages))),
                gui.msg.list("nav.page-lore", p("total", String.valueOf(list.size()))), false));
        if (page > 0) {
            set(52, Items.make(Material.SPECTRAL_ARROW, gui.msg.c("nav.prev"), null, false), e -> {
                page--;
                render();
            });
        }
        if (page + 1 < pages) {
            set(53, Items.make(Material.SPECTRAL_ARROW, gui.msg.c("nav.next"), null, false), e -> {
                page++;
                render();
            });
        }
    }
}
