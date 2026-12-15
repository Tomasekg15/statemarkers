package dev.statemarkers.gui;

import dev.statemarkers.db.Rows;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import static dev.statemarkers.gui.Messages.p;

/** Admin only: pick one of the players that have history. Search by name, sort by name or by last seen. */
final class PlayerPickerMenu extends Menu {

    private static final int PAGE = 45;

    private String query;
    private boolean byName = true;
    private int page;
    private Rows.Page<Rows.Player> data;

    PlayerPickerMenu(Gui gui, Player viewer) {
        super(gui, viewer, 6, gui.msg.c("players.title"));
    }

    @Override
    protected void onOpen() {
        refresh();
    }

    private void refresh() {
        clearRange(0, 44);
        showLoading();
        renderFooter();
        load(gui.plugin.database().players(query, byName, page * PAGE, PAGE), result -> {
            data = result;
            renderContent();
            renderFooter();
        });
    }

    private void renderContent() {
        clearRange(0, 44);
        if (data.rows().isEmpty()) {
            set(22, Items.make(Material.BARRIER, gui.msg.c("nav.no-results"), gui.msg.list("nav.no-results-lore"), false));
            return;
        }
        var settings = gui.plugin.settings();
        int slot = 0;
        for (Rows.Player pl : data.rows()) {
            var lore = gui.msg.list("players.lore",
                    p("visits", String.valueOf(pl.visits())), p("last-seen", Fmt.date(settings, pl.lastSeen())));
            set(slot++, Items.head(pl.uuid(), gui.msg.c("players.name", p("player", pl.name())), lore),
                    e -> gui.open(viewer, new VisitListMenu(gui, viewer, pl.uuid(), pl.name())));
        }
    }

    private void renderFooter() {
        navigation();
        int pages = Math.max(1, (data == null ? 0 : data.total() + PAGE - 1) / PAGE);
        set(48, Items.make(Material.COMPARATOR, gui.msg.c("players.sort"),
                gui.msg.list(byName ? "players.sort-lore-name" : "players.sort-lore-seen"), false), e -> {
            byName = !byName;
            page = 0;
            refresh();
        });
        set(49, Items.make(Material.SPYGLASS, gui.msg.c("players.search"),
                gui.msg.list(query == null ? "players.search-lore" : "players.search-lore-active", p("query", query == null ? "" : query)), query != null), e -> {
            if (e.getClick().isRightClick() && query != null) {
                query = null;
                page = 0;
                refresh();
            } else {
                gui.prompt(viewer, "prompt.player", text -> {
                    query = text.isBlank() ? null : text;
                    page = 0;
                    refresh();
                });
            }
        });
        set(51, Items.make(Material.PAPER, gui.msg.c("nav.page", p("page", String.valueOf(page + 1)), p("pages", String.valueOf(pages))),
                gui.msg.list("nav.page-lore", p("total", String.valueOf(data == null ? 0 : data.total()))), false));
        if (page > 0) {
            set(52, Items.make(Material.SPECTRAL_ARROW, gui.msg.c("nav.prev"), null, false), e -> {
                page--;
                refresh();
            });
        }
        if (data != null && (page + 1) * PAGE < data.total()) {
            set(53, Items.make(Material.SPECTRAL_ARROW, gui.msg.c("nav.next"), null, false), e -> {
                page++;
                refresh();
            });
        }
    }
}
