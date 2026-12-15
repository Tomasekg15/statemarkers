package dev.statemarkers.region;

import java.util.*;

/**
 * Immutable spatial index: for every world, a flat grid of cells. Each cell lists only the regions
 * whose bounding box touches that cell (already sorted by priority, then smallest area first).
 *
 * A lookup is: world map get -> two shifts -> one array read -> a few polygon tests.
 * It does not matter whether you have 50 or 50,000 markers; only the ones near the player are tested.
 *
 * The index is never modified after it is built, so it can be swapped in atomically on /reload
 * and read from any thread.
 */
public final class RegionIndex {

    public static final RegionIndex EMPTY = new RegionIndex(Map.of(), List.of());
    private static final long MAX_CELLS = 4_000_000L;

    private final Map<String, WorldGrid> grids;
    private final int regionCount;
    private final List<Region> all;
    private final Map<String, Region> byDbKey;

    private RegionIndex(Map<String, WorldGrid> grids, List<Region> all) {
        this.grids = grids;
        this.all = all;
        this.regionCount = all.size();
        Map<String, Region> m = new HashMap<>();
        for (Region r : all) m.putIfAbsent(r.dbKey, r);
        this.byDbKey = m;
    }

    /** Look a region up by its "world/set/marker" key (used to find icons for old history entries). */
    public Region byDbKey(String key) {
        return byDbKey.get(key);
    }

    /** Every loaded region (unmodifiable). */
    public List<Region> all() {
        return all;
    }

    public static RegionIndex build(Collection<Region> regions, int requestedCellSize) {
        List<Region> sorted = new ArrayList<>(regions);
        sorted.sort(Comparator.comparingInt((Region r) -> -r.priority).thenComparingDouble(r -> r.area));

        Map<String, List<Region>> byWorld = new HashMap<>();
        for (Region r : sorted) byWorld.computeIfAbsent(r.world, k -> new ArrayList<>()).add(r);

        Map<String, WorldGrid> grids = new HashMap<>();
        for (Map.Entry<String, List<Region>> e : byWorld.entrySet()) {
            grids.put(e.getKey(), WorldGrid.build(e.getValue(), requestedCellSize));
        }
        return new RegionIndex(grids, List.copyOf(sorted));
    }

    /** The region at this position, or null. If several overlap, the highest priority / smallest one wins. */
    public Region find(String world, double x, double y, double z, boolean checkY) {
        WorldGrid g = grids.get(world);
        if (g == null) return null;
        int cx = (int) Math.floor(x) - g.minX;
        int cz = (int) Math.floor(z) - g.minZ;
        if (cx < 0 || cz < 0) return null;
        cx >>= g.shift;
        cz >>= g.shift;
        if (cx >= g.cols || cz >= g.rows) return null;
        Region[] candidates = g.cells[cz * g.cols + cx];
        if (candidates == null) return null;
        for (Region r : candidates) {
            if (r.contains(x, y, z, checkY)) return r;
        }
        return null;
    }

    public int regionCount() {
        return regionCount;
    }

    public List<String> describe() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, WorldGrid> e : new TreeMap<>(grids).entrySet()) {
            WorldGrid g = e.getValue();
            out.add(e.getKey() + ": " + g.regions + " regions, grid " + g.cols + "x" + g.rows
                    + " cells of " + (1 << g.shift) + " blocks, " + g.nonEmpty + " cells in use");
        }
        return out;
    }

    private static final class WorldGrid {
        final int minX, minZ, shift, cols, rows, regions, nonEmpty;
        final Region[][] cells;

        private WorldGrid(int minX, int minZ, int shift, int cols, int rows, int regions, int nonEmpty, Region[][] cells) {
            this.minX = minX;
            this.minZ = minZ;
            this.shift = shift;
            this.cols = cols;
            this.rows = rows;
            this.regions = regions;
            this.nonEmpty = nonEmpty;
            this.cells = cells;
        }

        static WorldGrid build(List<Region> regions, int requestedCellSize) {
            int loX = Integer.MAX_VALUE, loZ = Integer.MAX_VALUE, hiX = Integer.MIN_VALUE, hiZ = Integer.MIN_VALUE;
            for (Region r : regions) {
                loX = Math.min(loX, (int) Math.floor(r.minX));
                loZ = Math.min(loZ, (int) Math.floor(r.minZ));
                hiX = Math.max(hiX, (int) Math.floor(r.maxX));
                hiZ = Math.max(hiZ, (int) Math.floor(r.maxZ));
            }

            // cell size is rounded up to a power of two so lookups can use shifts instead of divisions
            int shift = 32 - Integer.numberOfLeadingZeros(Math.max(1, requestedCellSize) - 1);
            long cols, rows;
            while (true) {
                cols = (((long) hiX - loX) >> shift) + 1;
                rows = (((long) hiZ - loZ) >> shift) + 1;
                if (cols * rows <= MAX_CELLS) break;
                shift++; // world is huge: automatically use bigger cells
            }

            int c = (int) cols, rw = (int) rows;
            int[] counts = new int[c * rw];
            for (Region r : regions) {
                int x0 = ((int) Math.floor(r.minX) - loX) >> shift, x1 = ((int) Math.floor(r.maxX) - loX) >> shift;
                int z0 = ((int) Math.floor(r.minZ) - loZ) >> shift, z1 = ((int) Math.floor(r.maxZ) - loZ) >> shift;
                for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) counts[z * c + x]++;
            }

            Region[][] cells = new Region[c * rw][];
            int[] fill = new int[c * rw];
            int nonEmpty = 0;
            for (Region r : regions) { // regions are already sorted, so every cell array ends up sorted too
                int x0 = ((int) Math.floor(r.minX) - loX) >> shift, x1 = ((int) Math.floor(r.maxX) - loX) >> shift;
                int z0 = ((int) Math.floor(r.minZ) - loZ) >> shift, z1 = ((int) Math.floor(r.maxZ) - loZ) >> shift;
                for (int z = z0; z <= z1; z++) {
                    for (int x = x0; x <= x1; x++) {
                        int idx = z * c + x;
                        if (cells[idx] == null) {
                            cells[idx] = new Region[counts[idx]];
                            nonEmpty++;
                        }
                        cells[idx][fill[idx]++] = r;
                    }
                }
            }
            return new WorldGrid(loX, loZ, shift, c, rw, regions.size(), nonEmpty, cells);
        }
    }
}
