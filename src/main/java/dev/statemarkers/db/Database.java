package dev.statemarkers.db;

import dev.statemarkers.db.Rows.*;

import java.io.File;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * SQLite storage. ONE background thread owns the ONE connection and runs every statement in order:
 * - the main server thread never waits for the disk,
 * - reads always see the writes that were queued before them (so "I just left Texas" shows up in the next lookup),
 * - SQLite never has to deal with concurrent writers.
 *
 * Paper ships the SQLite JDBC driver, so nothing has to be shaded.
 */
public final class Database {

    /** The "place" value used for time spent outside every region. */
    public static final String WILDERNESS = "~wilderness";

    private interface Sql<T> {
        T run(Connection c) throws SQLException;
    }

    private final ExecutorService exec;
    private final Logger log;
    private Connection conn; // touched only by the executor thread

    private Database(Logger log) {
        this.log = log;
        this.exec = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "StateMarkers-DB");
            t.setDaemon(true);
            return t;
        });
    }

    public static Database open(File file, Logger log) throws Exception {
        Database db = new Database(log);
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null) parent.mkdirs();
        db.exec.submit(() -> {
            try {
                Class.forName("org.sqlite.JDBC"); // Paper ships this driver
            } catch (ClassNotFoundException ignored) {
                // DriverManager may still find it through the service loader
            }
            db.conn = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
            try (Statement st = db.conn.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL");
                st.execute("PRAGMA synchronous=NORMAL");
                st.execute("PRAGMA busy_timeout=5000");
                st.execute("CREATE TABLE IF NOT EXISTS players (uuid TEXT PRIMARY KEY, name TEXT NOT NULL, "
                        + "mode TEXT NOT NULL DEFAULT 'DEFAULT', last_seen INTEGER NOT NULL)");
                st.execute("CREATE TABLE IF NOT EXISTS visits (id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT NOT NULL, "
                        + "place TEXT NOT NULL, region_key TEXT NOT NULL, enter_time INTEGER NOT NULL, "
                        + "exit_time INTEGER, last_seen INTEGER NOT NULL)");
                // version 1.2: visits can be flagged as "forbidden entry"
                boolean hasForbidden = false;
                try (ResultSet rs = st.executeQuery("PRAGMA table_info(visits)")) {
                    while (rs.next()) {
                        if ("forbidden".equalsIgnoreCase(rs.getString("name"))) hasForbidden = true;
                    }
                }
                if (!hasForbidden) st.execute("ALTER TABLE visits ADD COLUMN forbidden INTEGER NOT NULL DEFAULT 0");
                st.execute("CREATE INDEX IF NOT EXISTS idx_visits_uuid_time ON visits(uuid, enter_time)");
                st.execute("CREATE INDEX IF NOT EXISTS idx_visits_place ON visits(place, uuid)");
                st.execute("CREATE INDEX IF NOT EXISTS idx_visits_enter ON visits(enter_time)");
                // crash recovery: close visits that were still open when the server died, at their last heartbeat
                st.execute("UPDATE visits SET exit_time = MAX(last_seen, enter_time) WHERE exit_time IS NULL");
                // from now on there can be at most one open visit per player
                st.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_one_open ON visits(uuid) WHERE exit_time IS NULL");

                // ---- territory (version 1.2) ----
                st.execute("CREATE TABLE IF NOT EXISTS countries (country_key TEXT PRIMARY KEY, display_name TEXT, color INTEGER, "
                        + "welcome TEXT, welcome_on INTEGER NOT NULL DEFAULT 0)");
                st.execute("CREATE TABLE IF NOT EXISTS country_players (country_key TEXT NOT NULL, uuid TEXT NOT NULL, "
                        + "role TEXT NOT NULL, PRIMARY KEY(country_key, uuid, role))");
                st.execute("CREATE INDEX IF NOT EXISTS idx_country_players_uuid ON country_players(uuid)");
                st.execute("CREATE TABLE IF NOT EXISTS unions (id TEXT PRIMARY KEY, name TEXT NOT NULL, color INTEGER)");
                // country_key is the primary key: a country can only be in ONE union
                st.execute("CREATE TABLE IF NOT EXISTS union_members (country_key TEXT PRIMARY KEY, union_id TEXT NOT NULL)");
                st.execute("CREATE TABLE IF NOT EXISTS pending_alerts (id INTEGER PRIMARY KEY AUTOINCREMENT, recipient TEXT NOT NULL, "
                        + "intruder_name TEXT NOT NULL, country_key TEXT NOT NULL, alert_time INTEGER NOT NULL)");
                st.execute("CREATE INDEX IF NOT EXISTS idx_alerts_recipient ON pending_alerts(recipient)");
            }
            return null;
        }).get(15, TimeUnit.SECONDS);
        return db;
    }

    /** Finish everything that is queued, then close the file. Blocks the caller for at most ~10 s. */
    public void close() {
        try {
            exec.submit(() -> {
                if (conn != null) conn.close();
                return null;
            }).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.log(Level.WARNING, "Could not close the database cleanly", e);
        }
        exec.shutdown();
    }

    // ---- plumbing ---------------------------------------------------------------------------------

    private <T> CompletableFuture<T> query(Sql<T> work) {
        CompletableFuture<T> f = new CompletableFuture<>();
        try {
            exec.execute(() -> {
                try {
                    f.complete(work.run(conn));
                } catch (Throwable t) {
                    f.completeExceptionally(t);
                }
            });
        } catch (RejectedExecutionException e) {
            f.completeExceptionally(e);
        }
        return f;
    }

    private void write(String what, Sql<?> work) {
        query(work).exceptionally(t -> {
            log.log(Level.WARNING, "Database write failed (" + what + ")", t);
            return null;
        });
    }

    private static void inTransaction(Connection c, Sql<?> work) throws SQLException {
        c.setAutoCommit(false);
        try {
            work.run(c);
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    // ---- writes (fire and forget, executed in order) --------------------------------------------------

    public void upsertPlayer(UUID uuid, String name, long now) {
        write("player", c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO players(uuid, name, mode, last_seen) VALUES(?,?, 'DEFAULT', ?) "
                    + "ON CONFLICT(uuid) DO UPDATE SET name = excluded.name, last_seen = excluded.last_seen")) {
                ps.setString(1, uuid.toString());
                ps.setString(2, name);
                ps.setLong(3, now);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void setMode(UUID uuid, String name, NotifyMode mode, long now) {
        write("mode", c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO players(uuid, name, mode, last_seen) VALUES(?,?,?,?) "
                    + "ON CONFLICT(uuid) DO UPDATE SET mode = excluded.mode")) {
                ps.setString(1, uuid.toString());
                ps.setString(2, name);
                ps.setString(3, mode.name());
                ps.setLong(4, now);
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** Closes the player's open visit (if any) and opens a new one. forbidden = the player was on the country's forbidden list. */
    public void startVisit(UUID uuid, String place, String regionKey, long now, boolean forbidden) {
        write("visit start", c -> {
            inTransaction(c, tx -> {
                try (PreparedStatement close = tx.prepareStatement(
                        "UPDATE visits SET exit_time = MAX(?, enter_time), last_seen = ? WHERE uuid = ? AND exit_time IS NULL");
                     PreparedStatement ins = tx.prepareStatement(
                             "INSERT INTO visits(uuid, place, region_key, enter_time, last_seen, forbidden) VALUES(?,?,?,?,?,?)")) {
                    close.setLong(1, now);
                    close.setLong(2, now);
                    close.setString(3, uuid.toString());
                    close.executeUpdate();
                    ins.setString(1, uuid.toString());
                    ins.setString(2, place);
                    ins.setString(3, regionKey);
                    ins.setLong(4, now);
                    ins.setLong(5, now);
                    ins.setInt(6, forbidden ? 1 : 0);
                    ins.executeUpdate();
                }
                return null;
            });
            return null;
        });
    }

    /** Ends the player's open visit. Stays shorter than minMs are deleted instead (border jitter). */
    public void endVisit(UUID uuid, long now, long minMs) {
        write("visit end", c -> {
            inTransaction(c, tx -> {
                if (minMs > 0) {
                    try (PreparedStatement del = tx.prepareStatement(
                            "DELETE FROM visits WHERE uuid = ? AND exit_time IS NULL AND ? - enter_time < ?")) {
                        del.setString(1, uuid.toString());
                        del.setLong(2, now);
                        del.setLong(3, minMs);
                        del.executeUpdate();
                    }
                }
                try (PreparedStatement up = tx.prepareStatement(
                        "UPDATE visits SET exit_time = MAX(?, enter_time), last_seen = ? WHERE uuid = ? AND exit_time IS NULL")) {
                    up.setLong(1, now);
                    up.setLong(2, now);
                    up.setString(3, uuid.toString());
                    up.executeUpdate();
                }
                return null;
            });
            return null;
        });
    }

    /** Called every minute: lets crash recovery know when the server last saw the open visits alive. */
    public void heartbeat(long now) {
        write("heartbeat", c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE visits SET last_seen = ? WHERE exit_time IS NULL")) {
                ps.setLong(1, now);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void purgeFinishedBefore(long cutoff) {
        write("purge", c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM visits WHERE exit_time IS NOT NULL AND exit_time < ?")) {
                ps.setLong(1, cutoff);
                int n = ps.executeUpdate();
                if (n > 0) log.info("Purged " + n + " old visit records.");
            }
            return null;
        });
    }

    // ---- territory writes ----------------------------------------------------------------------------

    public void saveCountry(String key, String displayName, Integer color, String welcome, boolean welcomeOn) {
        write("country", c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO countries(country_key, display_name, color, welcome, welcome_on) VALUES(?,?,?,?,?) "
                            + "ON CONFLICT(country_key) DO UPDATE SET display_name = excluded.display_name, color = excluded.color, "
                            + "welcome = excluded.welcome, welcome_on = excluded.welcome_on")) {
                ps.setString(1, key);
                if (displayName == null) ps.setNull(2, Types.VARCHAR); else ps.setString(2, displayName);
                if (color == null) ps.setNull(3, Types.INTEGER); else ps.setInt(3, color);
                if (welcome == null) ps.setNull(4, Types.VARCHAR); else ps.setString(4, welcome);
                ps.setInt(5, welcomeOn ? 1 : 0);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void setRole(String country, UUID uuid, String role, boolean present) {
        write("role", c -> {
            String sql = present
                    ? "INSERT OR IGNORE INTO country_players(country_key, uuid, role) VALUES(?,?,?)"
                    : "DELETE FROM country_players WHERE country_key = ? AND uuid = ? AND role = ?";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, country);
                ps.setString(2, uuid.toString());
                ps.setString(3, role);
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** Creates or updates a union together with its member list (one transaction). */
    public void saveUnion(String id, String name, Integer color, Collection<String> members) {
        List<String> copy = List.copyOf(members);
        write("union", c -> {
            inTransaction(c, tx -> {
                try (PreparedStatement ps = tx.prepareStatement(
                        "INSERT INTO unions(id, name, color) VALUES(?,?,?) ON CONFLICT(id) DO UPDATE SET name = excluded.name, color = excluded.color")) {
                    ps.setString(1, id);
                    ps.setString(2, name);
                    if (color == null) ps.setNull(3, Types.INTEGER); else ps.setInt(3, color);
                    ps.executeUpdate();
                }
                try (PreparedStatement del = tx.prepareStatement("DELETE FROM union_members WHERE union_id = ?")) {
                    del.setString(1, id);
                    del.executeUpdate();
                }
                try (PreparedStatement ins = tx.prepareStatement("INSERT OR REPLACE INTO union_members(country_key, union_id) VALUES(?,?)")) {
                    for (String m : copy) {
                        ins.setString(1, m);
                        ins.setString(2, id);
                        ins.executeUpdate();
                    }
                }
                return null;
            });
            return null;
        });
    }

    public void deleteUnion(String id) {
        write("union delete", c -> {
            inTransaction(c, tx -> {
                try (PreparedStatement a = tx.prepareStatement("DELETE FROM union_members WHERE union_id = ?");
                     PreparedStatement b = tx.prepareStatement("DELETE FROM unions WHERE id = ?")) {
                    a.setString(1, id);
                    a.executeUpdate();
                    b.setString(1, id);
                    b.executeUpdate();
                }
                return null;
            });
            return null;
        });
    }

    /** Remember a forbidden entry for a player who was offline. */
    public void addAlert(UUID recipient, String intruderName, String country, long time) {
        write("alert", c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO pending_alerts(recipient, intruder_name, country_key, alert_time) VALUES(?,?,?,?)")) {
                ps.setString(1, recipient.toString());
                ps.setString(2, intruderName);
                ps.setString(3, country);
                ps.setLong(4, time);
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** Returns (and deletes) everything that was stored for this player while they were away. */
    public CompletableFuture<List<Alert>> takeAlerts(UUID recipient) {
        return query(c -> {
            List<Alert> out = new ArrayList<>();
            inTransaction(c, tx -> {
                try (PreparedStatement ps = tx.prepareStatement(
                        "SELECT intruder_name, country_key, alert_time FROM pending_alerts WHERE recipient = ? ORDER BY id")) {
                    ps.setString(1, recipient.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) out.add(new Alert(rs.getString(1), rs.getString(2), rs.getLong(3)));
                    }
                }
                try (PreparedStatement del = tx.prepareStatement("DELETE FROM pending_alerts WHERE recipient = ?")) {
                    del.setString(1, recipient.toString());
                    del.executeUpdate();
                }
                return null;
            });
            return out;
        });
    }

    // ---- reads ----------------------------------------------------------------------------------------

    public CompletableFuture<Map<UUID, NotifyMode>> loadModes() {
        return query(c -> {
            Map<UUID, NotifyMode> out = new HashMap<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT uuid, mode FROM players WHERE mode <> 'DEFAULT'")) {
                while (rs.next()) {
                    NotifyMode m = NotifyMode.parse(rs.getString(2));
                    if (m != null) out.put(UUID.fromString(rs.getString(1)), m);
                }
            }
            return out;
        });
    }

    /** Everything about owners, trusted/forbidden lists, names, colours, welcome texts and unions. */
    public CompletableFuture<TerritoryData> loadTerritory() {
        return query(c -> {
            List<CountryRow> countries = new ArrayList<>();
            List<RoleRow> roles = new ArrayList<>();
            List<UnionRow> unions = new ArrayList<>();
            List<UnionMember> members = new ArrayList<>();
            List<PlayerName> names = new ArrayList<>();
            try (Statement st = c.createStatement()) {
                try (ResultSet rs = st.executeQuery("SELECT country_key, display_name, color, welcome, welcome_on FROM countries")) {
                    while (rs.next()) {
                        int col = rs.getInt(3);
                        Integer color = rs.wasNull() ? null : col;
                        countries.add(new CountryRow(rs.getString(1), rs.getString(2), color, rs.getString(4), rs.getInt(5) == 1));
                    }
                }
                try (ResultSet rs = st.executeQuery("SELECT country_key, uuid, role FROM country_players")) {
                    while (rs.next()) roles.add(new RoleRow(rs.getString(1), UUID.fromString(rs.getString(2)), rs.getString(3)));
                }
                try (ResultSet rs = st.executeQuery("SELECT id, name, color FROM unions")) {
                    while (rs.next()) {
                        int col = rs.getInt(3);
                        Integer color = rs.wasNull() ? null : col;
                        unions.add(new UnionRow(rs.getString(1), rs.getString(2), color));
                    }
                }
                try (ResultSet rs = st.executeQuery("SELECT union_id, country_key FROM union_members")) {
                    while (rs.next()) members.add(new UnionMember(rs.getString(1), rs.getString(2)));
                }
                try (ResultSet rs = st.executeQuery("SELECT uuid, name FROM players")) {
                    while (rs.next()) names.add(new PlayerName(UUID.fromString(rs.getString(1)), rs.getString(2)));
                }
            }
            return new TerritoryData(countries, roles, unions, members, names);
        });
    }

    public CompletableFuture<Page<Visit>> visits(VisitQuery q) {
        return query(c -> {
            StringBuilder where = new StringBuilder(" WHERE 1=1");
            List<Object> args = new ArrayList<>();
            if (q.player() != null) {
                where.append(" AND v.uuid = ?");
                args.add(q.player().toString());
            }
            if (q.placeExact() != null) {
                where.append(" AND v.place = ?");
                args.add(q.placeExact());
            }
            if (q.placeContains() != null && !q.placeContains().isBlank()) {
                where.append(" AND (v.place LIKE ? ESCAPE '\\'");
                args.add("%" + escapeLike(q.placeContains().trim()) + "%");
                if (q.alsoWilderness()) where.append(" OR v.place = '").append(Database.WILDERNESS).append("'");
                where.append(")");
            }
            if (q.hideWilderness()) where.append(" AND v.place <> '").append(Database.WILDERNESS).append("'");
            if (q.forbidden() == Rows.FORBID_ONLY) where.append(" AND v.forbidden = 1");
            else if (q.forbidden() == Rows.FORBID_EXCEPT) where.append(" AND v.forbidden = 0");
            if (q.since() > 0) {
                where.append(" AND (v.exit_time IS NULL OR v.exit_time >= ?)");
                args.add(q.since());
            }

            int total;
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM visits v" + where)) {
                bind(ps, args);
                try (ResultSet rs = ps.executeQuery()) {
                    total = rs.next() ? rs.getInt(1) : 0;
                }
            }

            String dir = q.newestFirst() ? "DESC" : "ASC";
            List<Visit> rows = new ArrayList<>();
            List<Object> args2 = new ArrayList<>(args);
            args2.add(q.limit());
            args2.add(q.offset());
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT v.id, v.uuid, COALESCE(p.name, v.uuid), v.place, v.region_key, v.enter_time, COALESCE(v.exit_time, -1), v.forbidden "
                            + "FROM visits v LEFT JOIN players p ON p.uuid = v.uuid" + where
                            + " ORDER BY v.enter_time " + dir + ", v.id " + dir + " LIMIT ? OFFSET ?")) {
                bind(ps, args2);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) rows.add(readVisit(rs));
                }
            }
            return new Page<>(rows, total);
        });
    }

    /**
     * Known players. historyOnly = only those that have at least one recorded visit
     * (false = everybody the plugin has ever seen, which is what owner/trusted/forbidden pickers need).
     */
    public CompletableFuture<Page<Player>> players(String nameContains, boolean sortByName, boolean historyOnly, int offset, int limit) {
        return query(c -> {
            String where = "";
            List<Object> args = new ArrayList<>();
            if (nameContains != null && !nameContains.isBlank()) {
                where = " WHERE p.name LIKE ? ESCAPE '\\'";
                args.add("%" + escapeLike(nameContains.trim()) + "%");
            }
            String having = historyOnly ? " HAVING COUNT(v.id) > 0" : "";
            String from = " FROM players p LEFT JOIN visits v ON v.uuid = p.uuid" + where + " GROUP BY p.uuid" + having;
            int total;
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM (SELECT p.uuid" + from + ")")) {
                bind(ps, args);
                try (ResultSet rs = ps.executeQuery()) {
                    total = rs.next() ? rs.getInt(1) : 0;
                }
            }
            List<Player> rows = new ArrayList<>();
            List<Object> args2 = new ArrayList<>(args);
            args2.add(limit);
            args2.add(offset);
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT p.uuid, p.name, p.last_seen, COUNT(v.id)" + from
                            + " ORDER BY " + (sortByName ? "p.name COLLATE NOCASE ASC" : "p.last_seen DESC")
                            + " LIMIT ? OFFSET ?")) {
                bind(ps, args2);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) rows.add(new Player(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getLong(3), rs.getInt(4)));
                }
            }
            return new Page<>(rows, total);
        });
    }

    public CompletableFuture<Optional<Player>> findPlayer(String exactName) {
        return query(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT uuid, name, last_seen FROM players WHERE name = ? COLLATE NOCASE LIMIT 1")) {
                ps.setString(1, exactName);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) return Optional.of(new Player(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getLong(3), 0));
                }
            }
            return Optional.<Player>empty();
        });
    }

    /** Numbers for the profile menu (open visits count up to 'now'). */
    public CompletableFuture<Stats> profile(UUID uuid, long now) {
        return query(c -> {
            int visits, countries, forbidden;
            long first, countryMs, wildernessMs, longest;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT COUNT(*), COALESCE(MIN(enter_time), 0), "
                            + "COALESCE(SUM(CASE WHEN place <> ? THEN COALESCE(exit_time, ?) - enter_time ELSE 0 END), 0), "
                            + "COALESCE(SUM(CASE WHEN place = ? THEN COALESCE(exit_time, ?) - enter_time ELSE 0 END), 0), "
                            + "COALESCE(MAX(COALESCE(exit_time, ?) - enter_time), 0), "
                            + "COUNT(DISTINCT CASE WHEN place <> ? THEN place END), COALESCE(SUM(forbidden), 0) "
                            + "FROM visits WHERE uuid = ?")) {
                ps.setString(1, WILDERNESS);
                ps.setLong(2, now);
                ps.setString(3, WILDERNESS);
                ps.setLong(4, now);
                ps.setLong(5, now);
                ps.setString(6, WILDERNESS);
                ps.setString(7, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    visits = rs.getInt(1);
                    first = rs.getLong(2);
                    countryMs = rs.getLong(3);
                    wildernessMs = rs.getLong(4);
                    longest = rs.getLong(5);
                    countries = rs.getInt(6);
                    forbidden = rs.getInt(7);
                }
            }
            String topPlace = null;
            long topMs = 0;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT place, SUM(COALESCE(exit_time, ?) - enter_time) AS t FROM visits WHERE uuid = ? AND place <> ? "
                            + "GROUP BY place ORDER BY t DESC LIMIT 1")) {
                ps.setLong(1, now);
                ps.setString(2, uuid.toString());
                ps.setString(3, WILDERNESS);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        topPlace = rs.getString(1);
                        topMs = rs.getLong(2);
                    }
                }
            }
            return new Stats(visits, first, countryMs, wildernessMs, longest, countries, forbidden, topPlace, topMs);
        });
    }

    /** The top players by total time in one place (open visits count up to 'now'). */
    public CompletableFuture<List<Top>> top(String place, int limit, long now) {
        return query(c -> {
            List<Top> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT v.uuid, COALESCE(p.name, v.uuid), SUM(COALESCE(v.exit_time, ?) - v.enter_time) AS total, COUNT(*) "
                            + "FROM visits v LEFT JOIN players p ON p.uuid = v.uuid WHERE v.place = ? "
                            + "GROUP BY v.uuid ORDER BY total DESC, MIN(v.enter_time) ASC LIMIT ?")) {
                ps.setLong(1, now);
                ps.setString(2, place);
                ps.setInt(3, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    int rank = 1;
                    while (rs.next()) {
                        out.add(new Top(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getLong(3), rs.getInt(4), rank++));
                    }
                }
            }
            return out;
        });
    }

    /** One player's total and rank in one place; completes with null if they never were there. */
    public CompletableFuture<Top> standing(String place, UUID uuid, String name, long now) {
        return query(c -> {
            long total;
            int visits;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT COALESCE(SUM(COALESCE(exit_time, ?) - enter_time), 0), COUNT(*) FROM visits WHERE place = ? AND uuid = ?")) {
                ps.setLong(1, now);
                ps.setString(2, place);
                ps.setString(3, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    total = rs.getLong(1);
                    visits = rs.getInt(2);
                }
            }
            if (visits == 0) return null;
            int better;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT COUNT(*) FROM (SELECT uuid, SUM(COALESCE(exit_time, ?) - enter_time) AS t FROM visits "
                            + "WHERE place = ? GROUP BY uuid HAVING t > ?)")) {
                ps.setLong(1, now);
                ps.setString(2, place);
                ps.setLong(3, total);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    better = rs.getInt(1);
                }
            }
            return new Top(uuid, name, total, visits, better + 1);
        });
    }

    // ---- helpers --------------------------------------------------------------------------------------

    private static Visit readVisit(ResultSet rs) throws SQLException {
        return new Visit(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getLong(6), rs.getLong(7), rs.getInt(8) == 1);
    }

    private static void bind(PreparedStatement ps, List<Object> args) throws SQLException {
        for (int i = 0; i < args.size(); i++) ps.setObject(i + 1, args.get(i));
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
