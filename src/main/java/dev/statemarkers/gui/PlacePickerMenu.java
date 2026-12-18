package dev.statemarkers.gui;

import dev.statemarkers.config.Settings;
import dev.statemarkers.db.Database;
import dev.statemarkers.territory.Countries;
import dev.statemarkers.territory.Territory;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.text.Collator;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static dev.statemarkers.gui.Messages.p;

/**
 * A searchable, sortable list of countries (with their flag as icon). Used for
 *  - the leaderboard (step 1: pick a country or the wilderness),
 *  - the country lookup (all countries / search result / "my countries"),
 *  - the countries a player owns (profile).
 * Each entry shows BlueMap's "detail" text as lore (e.g. "189316 blocks"), plus owners and union.
 * Markers that share a display name are one country.
 */
final class PlacePickerMenu extends Menu {

    private static final int PAGE = 45;

    /** @param dbPlace the value stored in the history database for this place (the country's stable key) */
    record Place(String dbPlace, String name, long size, List<Component> lore, ItemStack icon, boolean wilderness) {}

    private enum Sort {
        NAME_ASC("top.sort-name-asc"), NAME_DESC("top.sort-name-desc"), SIZE_DESC("top.sort-size-desc"), SIZE_ASC("top.sort-size-asc");

        final String key;

        Sort(String key) {
            this.key = key;
        }
    }

    private Sort sort = Sort.NAME_ASC;
    private String query;
    private int page;
    private final boolean withWilderness;
    private final Consumer<Place> onPick;
    private final String clickKey;
    private final List<Place> places;

    /** The leaderboard picker. */
    PlacePickerMenu(Gui gui, Player viewer) {
        this(gui, viewer, "top.picker-title", k -> true, true, null,
                pl -> gui.open(viewer, new TopMenu(gui, viewer, pl)), "top.place-click");
    }

    PlacePickerMenu(Gui gui, Player viewer, String titleKey, Predicate<String> filter, boolean withWilderness,
                    String initialQuery, Consumer<Place> onPick, String clickKey) {
        super(gui, viewer, 6, gui.msg.c(titleKey));
        this.withWilderness = withWilderness;
        this.query = initialQuery;
        this.onPick = onPick;
        this.clickKey = clickKey;
        this.places = collect(gui).stream().filter(pl -> filter.test(pl.dbPlace())).toList();
        render();
    }

    /** Builds the list from the loaded markers (cheap: no database involved). */
    static List<Place> collect(Gui gui) {
        Territory t = gui.plugin.territory();
        List<Place> out = new ArrayList<>();
        for (Countries.Info info : t.infos().values()) {
            List<Component> lore = new ArrayList<>();
            for (String line : info.detailLines()) lore.add(gui.msg.c("top.detail-line", p("line", line)));
            Set<UUID> owners = t.owners(info.key());
            if (!owners.isEmpty()) lore.add(gui.msg.c("top.owners-line", p("owners", t.namesOf(owners))));
            Territory.Union union = t.unionOf(info.key());
            if (union != null) lore.add(gui.msg.c("top.union-line", p("union", union.name())));
            out.add(new Place(info.key(), t.displayName(info.key()), info.size(), lore, t.iconOf(info.key()), false));
        }
        return out;
    }

    private Place wilderness() {
        List<Component> lore = new ArrayList<>(gui.msg.list("place.wilderness-lore"));
        return new Place(Database.WILDERNESS, gui.msg.plain("place.wilderness-name"), -1, lore,
                new ItemStack(gui.plugin.settings().wildernessIcon), true);
    }

    private List<Place> visible() {
        String q = query == null ? null : query.toLowerCase(Locale.ROOT);
        List<Place> list = new ArrayList<>();
        for (Place pl : places) {
            if (q == null || pl.name().toLowerCase(Locale.ROOT).contains(q)) list.add(pl);
        }
        Collator collator = Collator.getInstance();
        Comparator<Place> byName = (a, b) -> collator.compare(a.name(), b.name());
        switch (sort) {
            case NAME_ASC -> list.sort(byName);
            case NAME_DESC -> list.sort(byName.reversed());
            case SIZE_DESC -> list.sort(Comparator.comparingLong(Place::size).reversed().thenComparing(byName));
            case SIZE_ASC -> list.sort(Comparator.comparingLong(Place::size).thenComparing(byName));
        }
        if (withWilderness) {
            Place w = wilderness();
            if (q == null || w.name().toLowerCase(Locale.ROOT).contains(q)) list.add(0, w); // always first
        }
        return list;
    }

    private void render() {
        List<Place> list = visible();
        int pages = Math.max(1, (list.size() + PAGE - 1) / PAGE);
        if (page >= pages) page = pages - 1;

        clearRange(0, 44);
        if (list.isEmpty()) {
            set(22, Items.make(Material.BARRIER, gui.msg.c("nav.no-results"), gui.msg.list("nav.no-results-lore"), false));
        }
        int from = page * PAGE;
        for (int i = from; i < Math.min(list.size(), from + PAGE); i++) {
            Place pl = list.get(i);
            List<Component> full = new ArrayList<>(pl.lore());
            full.addAll(gui.msg.list(clickKey));
            set(i - from, Items.make(pl.icon(), gui.msg.c("top.place-name", p("place", pl.name())), full, false), e -> onPick.accept(pl));
        }

        navigation();
        List<Component> sortLore = new ArrayList<>();
        for (Sort option : Sort.values()) {
            sortLore.add(gui.msg.c(option == sort ? "top.sort-line-on" : "top.sort-line-off", p("label", gui.msg.plain(option.key))));
        }
        sortLore.addAll(gui.msg.list("top.sort-hint"));
        set(48, Items.make(Material.COMPARATOR, gui.msg.c("top.sort"), sortLore, false), e -> {
            Sort[] all = Sort.values();
            sort = all[(sort.ordinal() + (e.getClick().isRightClick() ? all.length - 1 : 1)) % all.length];
            page = 0;
            render();
        });
        set(49, Items.make(Material.SPYGLASS, gui.msg.c("top.search"),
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
