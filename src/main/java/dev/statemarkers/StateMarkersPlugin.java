package dev.statemarkers;

import dev.statemarkers.config.Settings;
import dev.statemarkers.db.Database;
import dev.statemarkers.db.NotifyMode;
import dev.statemarkers.gui.Gui;
import dev.statemarkers.region.RegionIndex;
import dev.statemarkers.territory.Flags;
import dev.statemarkers.territory.MapSinks;
import dev.statemarkers.territory.Territory;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Plugin entry point. Bukkit calls onEnable() when the server starts the plugin and onDisable() on shutdown.
 *
 * Two fields are volatile and immutable-by-design: {@code settings} and {@code index}. A reload builds brand-new
 * copies on a background thread and then swaps the references in one step - the server never stalls and the
 * tracker never sees a half-built index.
 */
public final class StateMarkersPlugin extends JavaPlugin {

    private volatile Settings settings;
    private volatile RegionIndex index = RegionIndex.EMPTY;

    private Database database;
    private Notifier notifier;
    private PlayerTracker tracker;
    private Gui gui;
    private Territory territory;
    private Flags flags;
    private final Map<UUID, NotifyMode> modes = new ConcurrentHashMap<>();
    private int heartbeats;

    @Override
    public void onEnable() {
        saveDefaultConfig(); // copies config.yml out of the jar the first time
        settings = Settings.load(getConfig(), getLogger());

        try {
            database = Database.open(new File(getDataFolder(), settings.databaseFile), getLogger());
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Could not open the history database - disabling StateMarkers", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        database.loadModes().thenAccept(loaded -> runSync(() -> modes.putAll(loaded)));

        territory = new Territory(this, database);
        try { // small and needed before the first player is checked, so we wait for it here
            territory.load(database.loadTerritory().get(15, TimeUnit.SECONDS));
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Could not load owners/unions from the database - they will be missing until restart", e);
        }
        flags = new Flags(this);
        flags.reload();

        notifier = new Notifier(this);
        tracker = new PlayerTracker(this);
        getServer().getPluginManager().registerEvents(tracker, this);
        getServer().getPluginManager().registerEvents(territory, this);
        gui = new Gui(this);
        gui.start();
        territory.setSink(MapSinks.tryCreate(this));

        PluginCommand command = getCommand("statemarkers");
        if (command != null) {
            StateCommand handler = new StateCommand(this, gui);
            command.setExecutor(handler);
            command.setTabCompleter(handler);
        }

        tracker.start();
        loadMarkersAsync(settings, null); // parsing big files must not block the main thread

        // once a minute: tell the database "the open visits are alive" (crash recovery) and sometimes purge old data
        getServer().getScheduler().runTaskTimer(this, () -> {
            long now = System.currentTimeMillis();
            database.heartbeat(now);
            if (heartbeats++ % 360 == 0) purgeOld(now);
        }, 1200L, 1200L);
    }

    @Override
    public void onDisable() {
        if (tracker != null) tracker.shutdown(); // queues "end visit" for everybody online
        if (gui != null) gui.shutdown();
        if (territory != null) territory.shutdown();
        if (database != null) database.close();  // waits until the queue is written
    }

    private void purgeOld(long now) {
        int days = settings.retentionDays;
        if (days > 0) database.purgeFinishedBefore(now - days * 86_400_000L);
    }

    /** /statemarkers reload */
    void reload(CommandSender who) {
        reloadConfig();
        Settings fresh;
        try {
            fresh = Settings.load(getConfig(), getLogger());
        } catch (RuntimeException e) {
            getLogger().warning("config.yml is invalid, keeping the old settings: " + e);
            who.sendMessage(Component.text("config.yml is invalid - see console. Old settings kept.", NamedTextColor.RED));
            return;
        }
        gui.reloadMessages();
        flags.reload();
        loadMarkersAsync(fresh, who);
    }

    private void loadMarkersAsync(Settings fresh, CommandSender who) {
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            long start = System.nanoTime();
            try {
                MarkerLoader.Result result = MarkerLoader.load(fresh, getLogger());
                RegionIndex built = RegionIndex.build(result.regions(), fresh.gridCellSize);
                long ms = (System.nanoTime() - start) / 1_000_000;
                String summary = built.regionCount() + " regions from " + result.files() + " file(s) in " + ms + " ms"
                        + " (" + result.stats().skipped + " skipped as invalid)";

                runSync(() -> { // back on the main thread: swap everything in
                    this.settings = fresh;
                    this.index = built;
                    tracker.start(); // restarts the timer in case check-interval-ticks changed
                    tracker.onReload();
                    territory.publishMap(); // redraw "Player owned" / unions on BlueMap
                    getLogger().info("Ready: " + summary);
                    if (who != null) who.sendMessage(Component.text("Reloaded: " + summary, NamedTextColor.GREEN));
                });
            } catch (Exception e) {
                getLogger().log(Level.SEVERE, "Failed to load markers", e);
                runSync(() -> {
                    if (who != null) who.sendMessage(Component.text("Loading failed - see console. Old markers kept.", NamedTextColor.RED));
                });
            }
        });
    }

    private void runSync(Runnable task) {
        try {
            getServer().getScheduler().runTask(this, task);
        } catch (org.bukkit.plugin.IllegalPluginAccessException ignored) {
            // plugin is shutting down
        }
    }

    // ---- per-player notification mode ----------------------------------------------------------------

    public NotifyMode modeOf(UUID uuid) {
        return modes.getOrDefault(uuid, NotifyMode.DEFAULT);
    }

    public void setMode(Player player, NotifyMode mode) {
        if (mode == NotifyMode.DEFAULT) modes.remove(player.getUniqueId());
        else modes.put(player.getUniqueId(), mode);
        database.setMode(player.getUniqueId(), player.getName(), mode, System.currentTimeMillis());
    }

    // ---- shared services -------------------------------------------------------------------------------

    public Settings settings() {
        return settings;
    }

    public RegionIndex index() {
        return index;
    }

    public Database database() {
        return database;
    }

    public Territory territory() {
        return territory;
    }

    public Flags flags() {
        return flags;
    }

    public Gui gui() {
        return gui;
    }

    Notifier notifier() {
        return notifier;
    }
}
