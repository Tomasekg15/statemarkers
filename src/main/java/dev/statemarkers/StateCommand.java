package dev.statemarkers;

import dev.statemarkers.config.Settings;
import dev.statemarkers.db.Rows;
import dev.statemarkers.db.NotifyMode;
import dev.statemarkers.gui.Gui;
import dev.statemarkers.region.Region;
import dev.statemarkers.territory.Countries;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * /statemarkers lookup [player] | top | mode [mode] | unions     (everybody)
 * /statemarkers reload | info | where | size <country>           (statemarkers.admin)
 * /statemarkers stateowner add|remove "player1,player2" "country1,country2"   (statemarkers.admin)
 */
final class StateCommand implements TabExecutor {

    private final StateMarkersPlugin plugin;
    private final Gui gui;

    StateCommand(StateMarkersPlugin plugin, Gui gui) {
        this.plugin = plugin;
        this.gui = gui;
    }

    private static boolean admin(CommandSender s) {
        return s.hasPermission(Gui.ADMIN_PERMISSION);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "lookup", "top", "mode", "unions" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(gui.text("cmd.players-only"));
                    return true;
                }
                switch (sub) {
                    case "lookup" -> lookup(p, args);
                    case "top" -> gui.openTop(p);
                    case "unions" -> gui.openUnions(p);
                    default -> mode(p, args);
                }
            }
            case "reload" -> {
                if (!requireAdmin(sender)) return true;
                sender.sendMessage(Component.text("Reloading config and markers...", NamedTextColor.GRAY));
                plugin.reload(sender);
            }
            case "info" -> {
                if (!requireAdmin(sender)) return true;
                sender.sendMessage(Component.text("StateMarkers: " + plugin.index().regionCount() + " regions loaded", NamedTextColor.GOLD));
                for (String line : plugin.index().describe()) sender.sendMessage(Component.text(" " + line, NamedTextColor.GRAY));
            }
            case "where" -> {
                if (!requireAdmin(sender)) return true;
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(gui.text("cmd.players-only"));
                    return true;
                }
                Settings s = plugin.settings();
                Location l = p.getLocation();
                Region r = plugin.index().find(l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), s.respectY);
                sender.sendMessage(r == null
                        ? Component.text("You are in " + s.wildernessName + ".", NamedTextColor.GRAY)
                        : Component.text("You are in " + s.nameOf(r) + "  [" + r.key + ", " + r.type + ", " + r.vertexCount() + " vertices, "
                        + r.size + " blocks]", NamedTextColor.GREEN));
            }
            case "stateowner" -> {
                if (!requireAdmin(sender)) return true;
                stateOwner(sender, label, args);
            }
            case "size" -> {
                if (!requireAdmin(sender)) return true;
                String query = String.join(" ", Arrays.copyOfRange(args, 1, args.length)).trim();
                if (query.isEmpty()) {
                    sender.sendMessage(Component.text("Usage: /" + label + " size <country name>", NamedTextColor.RED));
                } else {
                    sizeReport(sender, query);
                }
            }
            default -> sender.sendMessage(gui.text(admin(sender) ? "cmd.usage-admin" : "cmd.usage", Placeholder.unparsed("label", label)));
        }
        return true;
    }

    // ---- /statemarkers stateowner add|remove "players" "countries" ----------------------------------

    private static final Pattern TOKEN = Pattern.compile("\"([^\"]*)\"|(\\S+)");

    private static List<String> splitList(String text) {
        List<String> out = new ArrayList<>();
        for (String part : text.split(",")) {
            String t = part.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return out;
    }

    /** Adds/removes every listed player as owner of every listed country in one go. */
    private void stateOwner(CommandSender sender, String label, String[] args) {
        String action = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        boolean add = action.equals("add");
        List<String> tokens = new ArrayList<>();
        if (args.length > 2) {
            Matcher m = TOKEN.matcher(String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
            while (m.find()) tokens.add(m.group(1) != null ? m.group(1) : m.group(2));
        }
        if ((!add && !action.equals("remove")) || tokens.size() != 2) {
            sender.sendMessage(Component.text("Usage: /" + label + " stateowner <add|remove> \"player1,player2\" \"country1,country2\"", NamedTextColor.RED));
            return;
        }
        List<String> playerNames = splitList(tokens.get(0));
        List<String> countryNames = splitList(tokens.get(1));
        if (playerNames.isEmpty() || countryNames.isEmpty()) {
            sender.sendMessage(Component.text("Give at least one player and one country.", NamedTextColor.RED));
            return;
        }

        // countries are known in memory: resolve them right away
        var territory = plugin.territory();
        Set<String> countryKeys = new LinkedHashSet<>();
        List<String> unknownCountries = new ArrayList<>();
        for (String name : countryNames) {
            String key = territory.findCountry(name);
            if (key == null) unknownCountries.add(name);
            else countryKeys.add(key);
        }

        // players come from the database (everybody the plugin has ever seen)
        Map<String, CompletableFuture<Optional<Rows.Player>>> lookups = new LinkedHashMap<>();
        for (String name : playerNames) lookups.put(name, plugin.database().findPlayer(name));
        CompletableFuture.allOf(lookups.values().toArray(new CompletableFuture[0])).whenComplete((done, error) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (error != null) {
                        sender.sendMessage(gui.text("cmd.db-error"));
                        return;
                    }
                    applyOwners(sender, add, lookups, countryKeys, unknownCountries);
                }));
    }

    private void applyOwners(CommandSender sender, boolean add, Map<String, CompletableFuture<Optional<Rows.Player>>> lookups,
                             Set<String> countryKeys, List<String> unknownCountries) {
        var territory = plugin.territory();
        Map<UUID, String> players = new LinkedHashMap<>();
        List<String> unknownPlayers = new ArrayList<>();
        for (Map.Entry<String, CompletableFuture<Optional<Rows.Player>>> e : lookups.entrySet()) {
            Optional<Rows.Player> found = e.getValue().join();
            if (found.isPresent()) {
                players.put(found.get().uuid(), found.get().name());
            } else {
                var cached = Bukkit.getOfflinePlayerIfCached(e.getKey()); // joined before, but not seen by this plugin yet
                if (cached != null && cached.getName() != null) players.put(cached.getUniqueId(), cached.getName());
                else unknownPlayers.add(e.getKey());
            }
        }

        int changed = 0, unchanged = 0;
        for (Map.Entry<UUID, String> pl : players.entrySet()) {
            territory.noteName(pl.getKey(), pl.getValue());
            for (String key : countryKeys) {
                boolean did = add
                        ? territory.addRole(key, pl.getKey(), dev.statemarkers.territory.Territory.Role.OWNER) == dev.statemarkers.territory.Territory.Result.OK
                        : territory.removeRole(key, pl.getKey(), dev.statemarkers.territory.Territory.Role.OWNER);
                if (did) changed++;
                else unchanged++;
            }
        }

        if (!players.isEmpty() && !countryKeys.isEmpty()) {
            sender.sendMessage(Component.text((add ? "Added " : "Removed ") + changed + " ownership(s): " + players.size() + " player(s) x "
                    + countryKeys.size() + " country(ies)" + (unchanged > 0 ? " (" + unchanged + (add ? " already owners" : " were not owners") + ")" : "") + ".",
                    changed > 0 ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
        }
        if (!unknownPlayers.isEmpty()) {
            sender.sendMessage(Component.text("Players not found (they must have joined once): " + String.join(", ", unknownPlayers), NamedTextColor.RED));
        }
        if (!unknownCountries.isEmpty()) {
            sender.sendMessage(Component.text("Countries not found: " + String.join(", ", unknownCountries), NamedTextColor.RED));
        }
    }

    /** Shows how a country's block count was made up - to track down numbers that look wrong. */
    private void sizeReport(CommandSender sender, String query) {
        Settings s = plugin.settings();
        String q = query.toLowerCase(Locale.ROOT);
        List<Region> matches = new ArrayList<>();
        for (Region r : plugin.index().all()) {
            if (s.nameOf(r).toLowerCase(Locale.ROOT).contains(q) || r.label.toLowerCase(Locale.ROOT).contains(q)) matches.add(r);
        }
        if (matches.isEmpty()) {
            sender.sendMessage(Component.text("No marker matches '" + query + "'.", NamedTextColor.RED));
            return;
        }
        String key = s.nameOf(matches.get(0));
        Countries.Info info = plugin.territory().infos().get(key);
        sender.sendMessage(Component.text("Country '" + key + "': " + matches.size() + " marker(s), size " + (info == null ? "?" : info.size())
                + " blocks (gui.size-mode: " + s.sizeMode + ")", NamedTextColor.GOLD));
        int shown = 0;
        for (Region r : matches) {
            if (shown++ >= 12) {
                sender.sendMessage(Component.text(" ... and " + (matches.size() - 12) + " more markers", NamedTextColor.DARK_GRAY));
                break;
            }
            String detail = r.detail.replace("\n", " | ");
            if (detail.length() > 45) detail = detail.substring(0, 45) + "...";
            sender.sendMessage(Component.text(" " + r.key + "  detail=\"" + detail + "\"  parsed="
                    + (r.detailSize >= 0 ? r.detailSize : "none") + "  polygon=" + Math.round(r.area), NamedTextColor.GRAY));
        }
    }

    private boolean requireAdmin(CommandSender sender) {
        if (admin(sender)) return true;
        sender.sendMessage(gui.text("cmd.no-permission"));
        return false;
    }

    private void lookup(Player p, String[] args) {
        if (args.length >= 2 && admin(p)) { // /statemarkers lookup <name> - straight to that player's log
            String name = args[1];
            plugin.database().findPlayer(name).whenComplete((found, error) -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (error != null) {
                    p.sendMessage(gui.text("cmd.db-error"));
                } else if (found.isPresent()) {
                    gui.openLookupFor(p, found.get().uuid(), found.get().name());
                } else {
                    p.sendMessage(gui.text("cmd.player-not-found", Placeholder.unparsed("name", name)));
                }
            }));
            return;
        }
        gui.openLookup(p);
    }

    private void mode(Player p, String[] args) {
        if (args.length < 2) {
            gui.openModes(p);
            return;
        }
        NotifyMode mode = NotifyMode.parse(args[1]);
        if (mode == null) {
            p.sendMessage(gui.text("cmd.mode-unknown"));
            return;
        }
        gui.setMode(p, mode);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.addAll(List.of("lookup", "top", "mode", "unions"));
            if (admin(sender)) out.addAll(List.of("reload", "info", "where", "size", "stateowner"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("mode")) {
            for (NotifyMode m : NotifyMode.values()) out.add(m.name().toLowerCase(Locale.ROOT));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("stateowner") && admin(sender)) {
            out.addAll(List.of("add", "remove"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("lookup") && admin(sender)) {
            for (Player online : Bukkit.getOnlinePlayers()) out.add(online.getName());
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(typed));
        return out;
    }
}
