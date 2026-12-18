package dev.statemarkers.config;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Everything the player sees/hears for ONE event (entering or leaving). Five independent channels:
 * chat, title, action bar (the "hotbar" text), boss bar and sound - mix them however you like.
 *
 * {@link #parse} layers a config section on top of a fallback. That is how per-region overrides work:
 * you only write the fields you want to change.
 */
public record Presentation(ChatCfg chat, TitleCfg title, ActionBarCfg actionBar, BossCfg boss, SoundCfg sound) {

    public record ChatCfg(boolean enabled, List<String> lines) {}

    public record TitleCfg(boolean enabled, String title, String subtitle, int fadeIn, int stay, int fadeOut) {}

    public record ActionBarCfg(boolean enabled, String message) {}

    public record BossCfg(boolean enabled, String title, BossBar.Color color, BossBar.Overlay overlay,
                          int durationTicks, float progress) {}

    public record SoundCfg(boolean enabled, String key, float volume, float pitch) {}

    /** Built-in defaults, used when config.yml is missing a section. */
    public static Presentation defaults(boolean enter) {
        String verb = enter ? "Entering" : "Leaving";
        return new Presentation(
                new ChatCfg(true, List.of("<gray>" + verb + " <gold><name></gold>")),
                new TitleCfg(false, "<gold><name>", "<gray>" + verb + " territory", 10, 40, 10),
                new ActionBarCfg(false, "<gold><name>"),
                new BossCfg(false, "<gold><name>", BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS, 100, 1.0f),
                new SoundCfg(false, "entity.experience_orb.pickup", 1.0f, 1.0f));
    }

    public static Presentation parse(ConfigurationSection s, Presentation fb) {
        if (s == null) return fb;
        return new Presentation(
                parseChat(s.getConfigurationSection("chat"), fb.chat),
                parseTitle(s.getConfigurationSection("title"), fb.title),
                parseActionBar(s.getConfigurationSection("actionbar"), fb.actionBar),
                parseBoss(s.getConfigurationSection("bossbar"), fb.boss),
                parseSound(s.getConfigurationSection("sound"), fb.sound));
    }

    private static ChatCfg parseChat(ConfigurationSection c, ChatCfg fb) {
        if (c == null) return fb;
        List<String> lines = fb.lines();
        Object raw = c.get("message");
        if (raw instanceof String str) {
            lines = List.of(str);
        } else if (raw instanceof List<?> list) {
            List<String> tmp = new ArrayList<>();
            for (Object o : list) tmp.add(String.valueOf(o));
            lines = List.copyOf(tmp);
        }
        return new ChatCfg(c.getBoolean("enabled", fb.enabled()), lines);
    }

    private static TitleCfg parseTitle(ConfigurationSection c, TitleCfg fb) {
        if (c == null) return fb;
        return new TitleCfg(c.getBoolean("enabled", fb.enabled()),
                c.getString("title", fb.title()), c.getString("subtitle", fb.subtitle()),
                Math.max(0, c.getInt("fade-in", fb.fadeIn())), Math.max(0, c.getInt("stay", fb.stay())),
                Math.max(0, c.getInt("fade-out", fb.fadeOut())));
    }

    private static ActionBarCfg parseActionBar(ConfigurationSection c, ActionBarCfg fb) {
        if (c == null) return fb;
        return new ActionBarCfg(c.getBoolean("enabled", fb.enabled()), c.getString("message", fb.message()));
    }

    private static BossCfg parseBoss(ConfigurationSection c, BossCfg fb) {
        if (c == null) return fb;
        float progress = (float) Math.max(0.0, Math.min(1.0, c.getDouble("progress", fb.progress())));
        return new BossCfg(c.getBoolean("enabled", fb.enabled()), c.getString("title", fb.title()),
                parseEnum(BossBar.Color.class, c.getString("color"), fb.color()),
                parseEnum(BossBar.Overlay.class, c.getString("overlay"), fb.overlay()),
                Math.max(1, c.getInt("duration-ticks", fb.durationTicks())), progress);
    }

    private static SoundCfg parseSound(ConfigurationSection c, SoundCfg fb) {
        if (c == null) return fb;
        return new SoundCfg(c.getBoolean("enabled", fb.enabled()), c.getString("key", fb.key()),
                (float) c.getDouble("volume", fb.volume()), (float) c.getDouble("pitch", fb.pitch()));
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String name, E fallback) {
        if (name == null) return fallback;
        try {
            return Enum.valueOf(type, name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
