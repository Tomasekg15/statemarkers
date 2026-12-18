package dev.statemarkers.gui;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.List;
import java.util.UUID;

final class Items {
    private Items() {}

    static ItemStack make(Material material, Component name, List<Component> lore, boolean glow) {
        return make(new ItemStack(material), name, lore, glow);
    }

    /** Same, but starting from a ready-made item (a flag banner, ...). The item is copied, never modified. */
    static ItemStack make(ItemStack base, Component name, List<Component> lore, boolean glow) {
        ItemStack item = base.clone();
        ItemMeta meta = item.getItemMeta();
        if (name != null) meta.displayName(name);
        if (lore != null && !lore.isEmpty()) meta.lore(lore);
        if (glow) meta.setEnchantmentGlintOverride(true);
        item.setItemMeta(meta);
        return item;
    }

    /** A dyed leather horse armour in exactly this colour - used as a colour swatch/preview. */
    static ItemStack dye(int rgb, Component name, List<Component> lore, boolean glow) {
        ItemStack item = new ItemStack(Material.LEATHER_HORSE_ARMOR);
        LeatherArmorMeta meta = (LeatherArmorMeta) item.getItemMeta();
        meta.setColor(Color.fromRGB(rgb & 0xFFFFFF));
        meta.addItemFlags(ItemFlag.HIDE_DYE, ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        if (name != null) meta.displayName(name);
        if (lore != null && !lore.isEmpty()) meta.lore(lore);
        if (glow) meta.setEnchantmentGlintOverride(true);
        item.setItemMeta(meta);
        return item;
    }

    static ItemStack head(UUID owner, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) item.getItemMeta();
        meta.setOwningPlayer(Bukkit.getOfflinePlayer(owner));
        if (name != null) meta.displayName(name);
        if (lore != null && !lore.isEmpty()) meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    /** Dark glass pane with an empty name - background for the bottom row. */
    static ItemStack filler() {
        return make(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), null, false);
    }
}
