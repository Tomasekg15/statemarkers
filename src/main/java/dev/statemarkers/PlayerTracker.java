package dev.statemarkers;

import dev.statemarkers.config.Settings;
import dev.statemarkers.db.Database;
import dev.statemarkers.region.Region;
import dev.statemarkers.region.RegionIndex;
import dev.statemarkers.territory.Territory;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The heart of the plugin: one repeating task that checks every online player.
 *
 * Why a timer and not PlayerMoveEvent? PlayerMoveEvent fires many times per second per player (even when
 * only the head turns). A timer every N ticks (default 10 = twice a second) costs the same no matter how
 * much people move, and N is configurable. On top of that, a player who is still in the same block
 * costs almost nothing: we compare four numbers and move on.
 *
 * Every change is (1) written to the history database (flagged if the player is on the country's forbidden list)
 * and (2) announced according to the player's own mode. "No region" is a place too (the wilderness), so the
 * history has no gaps.
 */
final class PlayerTracker implements Listener {

    private final StateMarkersPlugin plugin;
    private final Map<UUID, PlayerState> states = new HashMap<>();
    private final Location scratch = new Location(null, 0, 0, 0); // reused, so no allocation per player per tick
    private BukkitTask task;

    PlayerTracker(StateMarkersPlugin plugin) {
        this.plugin = plugin;
    }

    void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, plugin.settings().checkIntervalTicks);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /** Server stopping: close every open visit (the database layer flushes before the file is closed). */
    void shutdown() {
        stop();
        Settings s = plugin.settings();
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, PlayerState> e : states.entrySet()) {
            PlayerState st = e.getValue();
            st.hideBar(Bukkit.getPlayer(e.getKey()));
            if (st.initialised) plugin.database().endVisit(e.getKey(), now, minMs(s));
        }
        states.clear();
    }

    /** New markers were loaded: re-learn where everybody stands without spamming messages. */
    void onReload() {
        for (PlayerState st : states.values()) st.resetAfterReload();
    }

    private static long minMs(Settings s) {
        return s.minVisitSeconds * 1000L;
    }

    private void tick() {
        Settings s = plugin.settings();
        RegionIndex index = plugin.index();
        Database db = plugin.database();
        Territory territory = plugin.territory();
        long now = System.currentTimeMillis();

        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerState st = states.computeIfAbsent(p.getUniqueId(), id -> new PlayerState());

            // 0) spectators / disabled worlds are not tracked: end the visit, resume quietly when they come back
            boolean untracked = s.ignoredGameModes.contains(p.getGameMode());
            World world = null;
            if (!untracked) {
                p.getLocation(scratch);
                world = scratch.getWorld();
                if (world == null) continue;
                untracked = s.disabledWorlds.contains(world.getName());
            }
            if (untracked) {
                if (st.initialised) {
                    db.endVisit(p.getUniqueId(), now, minMs(s));
                    st.initialised = false;
                    st.current = null;
                    st.hasPos = false;
                    st.hasPending = false;
                    st.resumeQuietly = true;
                }
                continue;
            }

            int bx = scratch.getBlockX(), by = scratch.getBlockY(), bz = scratch.getBlockZ();

            // 1) same block as last time? then the answer cannot have changed
            Region found;
            boolean sameSpot = st.hasPos && st.world == world && st.bx == bx && st.bz == bz && (!s.respectY || st.by == by);
            if (sameSpot) {
                if (!st.hasPending) continue; // nothing to do at all (the common case)
                found = st.lastFound;
            } else {
                found = index.find(world.getName(), scratch.getX(), scratch.getY(), scratch.getZ(), s.respectY);
                st.hasPos = true;
                st.world = world;
                st.bx = bx;
                st.by = by;
                st.bz = bz;
                st.lastFound = found;
            }

            // 2) after a reload, just adopt the new state quietly (the open visit simply continues)
            if (st.silent) {
                st.silent = false;
                st.current = found;
                st.hasPending = false;
                continue;
            }

            // 3) first time we see this player (login, or back from an untracked state): open their first visit
            if (!st.initialised) {
                st.initialised = true;
                st.current = found;
                boolean forbidden = found != null && territory.isForbidden(p.getUniqueId(), s.nameOf(found));
                db.upsertPlayer(p.getUniqueId(), p.getName(), now);
                db.startVisit(p.getUniqueId(), placeOf(s, found), keyOf(found), now, forbidden);
                boolean quiet = st.resumeQuietly;
                st.resumeQuietly = false;
                if (found != null && !quiet) {
                    if (s.notifyOnJoin) announce(p, st, s, null, found);
                    territory.afterEnter(p, found, forbidden, s.notifyOnJoin);
                }
                continue;
            }

            // 4) nothing changed
            if (found == st.current) {
                st.hasPending = false;
                continue;
            }

            // 5) something changed - optionally require it to be stable for a few checks (border jitter)
            if (s.stableChecks > 1) {
                if (st.hasPending && st.pending == found) {
                    st.pendingCount++;
                } else {
                    st.hasPending = true;
                    st.pending = found;
                    st.pendingCount = 1;
                }
                if (st.pendingCount < s.stableChecks) continue;
            }

            Region from = st.current;
            st.current = found;
            st.hasPending = false;

            String key = found == null ? null : s.nameOf(found);
            boolean forbidden = key != null && territory.isForbidden(p.getUniqueId(), key);
            // moving between two countries of the same union is not "leaving" anything the player can see
            boolean sameUnion = from != null && key != null && territory.sameUnion(s.nameOf(from), key);

            db.endVisit(p.getUniqueId(), now, minMs(s));
            db.startVisit(p.getUniqueId(), placeOf(s, found), keyOf(found), now, forbidden);
            if (!sameUnion) announce(p, st, s, from, found);
            if (found != null) territory.afterEnter(p, found, forbidden, !sameUnion);
        }
    }

    /** What is stored in the "place" column: the display name (so markers that share a name count as one country). */
    private static String placeOf(Settings s, Region r) {
        return r == null ? Database.WILDERNESS : s.nameOf(r);
    }

    private static String keyOf(Region r) {
        return r == null ? Database.WILDERNESS : r.dbKey;
    }

    /** Names shown to players are union names where a country is in a union, and the country's custom name otherwise. */
    private void announce(Player p, PlayerState st, Settings s, Region from, Region to) {
        Notifier notifier = plugin.notifier();
        Territory territory = plugin.territory();
        var mode = plugin.modeOf(p.getUniqueId());

        if (from != null) {
            String other = to != null ? territory.shownName(to) : s.wildernessName;
            if (to == null || s.showLeaveOnTransfer) {
                notifier.send(p, st, mode, s.leaveOf(from), s.leave, territory.shownName(from), other, from);
            }
        }
        if (to != null) {
            String other = from != null ? territory.shownName(from) : s.wildernessName;
            notifier.send(p, st, mode, s.enterOf(to), s.enter, territory.shownName(to), other, to);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        PlayerState st = states.remove(p.getUniqueId());
        if (st == null) return;
        st.hideBar(p);
        long now = System.currentTimeMillis();
        Database db = plugin.database();
        if (st.initialised) db.endVisit(p.getUniqueId(), now, minMs(plugin.settings()));
        db.upsertPlayer(p.getUniqueId(), p.getName(), now); // refreshes "last seen"
    }
}
