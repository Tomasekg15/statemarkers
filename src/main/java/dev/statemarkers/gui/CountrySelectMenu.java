package dev.statemarkers.gui;

import dev.statemarkers.territory.Countries;
import dev.statemarkers.territory.Territory;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.text.Collator;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static dev.statemarkers.gui.Messages.p;

/** Pick several countries: click toggles (selected ones glow), "Done" hands the selection back. Searchable and paged. */
final class CountrySelectMenu extends Menu {

    private static final int PAGE = 45;

    private final Set<String> selected;
    private final Consumer<Set<String>> onDone;
    private final List<String> keys = new ArrayList<>();
    private String query;
    private int page;

    /** @param available which countries may be chosen at all */
    CountrySelectMenu(Gui gui, Player viewer, Set<String> preselected, Predicate<String> available, Consumer<Set<String>> onDone) {
        super(gui, viewer, 6, gui.msg.c("select.title"));
        this.selected = new LinkedHashSet<>(preselected);
        this.onDone = onDone;
        Territory t = gui.plugin.territory();
        for (Countries.Info info : t.infos().values()) if (available.test(info.key())) keys.add(info.key());
        Collator collator = Collator.getInstance();
        keys.sort((a, b) -> collator.compare(t.displayName(a), t.displayName(b)));
        render();
    }

    private void render() {
        Territory t = gui.plugin.territory();
        List<String> list = new ArrayList<>();
        for (String k : keys) {
            if (query == null || t.displayName(k).toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))) list.add(k);
        }
        int pages = Math.max(1, (list.size() + PAGE - 1) / PAGE);
        if (page >= pages) page = pages - 1;

        clearRange(0, 44);
        if (list.isEmpty()) set(22, Items.make(Material.BARRIER, gui.msg.c("nav.no-results"), gui.msg.list("nav.no-results-lore"), false));
        for (int i = page * PAGE; i < Math.min(list.size(), (page + 1) * PAGE); i++) {
            String key = list.get(i);
            boolean on = selected.contains(key);
            set(i - page * PAGE, Items.make(t.iconOf(key), gui.msg.c(on ? "select.item-on" : "select.item-off", p("place", t.displayName(key))),
                    gui.msg.list(on ? "select.item-on-lore" : "select.item-off-lore"), on), e -> {
                if (!selected.remove(key)) selected.add(key);
                render();
            });
        }

        navigation();
        set(48, Items.make(Material.SPYGLASS, gui.msg.c("top.search"),
                gui.msg.list(query == null ? "top.search-lore" : "top.search-lore-active", p("query", query == null ? "" : query)), query != null), e -> {
            if (e.getClick().isRightClick() && query != null) {
                query = null;
                page = 0;
                render();
            } else {
                gui.prompt(viewer, "prompt.place", text -> {
                    query = text.isBlank() ? null : text;
                    page = 0;
                    render();
                });
            }
        });
        set(49, Items.make(Material.LIME_CONCRETE, gui.msg.c("select.done", p("count", String.valueOf(selected.size()))),
                gui.msg.list("select.done-lore"), true), e -> {
            onDone.accept(new LinkedHashSet<>(selected));
            gui.back(viewer);
        });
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
