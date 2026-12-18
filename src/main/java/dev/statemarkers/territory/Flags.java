package dev.statemarkers.territory;

import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.block.banner.PatternType;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BannerMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Country flags as banner items. The list lives in plugins/StateMarkers/flags.yml, one line per flag:
 *
 *   "Germany, Deutschland = red ; stripe_top:black, stripe_bottom:yellow"          (short form)
 *   'Germany = /give @p minecraft:red_banner[banner_patterns=[{pattern:"minecraft:stripe_top",color:"black"}]] 1'
 *                                                                                  (a /give command pasted from mcgic.com)
 *
 * Names are matched ignoring case, accents and punctuation, so "Česko", "cesko" and "CESKO" are the same.
 * The jar contains a built-in list; your own flags.yml is loaded on top of it, so your lines always win.
 */
public final class Flags {

    private record Layer(String pattern, DyeColor color) {}

    private record Spec(Material base, List<Layer> layers) {}

    private static final Pattern GIVE_BASE = Pattern.compile("minecraft:([a-z_]+?)_banner");
    private static final Pattern OBJECT = Pattern.compile("\\{([^{}]*)\\}");
    private static final Pattern PATTERN_ID = Pattern.compile("pattern\\s*:\\s*\"?(?:minecraft:)?([a-z_]+)\"?");
    private static final Pattern COLOR_ID = Pattern.compile("color\\s*:\\s*\"?([a-z_]+)\"?");

    private final JavaPlugin plugin;
    private Map<String, Spec> specs = Map.of();
    private final Map<String, ItemStack> cache = new HashMap<>();   // main thread only
    private final Set<String> warned = new HashSet<>();

    public Flags(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "flags.yml");
        if (!file.exists()) plugin.saveResource("flags.yml", false);
        Map<String, Spec> out = new HashMap<>();
        InputStream in = plugin.getResource("flags.yml");
        if (in != null) {
            load(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)), out, "built-in flags");
        }
        load(YamlConfiguration.loadConfiguration(file), out, "flags.yml");
        specs = out;
        cache.clear();
        warned.clear();
        plugin.getLogger().info("Loaded " + out.size() + " flag names.");
    }

    /** A banner for the first name that has a flag, or null if none of them has. */
    public ItemStack item(String... names) {
        for (String n : names) {
            if (n == null) continue;
            String k = normalize(n);
            Spec spec = specs.get(k);
            if (spec == null) continue;
            ItemStack cached = cache.get(k);
            if (cached == null) {
                cached = build(spec);
                cache.put(k, cached);
            }
            return cached.clone();
        }
        return null;
    }

    // ---- reading flags.yml ---------------------------------------------------------------------------

    private void load(YamlConfiguration yaml, Map<String, Spec> out, String source) {
        for (String line : yaml.getStringList("flags")) {
            int eq = line.indexOf('=');
            if (eq <= 0) {
                plugin.getLogger().warning("[" + source + "] flag line needs 'Name = definition': " + shorten(line));
                continue;
            }
            Spec spec = parse(line.substring(eq + 1).trim());
            if (spec == null) {
                plugin.getLogger().warning("[" + source + "] could not read this flag: " + shorten(line));
                continue;
            }
            for (String name : line.substring(0, eq).split(",")) {
                String k = normalize(name);
                if (!k.isEmpty()) out.put(k, spec);
            }
        }
    }

    private static Spec parse(String def) {
        return def.contains("banner") ? parseGive(def) : parseShort(def);
    }

    /** "red ; stripe_top:black, stripe_bottom:yellow" */
    private static Spec parseShort(String def) {
        String[] parts = def.split(";", 2);
        Material base = banner(parts[0]);
        if (base == null) return null;
        List<Layer> layers = new ArrayList<>();
        if (parts.length > 1) {
            for (String token : parts[1].split(",")) {
                String t = token.trim().replace("minecraft:", "");
                if (t.isEmpty()) continue;
                int colon = t.indexOf(':');
                if (colon <= 0) return null;
                DyeColor color = dye(t.substring(colon + 1));
                if (color == null) return null;
                layers.add(new Layer(t.substring(0, colon).trim().toLowerCase(Locale.ROOT), color));
            }
        }
        return new Spec(base, layers);
    }

    /** /give @p minecraft:red_banner[banner_patterns=[{pattern:"minecraft:stripe_top",color:"black"}, ...]] 1 */
    private static Spec parseGive(String def) {
        Matcher bm = GIVE_BASE.matcher(def);
        if (!bm.find()) return null;
        Material base = banner(bm.group(1));
        if (base == null) return null;
        List<Layer> layers = new ArrayList<>();
        int start = def.indexOf("banner_patterns");
        if (start >= 0) {
            Matcher om = OBJECT.matcher(def.substring(start));
            while (om.find()) {
                String obj = om.group(1);
                Matcher p = PATTERN_ID.matcher(obj), c = COLOR_ID.matcher(obj);
                if (!p.find() || !c.find()) continue;
                DyeColor color = dye(c.group(1));
                if (color != null) layers.add(new Layer(p.group(1), color));
            }
        }
        return new Spec(base, layers);
    }

    private static Material banner(String color) {
        Material m = Material.matchMaterial(color.trim().toUpperCase(Locale.ROOT) + "_BANNER");
        return m != null && m.name().endsWith("_BANNER") && !m.name().endsWith("_WALL_BANNER") ? m : null;
    }

    private static DyeColor dye(String name) {
        try {
            return DyeColor.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ---- building the item ---------------------------------------------------------------------------

    private ItemStack build(Spec spec) {
        ItemStack item = new ItemStack(spec.base());
        if (!(item.getItemMeta() instanceof BannerMeta meta)) return item;
        for (Layer layer : spec.layers()) {
            PatternType type = Registry.BANNER_PATTERN.get(NamespacedKey.minecraft(layer.pattern()));
            if (type == null) {
                if (warned.add(layer.pattern())) plugin.getLogger().warning("Unknown banner pattern in flags: '" + layer.pattern() + "'");
                continue;
            }
            meta.addPattern(new org.bukkit.block.banner.Pattern(layer.color(), type));
        }
        meta.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP); // hides the "Stripe: black" tooltip lines
        item.setItemMeta(meta);
        return item;
    }

    /** lower case, no accents, only letters and digits. */
    static String normalize(String s) {
        String d = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return d.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String shorten(String s) {
        return s.length() > 70 ? s.substring(0, 70) + "..." : s;
    }
}
