package dev.statemarkers;

import dev.statemarkers.config.Settings;
import dev.statemarkers.db.NotifyMode;
import dev.statemarkers.gui.Gui;
import dev.statemarkers.region.Region;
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
import java.util.List;
import java.util.Locale;

/**
 * /statemarkers lookup [player] | top | mode [mode]          (everybody)
 * /statemarkers reload | info | where                         (statemarkers.admin)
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
            case "lookup", "top", "mode" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(gui.text("cmd.players-only"));
                    return true;
                }
                switch (sub) {
                    case "lookup" -> lookup(p, args);
                    case "top" -> gui.openTop(p);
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
            default -> sender.sendMessage(gui.text(admin(sender) ? "cmd.usage-admin" : "cmd.usage", Placeholder.unparsed("label", label)));
        }
        return true;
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
        gui.openLookup(p); // admins get the chooser, everybody else their own log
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
            out.addAll(List.of("lookup", "top", "mode"));
            if (admin(sender)) out.addAll(List.of("reload", "info", "where"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("mode")) {
            for (NotifyMode m : NotifyMode.values()) out.add(m.name().toLowerCase(Locale.ROOT));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("lookup") && admin(sender)) {
            for (Player online : Bukkit.getOnlinePlayers()) out.add(online.getName());
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(typed));
        return out;
    }
}
