package dev.statemarkers.territory;

import dev.statemarkers.config.Settings;
import dev.statemarkers.region.Region;
import dev.statemarkers.region.RegionIndex;
import org.bukkit.Bukkit;
import org.bukkit.World;

import java.util.*;

/**
 * Decides what the web map shows for every marker:
 *  - country in a union          -> drawn with the union's name, colour and owners ("Former country: X" on the last detail line)
 *  - country with owners         -> "Player owned" set, label = name + newline + owners
 *  - unowned but renamed/recoloured country -> "Customised countries" set
 *  - everything else             -> left alone (BlueMap draws your original marker)
 */
final class MapLayers {
    private MapLayers() {}

    static MapSnapshot build(Territory t, Settings s, RegionIndex index) {
        List<MapSnapshot.Drawable> out = new ArrayList<>();
        Map<String, Object> worlds = new HashMap<>();
        for (Region r : index.all()) {
            String key = s.nameOf(r);
            Territory.Union u = t.unionOf(key);
            Territory.Country c = t.existing(key);

            MapSnapshot.Layer layer;
            String name;
            Collection<UUID> owners;
            int rgb;
            if (u != null) {
                layer = MapSnapshot.Layer.UNION;
                name = u.name();
                owners = t.ownersOfUnion(u);
                rgb = u.color() != null ? u.color() : s.unionColor;
            } else if (c != null && !c.owners().isEmpty()) {
                layer = MapSnapshot.Layer.OWNED;
                name = t.displayName(key);
                owners = c.owners();
                rgb = c.color() != null ? c.color() : s.ownedColor;
            } else if (c != null && (c.color() != null || c.displayName() != null)) {
                layer = MapSnapshot.Layer.CUSTOM;
                name = t.displayName(key);
                owners = List.of();
                rgb = c.color() != null ? c.color() : s.customColor;
            } else {
                continue;
            }

            String ownerLine = owners.isEmpty() ? "" : s.bluemapOwnersPrefix + t.namesOf(owners);
            String label = ownerLine.isEmpty() ? name : name + "\n" + ownerLine;

            StringBuilder html = new StringBuilder("<b>").append(esc(name)).append("</b>");
            if (!ownerLine.isEmpty()) html.append("<br>").append(esc(ownerLine));
            if (!r.detail.isEmpty()) html.append("<br>").append(esc(r.detail).replace("\n", "<br>"));
            if (u != null) html.append("<br>Former country: ").append(esc(t.displayName(key)));

            Object worldRef = worlds.computeIfAbsent(r.world, w -> {
                World bw = Bukkit.getWorld(w);
                return bw != null ? bw : w;
            });
            out.add(new MapSnapshot.Drawable(layer, r, worldRef, "sm_" + r.dbKey.replace('/', '_'), rgb, label, html.toString()));
        }
        return new MapSnapshot(List.copyOf(out), s);
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
