package dev.statemarkers.region;

/**
 * One BlueMap area marker (a "shape" or "extrude") turned into plain numbers.
 *
 * This class deliberately knows nothing about Bukkit, so it is fast and easy to test.
 * Everything is stored in primitive arrays: checking "is this point inside?" allocates nothing.
 */
public final class Region {

    public final String world;
    public final String setId;
    public final String markerId;
    public final String type;
    public final String label;
    /** BlueMap's "detail" text (HTML removed, lines separated by \n). Empty if the marker has none. */
    public final String detail;
    /** Size in blocks: the number in the detail text ("189316 blocks") if there is one, else the polygon area. */
    public final long size;
    /** "setId/markerId" - used for config overrides. */
    public final String key;
    /** "world/setId/markerId" - unique even when two worlds reuse the same ids. */
    public final String dbKey;
    public final int priority;
    /** Polygon area in blocks (outer shape minus holes). Smaller areas win when regions overlap. */
    public final double area;

    final double[] xs, zs;
    final double[][] holeXs, holeZs;
    final double minX, minZ, maxX, maxZ;
    final double minY, maxY;
    final boolean yBounded;

    public Region(String world, String setId, String markerId, String type, String label,
                  int priority, String detail, double[] xs, double[] zs,
                  double[][] holeXs, double[][] holeZs, double minY, double maxY) {
        this.world = world;
        this.setId = setId;
        this.markerId = markerId;
        this.type = type;
        this.label = label;
        this.key = setId + "/" + markerId;
        this.dbKey = world + "/" + key;
        this.detail = detail;
        this.priority = priority;
        this.xs = xs;
        this.zs = zs;
        this.holeXs = holeXs;
        this.holeZs = holeZs;
        this.minY = minY;
        this.maxY = maxY;
        this.yBounded = minY > Double.NEGATIVE_INFINITY || maxY < Double.POSITIVE_INFINITY;

        double loX = Double.MAX_VALUE, loZ = Double.MAX_VALUE, hiX = -Double.MAX_VALUE, hiZ = -Double.MAX_VALUE;
        for (int i = 0; i < xs.length; i++) {
            loX = Math.min(loX, xs[i]);
            hiX = Math.max(hiX, xs[i]);
            loZ = Math.min(loZ, zs[i]);
            hiZ = Math.max(hiZ, zs[i]);
        }
        this.minX = loX;
        this.maxX = hiX;
        this.minZ = loZ;
        this.maxZ = hiZ;

        double a = Math.abs(shoelace(xs, zs));
        for (int i = 0; i < holeXs.length; i++) a -= Math.abs(shoelace(holeXs[i], holeZs[i]));
        this.area = Math.max(a, 0);
        long parsed = parseSize(detail);
        this.size = parsed >= 0 ? parsed : Math.round(this.area);
    }

    private static final java.util.regex.Pattern SIZE = java.util.regex.Pattern.compile(
            "(\\d[\\d\\s.,'\u2019]*)\\s*blocks?", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** "189316 blocks" / "1 234 567 Blocks" -> number; -1 if the text has no such number. */
    static long parseSize(String detail) {
        if (detail == null) return -1;
        java.util.regex.Matcher m = SIZE.matcher(detail);
        if (!m.find()) return -1;
        String digits = m.group(1).replaceAll("\\D", "");
        if (digits.isEmpty() || digits.length() > 15) return -1;
        return Long.parseLong(digits);
    }

    /** Is this position inside the region? (bounding box first, then the exact polygon test) */
    public boolean contains(double x, double y, double z, boolean checkY) {
        if (x < minX || x > maxX || z < minZ || z > maxZ) return false;
        if (checkY && yBounded && (y < minY || y > maxY)) return false;
        if (!inside(xs, zs, x, z)) return false;
        for (int i = 0; i < holeXs.length; i++) {
            if (inside(holeXs[i], holeZs[i], x, z)) return false;
        }
        return true;
    }

    public int vertexCount() {
        return xs.length;
    }

    /** Classic even-odd ray casting. No allocations, one pass over the vertices. */
    private static boolean inside(double[] px, double[] pz, double x, double z) {
        boolean in = false;
        for (int i = 0, j = px.length - 1; i < px.length; j = i++) {
            double zi = pz[i], zj = pz[j];
            if ((zi > z) != (zj > z) && x < (px[j] - px[i]) * (z - zi) / (zj - zi) + px[i]) {
                in = !in;
            }
        }
        return in;
    }

    private static double shoelace(double[] px, double[] pz) {
        double sum = 0;
        for (int i = 0, j = px.length - 1; i < px.length; j = i++) {
            sum += (px[j] + px[i]) * (pz[j] - pz[i]);
        }
        return sum / 2.0;
    }

    @Override
    public String toString() {
        return world + ":" + key;
    }
}
