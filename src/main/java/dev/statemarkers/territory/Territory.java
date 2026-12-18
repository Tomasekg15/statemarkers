package dev.statemarkers.territory;

import dev.statemarkers.StateMarkersPlugin;
import dev.statemarkers.config.Settings;
import dev.statemarkers.db.Database;
import dev.statemarkers.db.NotifyMode;
import dev.statemarkers.db.Rows;
import dev.statemarkers.gui.Gui;
import dev.statemarkers.region.Region;
import dev.statemarkers.region.RegionIndex;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.scheduler.BukkitTask;

import java.text.Normalizer;
import java.time.Instant;
import java.util.*;

/**
 * Everything about who owns what: owners / trusted / forbidden lists, custom names, colours, welcome messages and
 * unions. All data is kept in memory (it is small) and written through to the database in the background.
 * Only ever touched from the main server thread.
 *
 * The stable identity of a country is its "key" = the name the history database stores (config name or BlueMap label).
 * A renamed country keeps its key, so its history never breaks.
 */
public final class Territory implements Listener {

    public enum Role { OWNER, TRUSTED, FORBIDDEN }

    public enum Result { OK, ALREADY, IS_OWNER, IS_TRUSTED }

    public static final class Country {
        private final String key;
        private String displayName;      // null = use the key
        private Integer color;           // RGB, null = default
        private String welcome;
        private boolean welcomeOn;
        private final Set<UUID> owners = new LinkedHashSet<>(), trusted = new LinkedHashSet<>(), forbidden = new LinkedHashSet<>();

        private Country(String key) {
            this.key = key;
        }

        public String key() { return key; }
        public String displayName() { return displayName; }
        public Integer color() { return color; }
        public String welcome() { return welcome; }
        public boolean welcomeOn() { return welcomeOn; }
        public Set<UUID> owners() { return Collections.unmodifiableSet(owners); }
        public Set<UUID> trusted() { return Collections.unmodifiableSet(trusted); }
        public Set<UUID> forbidden() { return Collections.unmodifiableSet(forbidden); }

        private Set<UUID> set(Role role) {
            return switch (role) {
                case OWNER -> owners;
                case TRUSTED -> trusted;
                case FORBIDDEN -> forbidden;
            };
        }
    }

    public static final class Union {
        private final String id;
        private String name;
        private Integer color;
        private final Set<String> members = new LinkedHashSet<>();

        private Union(String id, String name, Integer color) {
            this.id = id;
            this.name = name;
            this.color = color;
        }

        public String id() { return id; }
        public String name() { return name; }
        public Integer color() { return color; }
        public Set<String> members() { return Collections.unmodifiableSet(members); }
    }

    /** Players may only type colour/decoration tags in their welcome message - no click events, no hover, no keybinds. */
    private static final MiniMessage SAFE_MM = MiniMessage.builder()
            .tags(TagResolver.resolver(StandardTags.color(), StandardTags.decorations(), StandardTags.gradient(),
                    StandardTags.rainbow(), StandardTags.reset()))
            .build();

    private final StateMarkersPlugin plugin;
    private final Database db;
    private final Map<String, Country> countries = new HashMap<>();
    private final Map<String, Union> unions = new LinkedHashMap<>();
    private final Map<String, String> unionByCountry = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();

    private Map<String, Countries.Info> infoCache = Map.of();
    private RegionIndex infoIndex;
    private Settings infoSettings;

    private MapSink sink;
    private BukkitTask refreshTask;

    public Territory(StateMarkersPlugin plugin, Database db) {
        this.plugin = plugin;
        this.db = db;
    }

    public void setSink(MapSink sink) {
        this.sink = sink;
    }

    public void load(Rows.TerritoryData d) {
        for (Rows.CountryRow r : d.countries()) {
            Country c = country(r.key());
            c.displayName = r.displayName();
            c.color = r.color();
            c.welcome = r.welcome();
            c.welcomeOn = r.welcomeOn();
        }
        for (Rows.RoleRow r : d.roles()) {
            try {
                country(r.country()).set(Role.valueOf(r.role())).add(r.uuid());
            } catch (IllegalArgumentException ignored) {
                // unknown role in the file: skip it
            }
        }
        for (Rows.UnionRow u : d.unions()) unions.put(u.id(), new Union(u.id(), u.name(), u.color()));
        for (Rows.UnionMember m : d.members()) {
            Union u = unions.get(m.unionId());
            if (u != null) {
                u.members.add(m.country());
                unionByCountry.put(m.country(), u.id);
            }
        }
        for (Rows.PlayerName n : d.names()) names.put(n.uuid(), n.name());
    }

