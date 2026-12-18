package dev.statemarkers.region;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns the plain Java maps/lists we get from a parsed BlueMap file into {@link Region}s.
 * (No file or Bukkit code in here, so it can be tested on its own.)
 *
 * Understood layouts:
 *  1. A BlueMap map config:      marker-sets { my-set { label: "..", markers { my-marker { type: "shape", shape: [ {x:1,z:2}, ... ] } } } }
 *  2. A bare marker-set file or BlueMap's live markers.json:   { "my-set": { "label": "..", "markers": { ... } } }
 *  3. The old BlueMap 1.x markers.json:  { "markerSets": [ { "id": "..", "marker": [ { "id": "..", ... } ] } ] }
 *
 * Both "shape-min-y" (config) and "shapeMinY" (json) spellings are accepted.
 */
public final class MarkerParser {

    public static final class Stats {
        public int sets, markersSeen, loaded, skipped;
    }

    private record Node(String id, Map<String, Object> body) {}

    private MarkerParser() {}

    public static List<Region> parse(Map<String, Object> root, String world,
                                     Set<String> includeSets, Set<String> excludeSets, Set<String> includeTypes,
                                     boolean stripHtml, Map<String, Integer> priorities, Stats stats) {
        List<Region> out = new ArrayList<>();

        List<Node> sets;
        Object declared = first(root, "marker-sets", "markerSets");
        if (declared != null) {
            sets = nodes(declared);
        } else { // a bare marker-set file: every child that has "markers" is a set
            sets = new ArrayList<>();
            for (Node n : nodes(root)) {
                if (first(n.body, "markers", "marker") != null) sets.add(n);
            }
        }

        for (Node set : sets) {
            if (!includeSets.isEmpty() && !includeSets.contains(set.id)) continue;
            if (excludeSets.contains(set.id)) continue;
            stats.sets++;
            int priority = priorities.getOrDefault(set.id, 0);

            for (Node marker : nodes(first(set.body, "markers", "marker"))) {
                stats.markersSeen++;
                Map<String, Object> m = marker.body;
                String type = str(m.get("type")).toLowerCase();
                if (!includeTypes.contains(type)) continue; // pois, lines, ... are not areas

                double[][] outer = points(first(m, "shape"));
                if (outer == null || outer[0].length < 3) {
                    stats.skipped++;
                    continue;
                }

                List<double[]> holeX = new ArrayList<>(), holeZ = new ArrayList<>();
                if (first(m, "holes") instanceof List<?> holes) {
                    for (Object h : holes) {
                        double[][] hp = points(h);
                        if (hp != null && hp[0].length >= 3) {
                            holeX.add(hp[0]);
                            holeZ.add(hp[1]);
                        }
                    }
                }

                double minY = Double.NEGATIVE_INFINITY, maxY = Double.POSITIVE_INFINITY;
                if (type.equals("extrude")) {
                    minY = num(first(m, "shape-min-y", "shapeMinY"), minY);
                    maxY = num(first(m, "shape-max-y", "shapeMaxY"), maxY);
                }
                // the height the flat marker is drawn at (the BlueMap sync re-draws markers at the same height)
                double shapeY = num(first(m, "shape-y", "shapeY"), Double.isInfinite(minY) ? 64 : minY);

                String label = str(m.get("label"));
                if (stripHtml) label = label.replaceAll("<[^>]*>", "");
                label = label.trim();
                if (label.isEmpty()) label = marker.id;

                String detail = str(m.get("detail"))
                        .replaceAll("(?i)<br\\s*/?>|</p>|</div>", "\n")
                        .replaceAll("<[^>]*>", "")
                        .replaceAll("[ \\t]+", " ")
                        .replaceAll("\\s*\\n\\s*", "\n")
                        .trim();

                out.add(new Region(world, set.id, marker.id, type, label, priority, detail, outer[0], outer[1],
                        holeX.toArray(new double[0][]), holeZ.toArray(new double[0][]), minY, maxY, shapeY));
                stats.loaded++;
            }
        }
        return out;
    }

    // ---- helpers ---------------------------------------------------------------------------------

    /** Children of a map (key = id) or of a list of {id: ..} objects. */
    private static List<Node> nodes(Object container) {
        List<Node> out = new ArrayList<>();
        if (container instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getValue() instanceof Map<?, ?> v) out.add(new Node(String.valueOf(e.getKey()), cast(v)));
            }
        } else if (container instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> v && v.get("id") != null) out.add(new Node(String.valueOf(v.get("id")), cast(v)));
            }
        }
        return out;
    }

    /** A list of {x, z} objects (or [x, z] pairs) -> {xs[], zs[]}; null if anything is malformed. */
    private static double[][] points(Object o) {
        if (!(o instanceof List<?> list)) return null;
        double[] xs = new double[list.size()], zs = new double[list.size()];
        int i = 0;
        for (Object p : list) {
            Double x, z;
            if (p instanceof Map<?, ?> m) {
                x = toDouble(m.get("x"));
                z = toDouble(m.get("z"));
            } else if (p instanceof List<?> a && a.size() >= 2) {
                x = toDouble(a.get(0));
                z = toDouble(a.get(1));
            } else {
                return null;
            }
            if (x == null || z == null) return null;
            xs[i] = x;
            zs[i] = z;
            i++;
        }
        return new double[][]{xs, zs};
    }

    private static Object first(Map<String, Object> m, String... keys) {
        for (String k : keys) {
            Object v = m.get(k);
            if (v != null) return v;
        }
        return null;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static double num(Object o, double def) {
        Double d = toDouble(o);
        return d == null ? def : d;
    }

    private static Double toDouble(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        if (o instanceof String s) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }
}
