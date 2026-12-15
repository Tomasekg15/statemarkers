package dev.statemarkers.gui;

import dev.statemarkers.config.Settings;
import dev.statemarkers.db.Database;
import dev.statemarkers.db.Rows;
import dev.statemarkers.region.Region;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static dev.statemarkers.gui.Messages.p;
import static dev.statemarkers.gui.Messages.pf;

/**
 * The visit log: one block per stay in a country, with entry and exit time.
 * Shows one player's visits, or (admins only) everybody's.
 * Filters: time frame, country name, (global view) player name; sorted newest or oldest first.
 */
final class VisitListMenu extends Menu {

    private static final int PAGE = 45;

    private UUID player;           // null = global list
    private String playerName;
    private String placeQuery;
    private int frame;             // 0 = all time, n = settings.timeFrames.get(n - 1)
    private boolean newestFirst;
    private int page;
    private Rows.Page<Rows.Visit> data;

    VisitListMenu(Gui gui, Player viewer, UUID player, String playerName) {
        super(gui, viewer, 6, title(gui, viewer, player, playerName));
        boolean admin = gui.isAdmin(viewer);
        this.player = admin ? player : viewer.getUniqueId(); // a non-admin can never leave their own data
        this.playerName = admin ? playerName : viewer.getName();
        this.newestFirst = gui.plugin.settings().lookupNewestFirst;
    }

    private static Component title(Gui gui, Player viewer, UUID player, String name) {
        boolean global = player == null && gui.isAdmin(viewer);
        return global ? gui.msg.c("visits.title-global") : gui.msg.c("visits.title-player", p("player", name == null ? viewer.getName() : name));
    }

    @Override
    protected void onOpen() {
        refresh();
    }

    private boolean isAdmin() {
        return gui.isAdmin(viewer);
    }

