package dev.statemarkers.config;

import dev.statemarkers.region.Region;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** An immutable snapshot of config.yml. A reload simply builds a new one and swaps it in. */
public final class Settings {

    public record Source(String path, String world) {}

    public record Override(String name, Material icon, Presentation enter, Presentation leave) {}

    public record TimeFrame(String label, long ms) {}

    public final List<Source> sources;
    public final Set<String> includeSets, excludeSets, includeTypes;
    public final Map<String, Integer> setPriorities;
    public final boolean stripHtml;

    public final int checkIntervalTicks, gridCellSize, stableChecks;
    public final boolean respectY, showLeaveOnTransfer, notifyOnJoin;
    public final Set<GameMode> ignoredGameModes;
    public final Set<String> disabledWorlds;
    public final String wildernessName;

    public final Presentation enter, leave;
    private final Map<String, Override> overrides;

    // history / GUI
    public final String databaseFile;
    public final int minVisitSeconds, retentionDays, promptTimeoutSeconds;
    public final DateTimeFormatter dateFormat;
    public final List<TimeFrame> timeFrames;
    public final boolean lookupNewestFirst, lookupShowWilderness;
    public final Material regionIcon, wildernessIcon;
    /** How country sizes are worked out: "auto", "sum" or "polygon" (see config.yml). */
    public final String sizeMode;
    public final boolean debug;

    // territory
    public final boolean trustedCanEditAppearance, forbiddenTitle;
    public final String forbiddenSound;

    // BlueMap sync
    public final boolean bluemapEnabled, bluemapRemoveOriginals;
    public final float bluemapFillOpacity;
    public final int bluemapLineWidth;
    public final String bluemapOwnersPrefix, ownedSetLabel, unionSetLabel, customSetLabel;
    public final int ownedColor, unionColor, customColor;

    public static Settings load(FileConfiguration c, Logger log) {
        return new Settings(c, log);
    }

