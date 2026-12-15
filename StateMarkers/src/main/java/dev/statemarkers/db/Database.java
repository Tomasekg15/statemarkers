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
                st.execute("CREATE INDEX IF NOT EXISTS idx_visits_uuid_time ON visits(uuid, enter_time)");
                st.execute("CREATE INDEX IF NOT EXISTS idx_visits_place ON visits(place, uuid)");
                st.execute("CREATE INDEX IF NOT EXISTS idx_visits_enter ON visits(enter_time)");
                // crash recovery: close visits that were still open when the server died, at their last heartbeat
                st.execute("UPDATE visits SET exit_time = MAX(last_seen, enter_time) WHERE exit_time IS NULL");
                // from now on there can be at most one open visit per player
                st.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_one_open ON visits(uuid) WHERE exit_time IS NULL");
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

    public void startVisit(UUID uuid, String place, String regionKey, long now) {
        write("visit start", c -> {
            inTransaction(c, tx -> {
                try (PreparedStatement close = tx.prepareStatement(
                        "UPDATE visits SET exit_time = MAX(?, enter_time), last_seen = ? WHERE uuid = ? AND exit_time IS NULL");
                     PreparedStatement ins = tx.prepareStatement(
                             "INSERT INTO visits(uuid, place, region_key, enter_time, last_seen) VALUES(?,?,?,?,?)")) {
                    close.setLong(1, now);
                    close.setLong(2, now);
                    close.setString(3, uuid.toString());
                    close.executeUpdate();
                    ins.setString(1, uuid.toString());
                    ins.setString(2, place);
                    ins.setString(3, regionKey);
                    ins.setLong(4, now);
                    ins.setLong(5, now);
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

    public CompletableFuture<Page<Visit>> visits(VisitQuery q) {
        return query(c -> {
            StringBuilder where = new StringBuilder(" WHERE 1=1");
            List<Object> args = new ArrayList<>();
            if (q.player() != null) {
                where.append(" AND v.uuid = ?");
                args.add(q.player().toString());
            }
            if (q.placeContains() != null && !q.placeContains().isBlank()) {
                where.append(" AND (v.place LIKE ? ESCAPE '\\'");
                args.add("%" + escapeLike(q.placeContains().trim()) + "%");
                if (q.alsoWilderness()) where.append(" OR v.place = '").append(Database.WILDERNESS).append("'");
                where.append(")");
            }
            if (q.hideWilderness()) where.append(" AND v.place <> '").append(Database.WILDERNESS).append("'");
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
                    "SELECT v.id, v.uuid, COALESCE(p.name, v.uuid), v.place, v.region_key, v.enter_time, COALESCE(v.exit_time, -1) "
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

    public CompletableFuture<Page<Player>> players(String nameContains, boolean sortByName, int offset, int limit) {
        return query(c -> {
            String where = "";
            List<Object> args = new ArrayList<>();
            if (nameContains != null && !nameContains.isBlank()) {
                where = " WHERE p.name LIKE ? ESCAPE '\\'";
                args.add("%" + escapeLike(nameContains.trim()) + "%");
            }
            int total;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT COUNT(DISTINCT p.uuid) FROM players p JOIN visits v ON v.uuid = p.uuid" + where)) {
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
                    "SELECT p.uuid, p.name, p.last_seen, COUNT(v.id) FROM players p JOIN visits v ON v.uuid = p.uuid" + where
                            + " GROUP BY p.uuid ORDER BY " + (sortByName ? "p.name COLLATE NOCASE ASC" : "p.last_seen DESC")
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
                rs.getString(5), rs.getLong(6), rs.getLong(7));
    }

    private static void bind(PreparedStatement ps, List<Object> args) throws SQLException {
        for (int i = 0; i < args.size(); i++) ps.setObject(i + 1, args.get(i));
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
