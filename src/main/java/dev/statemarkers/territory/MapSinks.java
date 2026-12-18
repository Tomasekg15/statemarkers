package dev.statemarkers.territory;

import dev.statemarkers.StateMarkersPlugin;
import dev.statemarkers.bluemap.BlueMapHook;

/** Creates the BlueMap hook only if BlueMap is installed - otherwise its classes are never loaded. */
public final class MapSinks {
    private MapSinks() {}

    public static MapSink tryCreate(StateMarkersPlugin plugin) {
        if (!plugin.settings().bluemapEnabled) return null;
        if (plugin.getServer().getPluginManager().getPlugin("BlueMap") == null) {
            plugin.getLogger().info("BlueMap is not installed - map sync is off (everything else works normally).");
            return null;
        }
        try {
            return new BlueMapHook(plugin);
        } catch (Throwable t) { // NoClassDefFoundError etc.
            plugin.getLogger().warning("BlueMap API not usable, map sync is off: " + t);
            return null;
        }
    }
}
