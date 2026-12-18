package dev.statemarkers.gui;

import dev.statemarkers.config.Settings;
import dev.statemarkers.db.Rows;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import static dev.statemarkers.gui.Messages.p;

/**
 * Details of one visit:   [ entered ]   [ clock: time spent ]   [ left ]
 * For a visit that is still going on the clock counts up live.
 * A forbidden entry (the player was on the country's forbidden list) shows an enchanted red concrete block below.
 */
final class VisitDetailsMenu extends Menu {

    private static final int INFO = 4, ENTER = 11, CLOCK = 13, EXIT = 15, FORBIDDEN = 22;

    private final Rows.Visit visit;

    VisitDetailsMenu(Gui gui, Player viewer, Rows.Visit visit) {
        super(gui, viewer, 3, visit.isWilderness() ? gui.msg.c("place.wilderness-name")
                : gui.msg.c("details.title", p("place", gui.plugin.territory().displayName(visit.place()))));
        this.visit = visit;
        render();
    }

    private String shownPlace() {
        return visit.isWilderness() ? gui.msg.plain("place.wilderness-name") : gui.plugin.territory().displayName(visit.place());
    }

    private void render() {
        Settings s = gui.plugin.settings();
        fillRange(0, 26);

        TagResolver[] ph = {p("player", visit.playerName()), p("place", shownPlace())};
        set(INFO, Items.head(visit.uuid(), gui.msg.c("details.info", ph), gui.msg.list("details.info-lore", ph)));
        set(ENTER, Items.make(Material.LIME_CONCRETE, gui.msg.c("details.enter"),
                gui.msg.list("details.enter-lore", p("time", Fmt.date(s, visit.enterTime()))), false));
        set(EXIT, visit.isOpen()
                ? Items.make(Material.YELLOW_CONCRETE, gui.msg.c("details.exit-open"), gui.msg.list("details.exit-open-lore"), true)
                : Items.make(Material.RED_CONCRETE, gui.msg.c("details.exit"),
                gui.msg.list("details.exit-lore", p("time", Fmt.date(s, visit.exitTime()))), false));
        if (visit.forbidden()) {
            set(FORBIDDEN, Items.make(Material.RED_CONCRETE, gui.msg.c("details.forbidden"), gui.msg.list("details.forbidden-lore", ph), true));
        }
        renderClock();

        int row = footerStart();
        set(row, Items.make(Material.ARROW, gui.msg.c("nav.back"), gui.msg.list("nav.back-lore"), false), e -> gui.back(viewer));
        set(row + 1, Items.make(Material.OAK_DOOR, gui.msg.c("nav.home"), gui.msg.list("nav.home-lore"), false), e -> gui.home(viewer));
    }

    private void renderClock() {
        long ms = visit.durationMs(System.currentTimeMillis());
        set(CLOCK, Items.make(Material.CLOCK, gui.msg.c("details.clock", p("duration", Fmt.duration(ms))),
                gui.msg.list(visit.isOpen() ? "details.clock-lore-open" : "details.clock-lore"), visit.isOpen()));
    }

    @Override
    protected void tick() {
        if (visit.isOpen()) renderClock();
    }
}
