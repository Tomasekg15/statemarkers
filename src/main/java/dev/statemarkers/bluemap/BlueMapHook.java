package dev.statemarkers.bluemap;

import com.flowpowered.math.vector.Vector2d;
import de.bluecolored.bluemap.api.BlueMapAPI;
import de.bluecolored.bluemap.api.BlueMapMap;
import de.bluecolored.bluemap.api.BlueMapWorld;
import de.bluecolored.bluemap.api.markers.Marker;
import de.bluecolored.bluemap.api.markers.MarkerSet;
import de.bluecolored.bluemap.api.markers.ShapeMarker;
import de.bluecolored.bluemap.api.math.Color;
import de.bluecolored.bluemap.api.math.Shape;
import dev.statemarkers.StateMarkersPlugin;
import dev.statemarkers.config.Settings;
import dev.statemarkers.region.Region;
import dev.statemarkers.territory.MapSink;
import dev.statemarkers.territory.MapSnapshot;
import dev.statemarkers.territory.MapSnapshot.Drawable;
import dev.statemarkers.territory.MapSnapshot.Layer;

import java.util.*;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Draws the "Player owned", "Unions" and "Customised countries" marker sets through the BlueMap API.
 * API markers are not persistent, so everything is re-created whenever BlueMap (re)loads.
 *
 * If remove-original-markers is on, the original marker of every country we draw ourselves is taken out of the
 * live marker set (and put back when the country is no longer drawn), so a union really REPLACES its countries.
 */
public final class BlueMapHook implements MapSink {

    private static final String OWNED_ID = "statemarkers-owned", UNION_ID = "statemarkers-unions", CUSTOM_ID = "statemarkers-custom";

    private record Removed(BlueMapMap map, String setId, String markerId, Marker marker) {}

    private final StateMarkersPlugin plugin;
    private final Consumer<BlueMapAPI> enableListener = this::onEnable;
    private final Consumer<BlueMapAPI> disableListener = this::onDisable;
    private final List<Removed> removed = new ArrayList<>();
    private final Set<String> warnedWorlds = new HashSet<>();
    private volatile MapSnapshot last;

    public BlueMapHook(StateMarkersPlugin plugin) {
        this.plugin = plugin;
        BlueMapAPI.onEnable(enableListener);
        BlueMapAPI.onDisable(disableListener);
    }

    private synchronized void onEnable(BlueMapAPI api) {
        removed.clear(); // BlueMap just (re)loaded: its marker sets are brand new
        warnedWorlds.clear();
        MapSnapshot snap = last;
        if (snap != null) {
            render(api, snap);
        } else {
            try {
                plugin.getServer().getScheduler().runTask(plugin, () -> plugin.territory().publishMap());
            } catch (IllegalStateException | org.bukkit.plugin.IllegalPluginAccessException ignored) {
                // plugin is shutting down
            }
        }
    }

    private synchronized void onDisable(BlueMapAPI api) {
        removed.clear();
    }

    @Override
    public synchronized void update(MapSnapshot snapshot) {
        last = snapshot;
        BlueMapAPI.getInstance().ifPresent(api -> render(api, snapshot));
    }

