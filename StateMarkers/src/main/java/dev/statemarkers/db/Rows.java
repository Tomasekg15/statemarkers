package dev.statemarkers.db;

import java.util.List;
import java.util.UUID;

/** Plain data carriers returned by {@link Database}. */
public final class Rows {
    private Rows() {}

    public static final long OPEN = -1;

    /** One stay of one player in one place. exitTime == OPEN while the player is still there. */
    public record Visit(long id, UUID uuid, String playerName, String place, String regionKey, long enterTime, long exitTime) {
        public boolean isOpen() {
            return exitTime == OPEN;
        }

        public long durationMs(long now) {
            return Math.max(0, (isOpen() ? now : exitTime) - enterTime);
        }

        public boolean isWilderness() {
            return Database.WILDERNESS.equals(place);
        }
    }

    public record Player(UUID uuid, String name, long lastSeen, int visits) {}

    public record Top(UUID uuid, String name, long totalMs, int visits, int rank) {}

    public record Page<T>(List<T> rows, int total) {}

    /** Filter for the visit lists. null/0 fields mean "no filter". */
    public record VisitQuery(UUID player, String placeContains, boolean alsoWilderness, boolean hideWilderness,
                             long since, boolean newestFirst, int offset, int limit) {}
}
