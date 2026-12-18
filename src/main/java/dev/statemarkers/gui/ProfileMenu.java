package dev.statemarkers.gui;

import dev.statemarkers.db.Rows;
import dev.statemarkers.territory.Territory;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.Set;
import java.util.UUID;

import static dev.statemarkers.gui.Messages.p;

/**
 * A player's profile - purely informational. Territory numbers come from memory, visit numbers from the database.
 * Claimed area = size of the countries the player OWNS (trusted does not count).
 * The visit log button and the border-violation count are only shown to the player themself and to admins.
 */
final class ProfileMenu extends Menu {

    private final UUID target;
    private final String targetName;

    ProfileMenu(Gui gui, Player viewer, UUID target, String targetName) {
        super(gui, viewer, 6, gui.msg.c("profile.title", p("player", targetName)));
        this.target = target;
        this.targetName = targetName;
    }

    @Override
    protected void onOpen() {
        navigation();
        showLoading();
        load(gui.plugin.database().profile(target, System.currentTimeMillis()), this::render);
    }

    /** name = profile.<key>, lore = profile.<key>-lore */
    private void info(int slot, Material icon, String key, TagResolver... ph) {
        set(slot, Items.make(icon, gui.msg.c("profile." + key, ph), gui.msg.list("profile." + key + "-lore", ph), false));
    }

    private static String list(Set<String> names, int max) {
        if (names.isEmpty()) return "-";
        StringBuilder sb = new StringBuilder();
        int i = 0;
        for (String n : names) {
            if (i > 0) sb.append(", ");
            if (i++ >= max) {
                sb.append("... +").append(names.size() - max);
                break;
            }
            sb.append(n);
        }
        return sb.toString();
    }

    private void render(Rows.Stats st) {
        Territory t = gui.plugin.territory();
        var s = gui.plugin.settings();
        boolean privileged = gui.isAdmin(viewer) || viewer.getUniqueId().equals(target);
        clearRange(0, 44);
        navigation();

        Player online = Bukkit.getPlayer(target);
        TagResolver status = p("status", gui.msg.plain(online != null ? "profile.online" : "profile.offline"));
        set(4, Items.head(target, gui.msg.c("profile.head", p("player", targetName)),
                gui.msg.list("profile.head-lore", status, p("first", st.visits() == 0 ? "-" : Fmt.date(s, st.firstSeen())))));

        Set<String> owned = t.ownedBy(target);
        Set<String> trusted = t.trustedIn(target);
        info(20, Material.GRASS_BLOCK, "area", p("area", Fmt.number(t.claimedArea(target))), p("owned", String.valueOf(owned.size())));
        set(21, Items.make(Material.WHITE_BANNER, gui.msg.c("profile.owned", p("count", String.valueOf(owned.size()))),
                gui.msg.list("profile.owned-lore", p("list", list(owned, 8))), false), e -> {
            if (owned.isEmpty()) return;
            gui.open(viewer, new PlacePickerMenu(gui, viewer, "profile.owned-title", owned::contains, false, null, place -> {
                if (t.canViewLog(viewer, place.dbPlace())) gui.open(viewer, new VisitListMenu(gui, viewer, place.dbPlace()));
                else viewer.sendMessage(gui.msg.c("visits.no-access"));
            }, "profile.owned-click"));
        });
        info(22, Material.EMERALD, "trusted", p("count", String.valueOf(trusted.size())), p("list", list(trusted, 8)));
        Set<String> unions = t.unionsOf(target);
        info(23, Material.LIGHT_BLUE_BANNER, "unions", p("count", String.valueOf(unions.size())), p("list", list(unions, 8)));

        info(29, Material.CLOCK, "time", p("countries", Fmt.duration(st.countryMs())), p("wilderness", Fmt.duration(st.wildernessMs())));
        String top = st.topPlace() == null ? "-" : t.displayName(st.topPlace());
        info(30, Material.COMPASS, "visited", p("count", String.valueOf(st.countriesVisited())), p("top", top),
                p("toptime", Fmt.duration(st.topPlaceMs())));
        info(31, Material.BOOK, "visits", p("count", String.valueOf(st.visits())), p("longest", Fmt.duration(st.longestMs())));
        if (privileged) {
            info(32, Material.RED_CONCRETE, "violations", p("count", String.valueOf(st.forbiddenEntries())));
            set(33, Items.make(Material.WRITABLE_BOOK, gui.msg.c("profile.log"), gui.msg.list("profile.log-lore"), false),
                    e -> gui.open(viewer, new VisitListMenu(gui, viewer, target, targetName)));
        }
    }
}
