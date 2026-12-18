package dev.statemarkers.gui;

import dev.statemarkers.config.Settings;
import dev.statemarkers.db.Rows;
import dev.statemarkers.region.Region;
import dev.statemarkers.territory.Territory;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static dev.statemarkers.gui.Messages.p;
import static dev.statemarkers.gui.Messages.pf;

/**
 * The visit log: one block per stay in a country, with entry and exit time.
 * Three flavours:
 *  - one player's visits (admins: anybody's; everybody else: only their own),
 *  - everybody's visits (admins only),
 *  - ONE COUNTRY's visits - admins, owners and trusted players of that country.
 * Filters: time frame, country name, player name, forbidden entries (all / only / except); newest or oldest first.
 *
 * Layout: rows 1-4 = visits (36 per page), row 5 = filters, row 6 = navigation.
 */
final class VisitListMenu extends Menu {

    private static final int PAGE = 36;
    private static final int F_PLAYER = 37, F_TIME = 38, F_COUNTRY = 39, F_FORBID = 40, F_ORDER = 41, F_ADMIN = 43;

    private final String country;      // null = not a country log
    private UUID player;               // null = everybody (global list, or country log without player filter)
    private String playerName;
    private String placeQuery;
    private int frame;                 // 0 = all time, n = settings.timeFrames.get(n - 1)
    private int forbidMode = Rows.FORBID_ALL;
    private boolean newestFirst;
    private int page;
    private Rows.Page<Rows.Visit> data;

    /** One player's log (or, for admins with player == null, the global list). */
    VisitListMenu(Gui gui, Player viewer, UUID player, String playerName) {
        super(gui, viewer, 6, title(gui, viewer, player, playerName));
        boolean admin = gui.isAdmin(viewer);
        this.country = null;
        this.player = admin ? player : viewer.getUniqueId(); // a non-admin can never leave their own data
        this.playerName = admin ? playerName : viewer.getName();
        this.newestFirst = gui.plugin.settings().lookupNewestFirst;
    }

