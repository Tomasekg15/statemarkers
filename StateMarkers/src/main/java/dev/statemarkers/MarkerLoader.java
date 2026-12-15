package dev.statemarkers;

import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;
import com.typesafe.config.ConfigResolveOptions;
import dev.statemarkers.config.Settings;
import dev.statemarkers.region.MarkerParser;
import dev.statemarkers.region.Region;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Reads the BlueMap files listed under "sources" in our config.yml.
 * BlueMap's config format is HOCON (a relaxed JSON), which the Typesafe Config library understands -
 * the same library BlueMap itself uses. Plain .json files work too, since JSON is valid HOCON.
 *
 * Runs on an async thread: it only touches files and our own immutable objects, never the Bukkit world.
 */
final class MarkerLoader {

    record Result(List<Region> regions, int files, MarkerParser.Stats stats) {}

    private MarkerLoader() {}

    static Result load(Settings s, Logger log) {
        List<Region> regions = new ArrayList<>();
        MarkerParser.Stats stats = new MarkerParser.Stats();
        int files = 0;

        for (Settings.Source src : s.sources) {
            File file = new File(src.path());
            if (!file.isFile()) {
                log.warning("Marker source not found: " + file.getAbsolutePath());
                continue;
            }
            Map<String, Object> root;
            try {
                Config cfg = ConfigFactory.parseFile(file);
                if (!cfg.isResolved()) cfg = cfg.resolve(ConfigResolveOptions.defaults().setAllowUnresolved(true));
                root = cfg.root().unwrapped();
            } catch (Exception e) {
                log.log(Level.WARNING, "Could not parse " + file + " - skipping it", e);
                continue;
            }

            String world = src.world();
            if (world.isBlank()) { // fall back to the "world:" line of BlueMap's map config
                Object w = root.get("world");
                world = w == null ? "world" : String.valueOf(w);
            }

            int before = regions.size();
            regions.addAll(MarkerParser.parse(root, world, s.includeSets, s.excludeSets, s.includeTypes,
                    s.stripHtml, s.setPriorities, stats));
            files++;
            log.info("Loaded " + (regions.size() - before) + " regions from " + file.getName() + " (world '" + world + "')");
        }
        return new Result(regions, files, stats);
    }
}