    public void shutdown() {
        if (refreshTask != null) refreshTask.cancel();
        refreshTask = null;
        if (sink != null) sink.shutdown();
    }

    // ---- lookups ------------------------------------------------------------------------------------------

    private Country country(String key) {
        return countries.computeIfAbsent(key, Country::new);
    }

    /** The country's data, or null if nothing was ever set for it. */
    public Country existing(String key) {
        return countries.get(key);
    }

    public String displayName(String key) {
        Country c = countries.get(key);
        return c != null && c.displayName != null && !c.displayName.isBlank() ? c.displayName : key;
    }

    public Union unionOf(String countryKey) {
        String id = unionByCountry.get(countryKey);
        return id == null ? null : unions.get(id);
    }

    public Union union(String id) {
        return unions.get(id);
    }

    public List<Union> unionList() {
        List<Union> list = new ArrayList<>(unions.values());
        list.sort(Comparator.comparing(u -> u.name.toLowerCase(Locale.ROOT)));
        return list;
    }

    public boolean sameUnion(String keyA, String keyB) {
        Union u = unionOf(keyA);
        return u != null && u == unionOf(keyB);
    }

    /** What players are told: the union's name if the country is in one, else the country's own (display) name. */
    public String shownName(String key) {
        Union u = unionOf(key);
        return u != null ? u.name : displayName(key);
    }

    public String shownName(Region r) {
        return shownName(plugin.settings().nameOf(r));
    }

    public Set<UUID> owners(String key) {
        Country c = countries.get(key);
        return c == null ? Set.of() : c.owners();
    }

    public Set<UUID> ownersOfUnion(Union u) {
        Set<UUID> out = new LinkedHashSet<>();
        for (String m : u.members) out.addAll(owners(m));
        return out;
    }

    public boolean isOwner(UUID id, String key) {
        Country c = countries.get(key);
        return c != null && c.owners.contains(id);
    }

    public boolean isTrusted(UUID id, String key) {
        Country c = countries.get(key);
        return c != null && c.trusted.contains(id);
    }

    public boolean isForbidden(UUID id, String key) {
        Country c = countries.get(key);
        return c != null && c.forbidden.contains(id);
    }

