package dev.statemarkers.db;

import java.util.List;
import java.util.UUID;

/** Plain data carriers returned by {@link Database}. */
public final class Rows {
    private Rows() {}

    public static final long OPEN = -1;

    /** Values of {@link VisitQuery#forbidden()}. */
    public static final int FORBID_ALL = 0, FORBID_ONLY = 1, FORBID_EXCEPT = 2;

    /** One stay of one player in one place. exitTime == OPEN while the player is still there. */
    public record Visit(long id, UUID uuid, String playerName, String place, String regionKey, long enterTime, long exitTime,
                        boolean forbidden) {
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

    /**
     * Filter for the visit lists. null/0 fields mean "no filter".
     * placeContains = text search, placeExact = exactly this country (its stable key), forbidden = FORBID_*.
     */
    public record VisitQuery(UUID player, String placeContains, String placeExact, boolean alsoWilderness,
                             boolean hideWilderness, int forbidden, long since, boolean newestFirst, int offset, int limit) {}

    /** Numbers for the player profile. topPlace is null when the player has no country time yet. */
    public record Stats(int visits, long firstSeen, long countryMs, long wildernessMs, long longestMs,
                        int countriesVisited, int forbiddenEntries, String topPlace, long topPlaceMs) {}

    // ---- territory (loaded once at startup) ----

    public record CountryRow(String key, String displayName, Integer color, String welcome, boolean welcomeOn) {}

    public record RoleRow(String country, UUID uuid, String role) {}

    public record UnionRow(String id, String name, Integer color) {}

    public record UnionMember(String unionId, String country) {}

    public record PlayerName(UUID uuid, String name) {}

    public record TerritoryData(List<CountryRow> countries, List<RoleRow> roles, List<UnionRow> unions,
                                List<UnionMember> members, List<PlayerName> names) {}

    /** A forbidden entry that happened while the recipient was offline. */
    public record Alert(String intruderName, String country, long time) {}
}
