package dev.statemarkers.territory;

/** Something that draws a {@link MapSnapshot} on a web map. Implemented by the BlueMap hook (kept separate so BlueMap stays optional). */
public interface MapSink {
    /** May be called from any thread. */
    void update(MapSnapshot snapshot);

    void shutdown();
}
