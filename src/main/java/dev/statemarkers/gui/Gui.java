package dev.statemarkers.gui;

import dev.statemarkers.StateMarkersPlugin;
import dev.statemarkers.db.NotifyMode;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.function.Consumer;

/**
 * Entry point of the GUI system: opens menus, remembers each player's navigation path (for Back / Home),
 * takes chat input for searches and routes inventory clicks.
 * Everything here runs on the main server thread.
 */
public final class Gui implements Listener {

    public static final String ADMIN_PERMISSION = "statemarkers.admin";

    final StateMarkersPlugin plugin;
    final Messages msg;

    private final Map<UUID, Deque<Menu>> stacks = new HashMap<>();
    private final Set<UUID> switching = new HashSet<>();
    private final Map<UUID, Prompt> prompts = new java.util.concurrent.ConcurrentHashMap<>();
    private BukkitTask ticker;

    private record Prompt(Consumer<String> onText, BukkitTask timeout) {}

    public Gui(StateMarkersPlugin plugin) {
        this.plugin = plugin;
        this.msg = new Messages(plugin);
    }

    public void start() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tickMenus, 20L, 20L);
    }

    public void shutdown() {
        if (ticker != null) ticker.cancel();
        for (UUID id : new ArrayList<>(stacks.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.closeInventory();
        }
        for (Prompt prompt : prompts.values()) prompt.timeout().cancel();
        prompts.clear();
        stacks.clear();
    }

    /** A text from messages.yml (for the command and territory classes). */
    public net.kyori.adventure.text.Component text(String key, net.kyori.adventure.text.minimessage.tag.resolver.TagResolver... resolvers) {
        return msg.c(key, resolvers);
    }

    public void reloadMessages() {
        msg.reload();
    }

    // ---- opening the menus (used by the commands) -------------------------------------------------

    /** The lookup hub: everybody gets it (own visits, profiles, countries); admins get more buttons. */
    public void openLookup(Player viewer) {
        open(viewer, new LookupRootMenu(this, viewer));
    }

    public void openLookupFor(Player viewer, UUID target, String targetName) {
        if (!isAdmin(viewer) && !target.equals(viewer.getUniqueId())) { // players may only ever see themselves
            target = viewer.getUniqueId();
            targetName = viewer.getName();
        }
        open(viewer, new VisitListMenu(this, viewer, target, targetName));
    }

    public void openTop(Player viewer) {
        open(viewer, new PlacePickerMenu(this, viewer));
    }

    public void openModes(Player viewer) {
        open(viewer, new ModeMenu(this, viewer));
    }

    public void openUnions(Player viewer) {
        open(viewer, new UnionsRootMenu(this, viewer));
    }

    public boolean isAdmin(Player p) {
        return p.hasPermission(ADMIN_PERMISSION);
    }

    // ---- navigation ----------------------------------------------------------------------------------

    void open(Player p, Menu menu) {
        stacks.computeIfAbsent(p.getUniqueId(), id -> new ArrayDeque<>()).push(menu);
        show(p, menu);
        menu.onOpen();
    }

    /** Swaps the menu on top of the path for a new one (used after a rename, so the title is right). */
    void replace(Player p, Menu menu) {
        Deque<Menu> stack = stacks.computeIfAbsent(p.getUniqueId(), id -> new ArrayDeque<>());
        if (!stack.isEmpty()) stack.pop();
        stack.push(menu);
        show(p, menu);
        menu.onOpen();
    }

    void back(Player p) {
        Deque<Menu> stack = stacks.get(p.getUniqueId());
        if (stack == null || stack.size() <= 1) {
            closeKeepingNothing(p);
            return;
        }
        stack.pop();
        Menu top = stack.peek();
        top.onResume();
        show(p, top);
    }

    void home(Player p) {
        Deque<Menu> stack = stacks.get(p.getUniqueId());
        if (stack == null || stack.isEmpty()) return;
        while (stack.size() > 1) stack.pop();
        Menu top = stack.peek();
        top.onResume();
        show(p, top);
    }

    private void closeKeepingNothing(Player p) {
        stacks.remove(p.getUniqueId());
        p.closeInventory();
    }

    private void reopenTop(Player p) {
        Deque<Menu> stack = stacks.get(p.getUniqueId());
        if (stack != null && !stack.isEmpty()) show(p, stack.peek());
    }

    /** Opening an inventory closes the old one first; 'switching' tells the close handler not to forget the path. */
    private void show(Player p, Menu menu) {
        switching.add(p.getUniqueId());
        try {
            p.openInventory(menu.getInventory());
        } finally {
            switching.remove(p.getUniqueId());
        }
    }

    // ---- chat prompts (search boxes) -------------------------------------------------------------------

    /** Closes the menu, asks for a line of chat, passes it to onText, then reopens the menu. "cancel" aborts. */
    void prompt(Player p, String messageKey, Consumer<String> onText) {
        UUID id = p.getUniqueId();
        Prompt old = prompts.remove(id);
        if (old != null) old.timeout().cancel();

        switching.add(id);
        try {
            p.closeInventory();
        } finally {
            switching.remove(id);
        }
        p.sendMessage(msg.c(messageKey));

        long ticks = plugin.settings().promptTimeoutSeconds * 20L;
        BukkitTask timeout = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (prompts.remove(id) != null) {
                p.sendMessage(msg.c("prompt.timeout"));
                reopenTop(p);
            }
        }, ticks);
        prompts.put(id, new Prompt(onText, timeout));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        if (!prompts.containsKey(p.getUniqueId())) return; // chat events run on another thread, hence the concurrent map
        e.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        sync(() -> {
            Prompt prompt = prompts.remove(p.getUniqueId());
            if (prompt == null) return;
            prompt.timeout().cancel();
            if (!text.equalsIgnoreCase("cancel")) prompt.onText().accept(text);
            reopenTop(p);
        });
    }

    // ---- inventory events -------------------------------------------------------------------------------

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu menu)) return;
        e.setCancelled(true); // nothing can be taken out of, or shift-clicked into, a menu
        if (e.getClickedInventory() == e.getInventory()) menu.handleClick(e);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu)) return;
        UUID id = e.getPlayer().getUniqueId();
        if (!switching.contains(id)) stacks.remove(id); // closed with Esc: forget the navigation path
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        stacks.remove(id);
        Prompt prompt = prompts.remove(id);
        if (prompt != null) prompt.timeout().cancel();
    }

    private void tickMenus() {
        for (Map.Entry<UUID, Deque<Menu>> entry : stacks.entrySet()) {
            Menu top = entry.getValue().peek();
            Player p = Bukkit.getPlayer(entry.getKey());
            if (top != null && p != null && p.getOpenInventory().getTopInventory().getHolder() == top) top.tick();
        }
    }

    /** Runs on the main thread (used when a database result arrives on the DB thread). */
    void sync(Runnable task) {
        try {
            Bukkit.getScheduler().runTask(plugin, task);
        } catch (IllegalStateException | org.bukkit.plugin.IllegalPluginAccessException ignored) {
            // plugin is shutting down - nobody is waiting for this any more
        }
    }

    // ---- personal notification mode (shared by the command and the mode menu) -------------------------

    public void setMode(Player p, NotifyMode mode) {
        plugin.setMode(p, mode);
        p.sendMessage(msg.c("cmd.mode-set", Messages.p("mode", msg.plain("mode." + mode.name().toLowerCase(Locale.ROOT) + ".name"))));
    }
}