    private void refresh() {
        Settings s = gui.plugin.settings();
        if (!isAdmin()) { // e.g. permission removed while the menu was open
            player = viewer.getUniqueId();
            playerName = viewer.getName();
        }
        clearRange(0, 44);
        showLoading();
        renderFooter();

        long since = frame == 0 ? 0 : System.currentTimeMillis() - s.timeFrames.get(frame - 1).ms();
        boolean wildernessMatches = placeQuery != null
                && gui.msg.plain("place.wilderness-name").toLowerCase().contains(placeQuery.toLowerCase());
        var query = new Rows.VisitQuery(player, placeQuery, wildernessMatches, !s.lookupShowWilderness,
                since, newestFirst, page * PAGE, PAGE);
        load(gui.plugin.database().visits(query), result -> {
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
        int slot = 0;
        for (Rows.Visit v : data.rows()) {
            set(slot++, visitItem(v), e -> gui.open(viewer, new VisitDetailsMenu(gui, viewer, v)));
        }
    }

    private org.bukkit.inventory.ItemStack visitItem(Rows.Visit v) {
        Settings s = gui.plugin.settings();
        long now = System.currentTimeMillis();

        Material icon = s.wildernessIcon;
        if (!v.isWilderness()) {
            Region r = gui.plugin.index().byDbKey(v.regionKey());
            icon = r != null ? s.iconOf(r) : s.regionIcon;
        }
        Component name = v.isWilderness() ? gui.msg.c("place.wilderness-name") : gui.msg.c("visits.item-name", p("place", v.place()));

        TagResolver exit = v.isOpen() ? pf("exit", gui.msg.raw("visits.still-inside")) : p("exit", Fmt.date(s, v.exitTime()));
        TagResolver[] ph = {p("player", v.playerName()), p("place", v.place()), p("enter", Fmt.date(s, v.enterTime())),
                exit, p("duration", Fmt.duration(v.durationMs(now)))};

        List<Component> lore = new ArrayList<>();
        if (player == null) lore.addAll(gui.msg.list("visits.lore-player", ph)); // the global list also says WHO
        lore.addAll(gui.msg.list("visits.lore", ph));
        return Items.make(icon, name, lore, v.isOpen());
    }

    private void renderFooter() {
        Settings s = gui.plugin.settings();
        navigation();
        int total = data == null ? 0 : data.total();
        int pages = Math.max(1, (total + PAGE - 1) / PAGE);

        // 47: pick another player (admins, global list only; right-click removes the player filter)
        if (isAdmin()) {
            boolean filtered = player != null;
            set(47, Items.make(Material.PLAYER_HEAD, gui.msg.c("visits.player-filter"),
                    gui.msg.list(filtered ? "visits.player-filter-lore-active" : "visits.player-filter-lore",
                            p("player", playerName == null ? "" : playerName)), filtered), e -> {
                if (e.getClick().isRightClick()) {
                    if (player != null) {
                        player = null;
                        playerName = null;
                        page = 0;
                        refresh();
                    }
                } else {
                    gui.prompt(viewer, "prompt.player", text ->
                            load(gui.plugin.database().findPlayer(text.trim()), found -> {
                                if (found.isPresent()) {
                                    player = found.get().uuid();
                                    playerName = found.get().name();
                                    page = 0;
                                    refresh();
                                } else {
                                    viewer.sendMessage(gui.msg.c("cmd.player-not-found", p("name", text)));
                                }
                            }));
                }
            });
        }

        // 48: time frame - click cycles forward, right-click backwards
        List<Component> frames = new ArrayList<>();
        frames.add(gui.msg.c(frame == 0 ? "visits.frame-line-on" : "visits.frame-line-off", p("label", gui.msg.plain("visits.frame-all"))));
        for (int i = 0; i < s.timeFrames.size(); i++) {
            frames.add(gui.msg.c(frame == i + 1 ? "visits.frame-line-on" : "visits.frame-line-off",
                    p("label", gui.msg.plain("visits.frame-last", p("value", s.timeFrames.get(i).label())))));
        }
        frames.addAll(gui.msg.list("visits.frame-hint"));
        set(48, Items.make(Material.CLOCK, gui.msg.c("visits.frame"), frames, frame != 0), e -> {
            int options = s.timeFrames.size() + 1;
            frame = (frame + (e.getClick().isRightClick() ? options - 1 : 1)) % options;
            page = 0;
            refresh();
        });

        // 49: country search - click to type, right-click to clear
        set(49, Items.make(Material.SPYGLASS, gui.msg.c("visits.search"),
                gui.msg.list(placeQuery == null ? "visits.search-lore" : "visits.search-lore-active", p("query", placeQuery == null ? "" : placeQuery)),
                placeQuery != null), e -> {
            if (e.getClick().isRightClick() && placeQuery != null) {
                placeQuery = null;
                page = 0;
                refresh();
            } else {
                gui.prompt(viewer, "prompt.place", text -> {
                    placeQuery = text.isBlank() ? null : text;
                    page = 0;
                    refresh();
                });
            }
        });

        // 50: order
        set(50, Items.make(Material.COMPARATOR, gui.msg.c("visits.sort"),
                gui.msg.list(newestFirst ? "visits.sort-lore-newest" : "visits.sort-lore-oldest"), false), e -> {
            newestFirst = !newestFirst;
            page = 0;
            refresh();
        });

        set(51, Items.make(Material.PAPER, gui.msg.c("nav.page", p("page", String.valueOf(page + 1)), p("pages", String.valueOf(pages))),
                gui.msg.list("nav.page-lore", p("total", String.valueOf(total))), false));
        if (page > 0) {
            set(52, Items.make(Material.SPECTRAL_ARROW, gui.msg.c("nav.prev"), null, false), e -> {
                page--;
                refresh();
            });
        }
        if (data != null && (page + 1) * PAGE < total) {
            set(53, Items.make(Material.SPECTRAL_ARROW, gui.msg.c("nav.next"), null, false), e -> {
                page++;
                refresh();
            });
        }
    }
}