    /** One country's log. Access is checked here and again on every refresh. */
    VisitListMenu(Gui gui, Player viewer, String country) {
        super(gui, viewer, 6, gui.msg.c("visits.title-country", p("country", gui.plugin.territory().displayName(country))));
        this.country = country;
        this.player = null;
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

    private boolean countryAccess() {
        return country != null && gui.plugin.territory().canViewLog(viewer, country);
    }

    private void refresh() {
        Settings s = gui.plugin.settings();
        clearRange(0, 35);
        if (country != null) {
            if (!countryAccess()) { // e.g. removed from the trusted list while the menu was open
                renderFooter();
                set(22, Items.make(Material.BARRIER, gui.msg.c("visits.no-access"), gui.msg.list("visits.no-access-lore"), false));
                return;
            }
        } else if (!isAdmin()) { // e.g. permission removed while the menu was open
            player = viewer.getUniqueId();
            playerName = viewer.getName();
        }
        showLoading();
        renderFooter();

        long since = frame == 0 ? 0 : System.currentTimeMillis() - s.timeFrames.get(frame - 1).ms();
        boolean wildernessMatches = country == null && placeQuery != null
                && gui.msg.plain("place.wilderness-name").toLowerCase().contains(placeQuery.toLowerCase());
        var query = new Rows.VisitQuery(player, country == null ? placeQuery : null, country, wildernessMatches,
                country == null && !s.lookupShowWilderness, forbidMode, since, newestFirst, page * PAGE, PAGE);
        load(gui.plugin.database().visits(query), result -> {
            data = result;
            renderContent();
            renderFooter();
        });
    }

    private void renderContent() {
        clearRange(0, 35);
        if (data.rows().isEmpty()) {
            set(22, Items.make(Material.BARRIER, gui.msg.c("nav.no-results"), gui.msg.list("nav.no-results-lore"), false));
            return;
        }
        int slot = 0;
        for (Rows.Visit v : data.rows()) {
            set(slot++, visitItem(v), e -> gui.open(viewer, new VisitDetailsMenu(gui, viewer, v)));
        }
    }

    private ItemStack visitItem(Rows.Visit v) {
        Settings s = gui.plugin.settings();
        Territory t = gui.plugin.territory();
        long now = System.currentTimeMillis();

        String shown = v.isWilderness() ? gui.msg.plain("place.wilderness-name") : t.displayName(v.place());
        ItemStack icon = new ItemStack(s.wildernessIcon);
        if (!v.isWilderness()) {
            Region r = gui.plugin.index().byDbKey(v.regionKey());
            icon = r != null && s.overrideIconOf(r) != null ? new ItemStack(s.overrideIconOf(r)) : t.iconOf(v.place());
        }
        Component name;
        if (v.isWilderness()) name = gui.msg.c("place.wilderness-name");
        else name = gui.msg.c(v.forbidden() ? "visits.item-name-forbidden" : "visits.item-name", p("place", shown));

        TagResolver exit = v.isOpen() ? pf("exit", gui.msg.raw("visits.still-inside")) : p("exit", Fmt.date(s, v.exitTime()));
        TagResolver[] ph = {p("player", v.playerName()), p("place", shown), p("enter", Fmt.date(s, v.enterTime())),
                exit, p("duration", Fmt.duration(v.durationMs(now)))};

        List<Component> lore = new ArrayList<>();
        if (player == null) lore.addAll(gui.msg.list("visits.lore-player", ph)); // lists without a player filter also say WHO
        if (v.forbidden()) lore.addAll(gui.msg.list("visits.lore-forbidden"));
        lore.addAll(gui.msg.list("visits.lore", ph));
        return Items.make(icon, name, lore, v.isOpen() || v.forbidden());
    }

    private void renderFooter() {
        Settings s = gui.plugin.settings();
        Territory t = gui.plugin.territory();
        navigation();
        fillRange(36, 44);
        int total = data == null ? 0 : data.total();
        int pages = Math.max(1, (total + PAGE - 1) / PAGE);

        // player filter (admins in player/global lists, everybody with access in a country log; right-click removes it)
        if (country != null ? countryAccess() : isAdmin()) {
            boolean filtered = player != null;
            set(F_PLAYER, Items.make(Material.PLAYER_HEAD, gui.msg.c("visits.player-filter"),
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

        // time frame - click cycles forward, right-click backwards
        List<Component> frames = new ArrayList<>();
        frames.add(gui.msg.c(frame == 0 ? "visits.frame-line-on" : "visits.frame-line-off", p("label", gui.msg.plain("visits.frame-all"))));
        for (int i = 0; i < s.timeFrames.size(); i++) {
            frames.add(gui.msg.c(frame == i + 1 ? "visits.frame-line-on" : "visits.frame-line-off",
                    p("label", gui.msg.plain("visits.frame-last", p("value", s.timeFrames.get(i).label())))));
        }
        frames.addAll(gui.msg.list("visits.frame-hint"));
        set(F_TIME, Items.make(Material.CLOCK, gui.msg.c("visits.frame"), frames, frame != 0), e -> {
            int options = s.timeFrames.size() + 1;
            frame = (frame + (e.getClick().isRightClick() ? options - 1 : 1)) % options;
            page = 0;
            refresh();
        });

        if (country == null) {
            // country search - click to type, right-click to clear
            set(F_COUNTRY, Items.make(Material.SPYGLASS, gui.msg.c("visits.search"),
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
        } else {
            Territory.Country c = t.existing(country);
            String owners = c == null || c.owners().isEmpty() ? gui.msg.plain("visits.no-owners") : t.namesOf(c.owners());
            set(F_COUNTRY, Items.make(t.iconOf(country), gui.msg.c("top.place-name", p("place", t.displayName(country))),
                    gui.msg.list("visits.country-lore", p("owners", owners)), false));
        }

        // forbidden filter: all / only forbidden / except forbidden
        List<Component> forbid = new ArrayList<>();
        String[] labels = {"visits.forbid-all", "visits.forbid-only", "visits.forbid-except"};
        for (int i = 0; i < labels.length; i++) {
            forbid.add(gui.msg.c(forbidMode == i ? "visits.frame-line-on" : "visits.frame-line-off", p("label", gui.msg.plain(labels[i]))));
        }
        forbid.addAll(gui.msg.list("visits.frame-hint"));
        set(F_FORBID, Items.make(Material.RED_CONCRETE, gui.msg.c("visits.forbid"), forbid, forbidMode != Rows.FORBID_ALL), e -> {
            forbidMode = (forbidMode + (e.getClick().isRightClick() ? 2 : 1)) % 3;
            page = 0;
            refresh();
        });

        // order
        set(F_ORDER, Items.make(Material.COMPARATOR, gui.msg.c("visits.sort"),
                gui.msg.list(newestFirst ? "visits.sort-lore-newest" : "visits.sort-lore-oldest"), false), e -> {
            newestFirst = !newestFirst;
            page = 0;
            refresh();
        });

        // country administration (country log, owner / trusted / admin)
        if (countryAccess()) {
            set(F_ADMIN, Items.make(Material.COMMAND_BLOCK, gui.msg.c("visits.admin"), gui.msg.list("visits.admin-lore"), false),
                    e -> gui.open(viewer, new CountryAdminMenu(gui, viewer, country)));
        }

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
