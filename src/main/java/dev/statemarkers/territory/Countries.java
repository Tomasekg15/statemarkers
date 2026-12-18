package dev.statemarkers.territory;

import dev.statemarkers.config.Settings;
import dev.statemarkers.region.Region;
import dev.statemarkers.region.RegionIndex;
import org.bukkit.Material;

import java.util.*;

/**
 * Groups the loaded markers into countries (markers with the same display name are ONE country) and works out
 * each country's size.
 *
 * Size modes (config: gui.size-mode):
 *  auto    - "X blocks" from the detail text, but a detail text that is repeated on several markers of the same
 *            country is counted ONCE (scripts often copy the country's total into every island/part).
 *            Markers without such a number use their polygon area.
 *  sum     - add up every marker (the old behaviour).
 *  polygon - ignore detail texts, add up the polygon areas.
 */
public final class Countries {

    /** @param detailLines text shown as lore; @param explicitIcon item named in config overrides, or null (then flags are used) */
    public record Info(String key, long size, int markers, List<String> detailLines, Material explicitIcon) {}

    private Countries() {}

    public static Map<String, Info> compute(Settings s, RegionIndex index) {
        Map<String, List<Region>> byKey = new LinkedHashMap<>();
        for (Region r : index.all()) byKey.computeIfAbsent(s.nameOf(r), k -> new ArrayList<>()).add(r);

        Map<String, Info> out = new LinkedHashMap<>();
        for (Map.Entry<String, List<Region>> e : byKey.entrySet()) {
            long total = 0;
            Set<String> counted = new HashSet<>();
            Set<String> details = new LinkedHashSet<>();
            Material icon = null;
            for (Region r : e.getValue()) {
                if (!r.detail.isEmpty()) details.add(r.detail);
                if (icon == null) icon = s.overrideIconOf(r);
                switch (s.sizeMode) {
                    case "polygon" -> total += Math.round(r.area);
                    case "sum" -> total += r.size;
                    default -> {
                        if (r.detailSize >= 0) {
                            if (counted.add(r.detail)) total += r.detailSize;
                        } else {
                            total += Math.round(r.area);
                        }
                    }
                }
            }
            List<String> lines = details.size() == 1
                    ? List.of(details.iterator().next().split("\n"))
                    : List.of(total + " blocks");
            out.put(e.getKey(), new Info(e.getKey(), total, e.getValue().size(), lines, icon));
        }
        return out;
    }
}
