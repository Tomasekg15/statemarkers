package dev.statemarkers.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Every text the GUI and the player commands show lives in plugins/StateMarkers/messages.yml (MiniMessage format),
 * so you can translate it (e.g. to Czech) or restyle it without touching code.
 * Keys that are missing from your file fall back to the copy inside the jar, so updates never break a custom file.
 */
public final class Messages {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final JavaPlugin plugin;
    private final Set<String> warned = new HashSet<>();
    private YamlConfiguration yaml;

    public Messages(JavaPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) plugin.saveResource("messages.yml", false);
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        InputStream in = plugin.getResource("messages.yml");
        if (in != null) y.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
        this.yaml = y;
    }

    public String raw(String key) {
        String s = yaml.getString(key);
        if (s == null) {
            if (warned.add(key)) plugin.getLogger().warning("Missing text in messages.yml: " + key);
            return "<red>[" + key + "]";
        }
        return s;
    }

    /** One line. Italic is switched off because item names/lore are italic by default in Minecraft. */
    public Component c(String key, TagResolver... resolvers) {
        return MM.deserialize(raw(key), TagResolver.resolver(resolvers))
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /** A list of lines (or one string) from messages.yml, e.g. an item's lore. */
    public List<Component> list(String key, TagResolver... resolvers) {
        List<String> lines;
        if (yaml.isList(key)) {
            lines = yaml.getStringList(key);
        } else if (yaml.getString(key) != null) {
            lines = List.of(yaml.getString(key));
        } else {
            if (warned.add(key)) plugin.getLogger().warning("Missing text in messages.yml: " + key);
            lines = List.of();
        }
        TagResolver all = TagResolver.resolver(resolvers);
        List<Component> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            out.add(MM.deserialize(line, all).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        }
        return out;
    }

    public String plain(String key, TagResolver... resolvers) {
        return PlainTextComponentSerializer.plainText().serialize(c(key, resolvers));
    }

    /** {@code <key>} becomes the value, inserted as plain text (never interpreted as formatting). */
    public static TagResolver p(String key, String value) {
        return Placeholder.unparsed(key, value);
    }

    /** Like {@link #p} but the value may itself contain MiniMessage tags. */
    public static TagResolver pf(String key, String miniMessage) {
        return Placeholder.parsed(key, miniMessage);
    }
}
