package dev.statemarkers;

import dev.statemarkers.region.Region;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/** Per-player bookkeeping. Only ever touched from the main server thread. */
final class PlayerState {
    boolean initialised;     // have we resolved this player at least once since they joined?
    boolean silent;          // after a reload: re-learn the current region without announcing anything
    boolean resumeQuietly;   // came back from spectator/a disabled world: start a new visit without announcing it

    // "same spot" cache: if the player is still in the same block we skip the lookup entirely
    boolean hasPos;
    World world;
    int bx, by, bz;
    Region lastFound;

    Region current;          // the region the player is officially in (null = wilderness)

    // debounce: a new region must be seen on N consecutive checks before it counts
    boolean hasPending;
    Region pending;
    int pendingCount;

    // currently shown boss bar
    BossBar bar;
    BukkitTask barTask;

    void resetAfterReload() {
        hasPos = false;
        hasPending = false;
        lastFound = null;
        silent = true;
    }

    void hideBar(Player player) {
        if (barTask != null) {
            barTask.cancel();
            barTask = null;
        }
        if (bar != null) {
            if (player != null) player.hideBossBar(bar);
            bar = null;
        }
    }
}