    private Settings(FileConfiguration c, Logger log) {
        List<Source> src = new ArrayList<>();
        for (Map<?, ?> m : c.getMapList("sources")) {
            Object path = m.get("path");
            Object world = m.get("world");
            if (path != null) src.add(new Source(String.valueOf(path), world == null ? "" : String.valueOf(world)));
        }
        sources = List.copyOf(src);
        if (sources.isEmpty()) log.warning("config.yml has no 'sources' - no markers will be loaded!");

        includeSets = Set.copyOf(c.getStringList("filters.include-sets"));
        excludeSets = Set.copyOf(c.getStringList("filters.exclude-sets"));
        Set<String> types = new HashSet<>();
        for (String t : c.getStringList("filters.include-types")) types.add(t.toLowerCase(Locale.ROOT));
        if (types.isEmpty()) types.addAll(List.of("shape", "extrude"));
        includeTypes = Set.copyOf(types);
        stripHtml = c.getBoolean("filters.strip-html-from-labels", true);

        Map<String, Integer> prio = new HashMap<>();
        ConfigurationSection ps = c.getConfigurationSection("set-priorities");
        if (ps != null) for (String k : ps.getKeys(false)) prio.put(k, ps.getInt(k));
        setPriorities = Map.copyOf(prio);

        checkIntervalTicks = Math.max(1, c.getInt("detection.check-interval-ticks", 10));
        gridCellSize = Math.max(1, c.getInt("detection.grid-cell-size", 64));
        stableChecks = Math.max(1, c.getInt("detection.stable-checks", 1));
        respectY = c.getBoolean("detection.respect-extrude-height", false);
        showLeaveOnTransfer = c.getBoolean("detection.show-leave-when-entering-another", false);
        notifyOnJoin = c.getBoolean("detection.notify-on-join", true);
        wildernessName = c.getString("wilderness-name", "the wilderness");
        disabledWorlds = Set.copyOf(c.getStringList("detection.disabled-worlds"));

        EnumSet<GameMode> modes = EnumSet.noneOf(GameMode.class);
        for (String s : c.getStringList("detection.ignored-gamemodes")) {
            try {
                modes.add(GameMode.valueOf(s.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                log.warning("Unknown game mode in ignored-gamemodes: " + s);
            }
        }
        ignoredGameModes = modes;

        enter = Presentation.parse(c.getConfigurationSection("enter"), Presentation.defaults(true));
        leave = Presentation.parse(c.getConfigurationSection("leave"), Presentation.defaults(false));

        // Overrides: "setId" applies to a whole marker-set, "setId/markerId" to one marker.
        // A marker override starts from its set's override, so you only write what differs.
        Map<String, Override> ov = new HashMap<>();
        ConfigurationSection os = c.getConfigurationSection("overrides");
        if (os != null) {
            for (String k : os.getKeys(false)) {
                if (!k.contains("/")) ov.put(k, parseOverride(os.getConfigurationSection(k), null, enter, leave, log));
            }
            for (String k : os.getKeys(false)) {
                if (k.contains("/")) {
                    Override parent = ov.get(k.substring(0, k.indexOf('/')));
                    ov.put(k, parseOverride(os.getConfigurationSection(k), parent, enter, leave, log));
                }
            }
        }
        overrides = Map.copyOf(ov);

        databaseFile = c.getString("history.database-file", "history.db");
        minVisitSeconds = Math.max(0, c.getInt("history.discard-visits-shorter-than-seconds", 0));
        retentionDays = Math.max(0, c.getInt("history.retention-days", 0));

        promptTimeoutSeconds = Math.max(5, c.getInt("gui.search-timeout-seconds", 30));
        regionIcon = material(c.getString("gui.region-icon"), Material.WHITE_BANNER, log);
        wildernessIcon = material(c.getString("gui.wilderness-icon"), Material.WATER_BUCKET, log);
        lookupNewestFirst = c.getBoolean("gui.lookup.newest-first-by-default", true);
        lookupShowWilderness = c.getBoolean("gui.lookup.show-wilderness-visits", true);
        dateFormat = formatter(c.getString("gui.date-format", "yyyy-MM-dd HH:mm:ss"), c.getString("gui.time-zone", "SYSTEM"), log);
        String mode = c.getString("gui.size-mode", "auto").trim().toLowerCase(Locale.ROOT);
        if (!mode.equals("auto") && !mode.equals("sum") && !mode.equals("polygon")) {
            log.warning("Unknown gui.size-mode '" + mode + "' (use auto, sum or polygon) - using auto.");
            mode = "auto";
        }
        sizeMode = mode;

        List<TimeFrame> frames = new ArrayList<>();
        List<String> rawFrames = c.getStringList("gui.lookup.time-frames");
        if (rawFrames.isEmpty()) rawFrames = List.of("1h", "24h", "7d", "30d");
        for (String f : rawFrames) {
            long ms = parseDuration(f);
            if (ms > 0) frames.add(new TimeFrame(f.trim(), ms));
            else log.warning("Ignoring invalid time frame '" + f + "' (use e.g. 30m, 6h, 7d, 2w)");
        }
        timeFrames = List.copyOf(frames);
        debug = c.getBoolean("debug", false);

        trustedCanEditAppearance = c.getBoolean("territory.trusted-can-edit-appearance", true);
        forbiddenTitle = c.getBoolean("territory.forbidden.title", true);
        forbiddenSound = c.getString("territory.forbidden.sound", "entity.villager.no");

        bluemapEnabled = c.getBoolean("bluemap.enabled", true);
        bluemapRemoveOriginals = c.getBoolean("bluemap.remove-original-markers", true);
        bluemapFillOpacity = (float) Math.max(0.0, Math.min(1.0, c.getDouble("bluemap.fill-opacity", 0.35)));
        bluemapLineWidth = Math.max(1, c.getInt("bluemap.line-width", 3));
        bluemapOwnersPrefix = c.getString("bluemap.owners-prefix", "");
        ownedSetLabel = c.getString("bluemap.owned-set-label", "Player owned");
        unionSetLabel = c.getString("bluemap.union-set-label", "Unions");
        customSetLabel = c.getString("bluemap.custom-set-label", "Customised countries");
        ownedColor = color(c.getString("bluemap.default-owned-color"), 0xFF8800, log);
        unionColor = color(c.getString("bluemap.default-union-color"), 0x3399FF, log);
        customColor = color(c.getString("bluemap.default-custom-color"), 0xAAAAAA, log);
    }

    private static Override parseOverride(ConfigurationSection s, Override parent, Presentation baseEnter,
                                          Presentation baseLeave, Logger log) {
        if (s == null) return parent;
        Material icon = s.contains("icon") ? material(s.getString("icon"), parent != null ? parent.icon() : null, log)
                : (parent != null ? parent.icon() : null);
        return new Override(
                s.getString("name", parent != null ? parent.name() : null), icon,
                Presentation.parse(s.getConfigurationSection("enter"), parent != null ? parent.enter() : baseEnter),
                Presentation.parse(s.getConfigurationSection("leave"), parent != null ? parent.leave() : baseLeave));
    }

    private static Material material(String name, Material fallback, Logger log) {
        if (name == null || name.isBlank()) return fallback;
        Material m = Material.matchMaterial(name.trim());
        if (m == null || !m.isItem()) {
            log.warning("Unknown item/material in config: '" + name + "'");
            return fallback;
        }
        return m;
    }

    /** "#ff8800" or "ff8800" -> 0xFF8800. */
    private static int color(String text, int fallback, Logger log) {
        if (text == null || text.isBlank()) return fallback;
        try {
            return Integer.parseInt(text.trim().replace("#", ""), 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            log.warning("Invalid colour in config: '" + text + "' (use e.g. #ff8800)");
            return fallback;
        }
    }

    private static DateTimeFormatter formatter(String pattern, String zone, Logger log) {
        ZoneId id = ZoneId.systemDefault();
        if (zone != null && !zone.equalsIgnoreCase("SYSTEM")) {
            try {
                id = ZoneId.of(zone.trim());
            } catch (DateTimeException e) {
                log.warning("Unknown time zone '" + zone + "', using the server's.");
            }
        }
        try {
            return DateTimeFormatter.ofPattern(pattern).withZone(id);
        } catch (IllegalArgumentException e) {
            log.warning("Invalid gui.date-format '" + pattern + "', using the default.");
            return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(id);
        }
    }

    private static final Pattern DURATION = Pattern.compile("(\\d+)\\s*([smhdw])", Pattern.CASE_INSENSITIVE);

    /** "30m", "6h", "7d", "2w", "1d12h" -> milliseconds; 0 if invalid. */
    public static long parseDuration(String text) {
        if (text == null) return 0;
        String t = text.trim();
        Matcher m = DURATION.matcher(t);
        long total = 0;
        int end = 0;
        while (m.find()) {
            if (m.start() != end) return 0;
            long n = Long.parseLong(m.group(1));
            total += n * switch (Character.toLowerCase(m.group(2).charAt(0))) {
                case 's' -> 1_000L;
                case 'm' -> 60_000L;
                case 'h' -> 3_600_000L;
                case 'd' -> 86_400_000L;
                default -> 604_800_000L;
            };
            end = m.end();
        }
        return end == t.length() ? total : 0;
    }

    private Override override(Region r) {
        Override o = overrides.get(r.key);
        return o != null ? o : overrides.get(r.setId);
    }

    public String nameOf(Region r) {
        Override o = override(r);
        return o != null && o.name() != null ? o.name() : r.label;
    }

    public Material iconOf(Region r) {
        Override o = override(r);
        return o != null && o.icon() != null ? o.icon() : regionIcon;
    }

    /** The item set with {@code overrides.<id>.icon}, or null if the config does not name one (then flags are used). */
    public Material overrideIconOf(Region r) {
        Override o = override(r);
        return o != null ? o.icon() : null;
    }

    public Presentation enterOf(Region r) {
        Override o = override(r);
        return o != null ? o.enter() : enter;
    }

    public Presentation leaveOf(Region r) {
        Override o = override(r);
        return o != null ? o.leave() : leave;
    }
}