    public Set<String> ownedBy(UUID id) {
        Set<String> out = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Country c : countries.values()) if (c.owners.contains(id)) out.add(c.key);
        return out;
    }

    public Set<String> trustedIn(UUID id) {
        Set<String> out = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Country c : countries.values()) if (c.trusted.contains(id)) out.add(c.key);
        return out;
    }

    /** Names of the unions that contain at least one country this player owns. */
    public Set<String> unionsOf(UUID owner) {
        Set<String> out = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String key : ownedBy(owner)) {
            Union u = unionOf(key);
            if (u != null) out.add(u.name);
        }
        return out;
    }

    /** Total size in blocks of every country the player OWNS (trusted does not count). */
    public long claimedArea(UUID id) {
        long sum = 0;
        Map<String, Countries.Info> infos = infos();
        for (String key : ownedBy(id)) {
            Countries.Info i = infos.get(key);
            if (i != null) sum += i.size();
        }
        return sum;
    }

    // ---- permissions ---------------------------------------------------------------------------------------

    public boolean isAdmin(Player p) {
        return p.hasPermission(Gui.ADMIN_PERMISSION);
    }

    /** Country log + the administration button: admin, owner or trusted. */
    public boolean canViewLog(Player p, String key) {
        return isAdmin(p) || isOwner(p.getUniqueId(), key) || isTrusted(p.getUniqueId(), key);
    }

    public boolean canEditOwners(Player p) {
        return isAdmin(p);
    }

    public boolean canEditTrusted(Player p, String key) {
        return isAdmin(p) || isOwner(p.getUniqueId(), key);
    }

    public boolean canEditForbidden(Player p) {
        return isAdmin(p);
    }

    public boolean canEditAppearance(Player p, String key) {
        return isAdmin(p) || isOwner(p.getUniqueId(), key)
                || (plugin.settings().trustedCanEditAppearance && isTrusted(p.getUniqueId(), key));
    }

    /** Unions: admins, or owners/trusted players of any member country. */
    public boolean canEditUnion(Player p, Union u) {
        if (isAdmin(p)) return true;
        for (String m : u.members) {
            if (isOwner(p.getUniqueId(), m) || isTrusted(p.getUniqueId(), m)) return true;
        }
        return false;
    }

    // ---- names ---------------------------------------------------------------------------------------------

    public void noteName(UUID id, String name) {
        names.put(id, name);
    }

    public String nameOf(UUID id) {
        String n = names.get(id);
        if (n != null) return n;
        OfflinePlayer op = Bukkit.getOfflinePlayer(id);
        n = op.getName();
        return n != null ? n : id.toString().substring(0, 8);
    }

    public String namesOf(Collection<UUID> ids) {
        List<String> list = new ArrayList<>();
        for (UUID id : ids) list.add(nameOf(id));
        list.sort(String.CASE_INSENSITIVE_ORDER);
        return String.join(", ", list);
    }

    // ---- country list (sizes, icons) ---------------------------------------------------------------------------

    public Map<String, Countries.Info> infos() {
        RegionIndex idx = plugin.index();
        Settings s = plugin.settings();
        if (idx != infoIndex || s != infoSettings) {
            infoCache = Countries.compute(s, idx);
            infoIndex = idx;
            infoSettings = s;
        }
        return infoCache;
    }

    public ItemStack iconOf(String key) {
        Countries.Info i = infos().get(key);
        if (i != null && i.explicitIcon() != null) return new ItemStack(i.explicitIcon());
        ItemStack flag = plugin.flags().item(key, displayName(key));
        return flag != null ? flag : new ItemStack(plugin.settings().regionIcon);
    }

    /**
     * Finds a loaded country by name for commands: matches the original name or the current display name,
     * ignoring capitals, accents and punctuation. Returns the country's key, or null.
     */
    public String findCountry(String text) {
        String n = normalize(text);
        if (n.isEmpty()) return null;
        for (Countries.Info i : infos().values()) {
            if (normalize(i.key()).equals(n) || normalize(displayName(i.key())).equals(n)) return i.key();
        }
        return null;
    }

    private static String normalize(String s) {
        String d = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return d.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    // ---- changing things -----------------------------------------------------------------------------------

    public Result addRole(String key, UUID id, Role role) {
        Country c = country(key);
        switch (role) {
            case OWNER -> {
                if (c.owners.contains(id)) return Result.ALREADY;
                if (c.trusted.remove(id)) db.setRole(key, id, Role.TRUSTED.name(), false);
                if (c.forbidden.remove(id)) db.setRole(key, id, Role.FORBIDDEN.name(), false);
            }
            case TRUSTED -> {
                if (c.owners.contains(id)) return Result.IS_OWNER;
                if (c.trusted.contains(id)) return Result.ALREADY;
                if (c.forbidden.remove(id)) db.setRole(key, id, Role.FORBIDDEN.name(), false);
            }
            case FORBIDDEN -> {
                if (c.owners.contains(id)) return Result.IS_OWNER;
                if (c.trusted.contains(id)) return Result.IS_TRUSTED;
                if (c.forbidden.contains(id)) return Result.ALREADY;
            }
        }
        c.set(role).add(id);
        db.setRole(key, id, role.name(), true);
        changed();
        return Result.OK;
    }

    public boolean removeRole(String key, UUID id, Role role) {
        Country c = countries.get(key);
        if (c == null || !c.set(role).remove(id)) return false;
        db.setRole(key, id, role.name(), false);
        changed();
        return true;
    }

    /** null resets to the original name. */
    public void setDisplayName(String key, String name) {
        Country c = country(key);
        c.displayName = name;
        saveCountry(c);
        changed();
    }

    public boolean nameTaken(String candidate, String exceptKey) {
        Set<String> keys = new HashSet<>(infos().keySet());
        keys.addAll(countries.keySet());
        for (String k : keys) {
            if (!k.equals(exceptKey) && displayName(k).equalsIgnoreCase(candidate)) return true;
        }
        return false;
    }

    /** null = back to the default colour. */
    public void setColor(String key, Integer rgb) {
        Country c = country(key);
        c.color = rgb;
        saveCountry(c);
        changed();
    }

    public void setWelcome(String key, String text) {
        Country c = country(key);
        c.welcome = text;
        saveCountry(c);
    }

    public void setWelcomeOn(String key, boolean on) {
        Country c = country(key);
        c.welcomeOn = on;
        saveCountry(c);
    }

    private void saveCountry(Country c) {
        db.saveCountry(c.key, c.displayName, c.color, c.welcome, c.welcomeOn);
    }

    // ---- unions --------------------------------------------------------------------------------------------

    public boolean unionNameTaken(String name, String exceptId) {
        for (Union u : unions.values()) {
            if (!u.id.equals(exceptId) && u.name.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    public Union createUnion(String name, Collection<String> members) {
        Union u = new Union(UUID.randomUUID().toString(), name, null);
        for (String m : members) {
            if (unionByCountry.containsKey(m)) continue; // a country can only be in one union
            u.members.add(m);
            unionByCountry.put(m, u.id);
        }
        unions.put(u.id, u);
        saveUnion(u);
        changed();
        return u;
    }

    public void renameUnion(String id, String name) {
        Union u = unions.get(id);
        if (u == null) return;
        u.name = name;
        saveUnion(u);
        changed();
    }

    public void setUnionColor(String id, Integer rgb) {
        Union u = unions.get(id);
        if (u == null) return;
        u.color = rgb;
        saveUnion(u);
        changed();
    }

    public void setUnionMembers(String id, Collection<String> members) {
        Union u = unions.get(id);
        if (u == null) return;
        for (String old : u.members) unionByCountry.remove(old);
        u.members.clear();
        for (String m : members) {
            String other = unionByCountry.get(m);
            if (other != null && !other.equals(id)) continue;
            u.members.add(m);
            unionByCountry.put(m, id);
        }
        saveUnion(u);
        changed();
    }

    public void deleteUnion(String id) {
        Union u = unions.remove(id);
        if (u == null) return;
        for (String m : u.members) unionByCountry.remove(m);
        db.deleteUnion(id);
        changed();
    }

    private void saveUnion(Union u) {
        db.saveUnion(u.id, u.name, u.color, u.members);
    }

    // ---- BlueMap ---------------------------------------------------------------------------------------------

    /** Something changed: redraw the web map shortly (several quick changes are merged into one redraw). */
    private void changed() {
        if (sink == null || refreshTask != null) return;
        try {
            refreshTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                refreshTask = null;
                publishMap();
            }, 40L);
        } catch (IllegalPluginAccessException ignored) {
            // shutting down
        }
    }

    /** Builds the snapshot on the main thread and hands it to the map on a background thread. */
    public void publishMap() {
        if (sink == null) return;
        MapSnapshot snap = MapLayers.build(this, plugin.settings(), plugin.index());
        try {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> sink.update(snap));
        } catch (IllegalPluginAccessException ignored) {
            // shutting down
        }
    }

    // ---- entering a country ----------------------------------------------------------------------------------

    /**
     * Called after a player entered a region (the normal enter message has already been handled).
     * forbidden: the player is on the country's forbidden list. cosmetic: show owner / welcome messages.
     * Forbidden warnings and owner alerts are always sent; the owner/welcome messages respect the player's mode (off = nothing).
     */
    public void afterEnter(Player p, Region to, boolean forbidden, boolean cosmetic) {
        Settings s = plugin.settings();
        Gui gui = plugin.gui();
        String key = s.nameOf(to);
        NotifyMode mode = plugin.modeOf(p.getUniqueId());

        if (forbidden) {
            TagResolver ph = Placeholder.unparsed("country", displayName(key));
            p.sendMessage(gui.text("territory.forbidden-warning", ph));
            if (mode == NotifyMode.DEFAULT || mode == NotifyMode.SILENT) {
                if (s.forbiddenTitle) {
                    p.showTitle(Title.title(gui.text("territory.forbidden-title", ph), gui.text("territory.forbidden-subtitle", ph)));
                }
                if (mode == NotifyMode.DEFAULT && !s.forbiddenSound.isBlank()) {
                    try {
                        p.playSound(Sound.sound(Key.key(s.forbiddenSound.trim()), Sound.Source.MASTER, 1f, 1f));
                    } catch (RuntimeException ignored) {
                        // invalid sound key in config
                    }
                }
            }
            alertOwners(p, key);
        }

        if (!cosmetic || mode == NotifyMode.OFF) return;

        Union u = unionOf(key);
        Country c = countries.get(key);
        Collection<UUID> owners = u != null ? ownersOfUnion(u) : (c == null ? Set.<UUID>of() : c.owners);
        if (!owners.isEmpty()) {
            p.sendMessage(gui.text(u != null ? "territory.owned-union" : "territory.owned-country",
                    Placeholder.unparsed("name", shownName(key)), Placeholder.unparsed("owners", namesOf(owners))));
        }
        if (c != null && c.welcomeOn && c.welcome != null && !c.welcome.isBlank()) {
            p.sendMessage(SAFE_MM.deserialize(c.welcome,
                    Placeholder.unparsed("country", displayName(key)), Placeholder.unparsed("player", p.getName())));
        }
    }

    /** Tell owners and trusted players that a forbidden player entered; offline ones hear it when they join. */
    private void alertOwners(Player intruder, String key) {
        Country c = countries.get(key);
        if (c == null) return;
        Set<UUID> recipients = new LinkedHashSet<>(c.owners);
        recipients.addAll(c.trusted);
        recipients.remove(intruder.getUniqueId());
        long now = System.currentTimeMillis();
        Gui gui = plugin.gui();
        for (UUID id : recipients) {
            Player online = Bukkit.getPlayer(id);
            if (online != null) {
                online.sendMessage(gui.text("territory.alert",
                        Placeholder.unparsed("player", intruder.getName()), Placeholder.unparsed("country", displayName(key))));
            } else {
                db.addAlert(id, intruder.getName(), key, now);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        names.put(id, p.getName());
        db.upsertPlayer(id, p.getName(), System.currentTimeMillis());
        db.takeAlerts(id).whenComplete((alerts, error) -> {
            if (error != null || alerts == null || alerts.isEmpty()) return;
            try {
                Bukkit.getScheduler().runTaskLater(plugin, () -> deliver(id, alerts), 60L); // after the join messages
            } catch (IllegalPluginAccessException ignored) {
                // shutting down
            }
        });
    }

    private void deliver(UUID id, List<Rows.Alert> alerts) {
        Player p = Bukkit.getPlayer(id);
        if (p == null) { // left again: keep the alerts for the next time
            for (Rows.Alert a : alerts) db.addAlert(id, a.intruderName(), a.country(), a.time());
            return;
        }
        Gui gui = plugin.gui();
        Settings s = plugin.settings();
        p.sendMessage(gui.text("territory.alert-header", Placeholder.unparsed("count", String.valueOf(alerts.size()))));
        int shown = 0;
        for (Rows.Alert a : alerts) {
            if (shown++ >= 15) break;
            p.sendMessage(gui.text("territory.alert-line", Placeholder.unparsed("player", a.intruderName()),
                    Placeholder.unparsed("country", displayName(a.country())),
                    Placeholder.unparsed("time", s.dateFormat.format(Instant.ofEpochMilli(a.time())))));
        }
        if (alerts.size() > 15) {
            p.sendMessage(gui.text("territory.alert-more", Placeholder.unparsed("count", String.valueOf(alerts.size() - 15))));
        }
    }

    /** Used by the colour picker and menus to show the colour a country currently has. */
    public int colorOf(String key) {
        Country c = countries.get(key);
        if (c != null && c.color != null) return c.color;
        return unionOf(key) != null ? plugin.settings().unionColor : plugin.settings().ownedColor;
    }
}
