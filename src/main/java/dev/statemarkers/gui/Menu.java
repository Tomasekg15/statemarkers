package dev.statemarkers.gui;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Base class of every menu. A menu is an inventory plus a map "slot -> what happens on click".
 * Menus keep their own state (page, filters), so "Back" returns you to exactly what you left.
 */
abstract class Menu implements InventoryHolder {

    /** Bottom row of a 6-row menu. */
    static final int BACK = 45, HOME = 46;

    protected final Gui gui;
    protected final Player viewer;
    private final Inventory inventory;
    private final int size;
    private final Map<Integer, Consumer<InventoryClickEvent>> actions = new HashMap<>();
    private int loadSeq;

    protected Menu(Gui gui, Player viewer, int rows, Component title) {
        this.gui = gui;
        this.viewer = viewer;
        this.size = rows * 9;
        this.inventory = Bukkit.createInventory(this, size, title);
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    /** First time this menu is shown. Start loading data here. */
    protected void onOpen() {}

    /** The player came back to this menu with Back/Home (something may have changed meanwhile - redraw here). */
    protected void onResume() {}

    /** Called once per second while the menu is on screen (for live clocks). */
    protected void tick() {}

    final void handleClick(InventoryClickEvent e) {
        Consumer<InventoryClickEvent> action = actions.get(e.getSlot());
        if (action != null) action.accept(e);
    }

    protected final void set(int slot, ItemStack item) {
        inventory.setItem(slot, item);
        actions.remove(slot);
    }

    protected final void set(int slot, ItemStack item, Consumer<InventoryClickEvent> onClick) {
        inventory.setItem(slot, item);
        actions.put(slot, onClick);
    }

    protected final void clearRange(int from, int toInclusive) {
        for (int i = from; i <= toInclusive; i++) set(i, null);
    }

    protected final void fillRange(int from, int toInclusive) {
        for (int i = from; i <= toInclusive; i++) set(i, Items.filler());
    }

    protected final int footerStart() {
        return size - 9;
    }

    /** Back + Home in the first two slots of the bottom row, filler everywhere else. */
    protected final void navigation() {
        int row = footerStart();
        fillRange(row, size - 1);
        set(row, Items.make(org.bukkit.Material.ARROW, gui.msg.c("nav.back"), gui.msg.list("nav.back-lore"), false), e -> gui.back(viewer));
        set(row + 1, Items.make(org.bukkit.Material.OAK_DOOR, gui.msg.c("nav.home"), gui.msg.list("nav.home-lore"), false), e -> gui.home(viewer));
    }

    protected final void showLoading() {
        set(size / 2 - 5, Items.make(org.bukkit.Material.CLOCK, gui.msg.c("nav.loading"), null, false));
    }

    /**
     * Runs a database query in the background and hands the result to {@code onMain} on the server thread.
     * If a newer load was started in the meantime, the older result is dropped.
     */
    protected final <T> void load(CompletableFuture<T> future, Consumer<T> onMain) {
        int seq = ++loadSeq;
        future.whenComplete((value, error) -> gui.sync(() -> {
            if (seq != loadSeq) return;
            if (error != null) {
                gui.plugin.getLogger().warning("History query failed: " + error);
                viewer.sendMessage(gui.msg.c("cmd.db-error"));
                return;
            }
            onMain.accept(value);
        }));
    }
}