    @Override
    public synchronized void shutdown() {
        BlueMapAPI.unregisterListener(enableListener);
        BlueMapAPI.unregisterListener(disableListener);
        BlueMapAPI.getInstance().ifPresent(api -> {
            try {
                restoreOriginals();
                for (BlueMapMap map : api.getMaps()) {
                    map.getMarkerSets().remove(OWNED_ID);
                    map.getMarkerSets().remove(UNION_ID);
                    map.getMarkerSets().remove(CUSTOM_ID);
                }
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.FINE, "BlueMap cleanup failed", e);
            }
        });
    }

    // ---- drawing ----------------------------------------------------------------------------------------

    private void render(BlueMapAPI api, MapSnapshot snap) {
        try {
            Settings s = snap.settings();
            restoreOriginals();
            for (BlueMapMap map : api.getMaps()) {
                map.getMarkerSets().remove(OWNED_ID);
                map.getMarkerSets().remove(UNION_ID);
                map.getMarkerSets().remove(CUSTOM_ID);
            }

            Map<String, List<Drawable>> byWorld = new LinkedHashMap<>();
            for (Drawable d : snap.drawables()) byWorld.computeIfAbsent(d.region().world, w -> new ArrayList<>()).add(d);

            for (Map.Entry<String, List<Drawable>> e : byWorld.entrySet()) {
                List<Drawable> list = e.getValue();
                Optional<BlueMapWorld> world = api.getWorld(list.get(0).worldRef());
                if (world.isEmpty()) world = api.getWorld(e.getKey());
                if (world.isEmpty()) {
                    if (warnedWorlds.add(e.getKey())) plugin.getLogger().warning("BlueMap does not know the world '" + e.getKey() + "' - nothing drawn for it.");
                    continue;
                }
                Map<Layer, MarkerSet> sets = buildSets(list, s);
                for (BlueMapMap map : world.get().getMaps()) {
                    for (Map.Entry<Layer, MarkerSet> se : sets.entrySet()) map.getMarkerSets().put(setId(se.getKey()), se.getValue());
                    if (s.bluemapRemoveOriginals) removeOriginals(map, list);
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "BlueMap sync failed", t);
        }
    }

    private static String setId(Layer layer) {
        return switch (layer) {
            case OWNED -> OWNED_ID;
            case UNION -> UNION_ID;
            case CUSTOM -> CUSTOM_ID;
        };
    }

    private static Map<Layer, MarkerSet> buildSets(List<Drawable> list, Settings s) {
        Map<Layer, MarkerSet> sets = new EnumMap<>(Layer.class);
        for (Drawable d : list) {
            MarkerSet set = sets.computeIfAbsent(d.layer(), layer -> MarkerSet.builder()
                    .label(switch (layer) {
                        case OWNED -> s.ownedSetLabel;
                        case UNION -> s.unionSetLabel;
                        case CUSTOM -> s.customSetLabel;
                    })
                    .toggleable(true)
                    .defaultHidden(false)
                    .build());
            set.put(d.markerId(), marker(d, s));
        }
        return sets;
    }

    private static ShapeMarker marker(Drawable d, Settings s) {
        Region r = d.region();
        ShapeMarker.Builder b = ShapeMarker.builder()
                .label(d.label())
                .detail(d.detailHtml())
                .shape(shape(r.xs(), r.zs()), r.shapeY())
                .depthTestEnabled(false)
                .lineWidth(s.bluemapLineWidth)
                .lineColor(color(d.rgb(), 1f))
                .fillColor(color(d.rgb(), s.bluemapFillOpacity));
        for (int i = 0; i < r.holeCount(); i++) b.holes(shape(r.holeXs(i), r.holeZs(i)));
        return b.build();
    }

    private static Shape shape(double[] xs, double[] zs) {
        Shape.Builder sb = Shape.builder();
        for (int i = 0; i < xs.length; i++) sb.addPoint(Vector2d.from(xs[i], zs[i]));
        return sb.build();
    }

    private static Color color(int rgb, float alpha) {
        return new Color((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, alpha);
    }

    // ---- hiding / restoring the original markers ------------------------------------------------------------

    private void removeOriginals(BlueMapMap map, List<Drawable> list) {
        for (Drawable d : list) {
            MarkerSet set = map.getMarkerSets().get(d.region().setId);
            if (set == null) continue;
            Marker original = set.remove(d.region().markerId);
            if (original != null) removed.add(new Removed(map, d.region().setId, d.region().markerId, original));
        }
    }

    private void restoreOriginals() {
        for (Removed r : removed) {
            MarkerSet set = r.map().getMarkerSets().get(r.setId());
            if (set != null) set.put(r.markerId(), r.marker());
        }
        removed.clear();
    }
}
