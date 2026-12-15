package dev.statemarkers;

import dev.statemarkers.config.Presentation;
import dev.statemarkers.db.NotifyMode;
import dev.statemarkers.region.Region;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

/**
 * Shows a {@link Presentation} to a player. Text uses MiniMessage, e.g. "<gold><bold><name>".
 * Placeholders: <name> <other> <set> <marker> <player>
 *
 * The player's personal mode decides what is actually shown:
 *   DEFAULT = everything the config enables      OFF = nothing
 *   SILENT  = everything except the sound        DO_NOT_DISTURB = only a chat message, no sound
 * (placeholder values are inserted as plain text, so a weird BlueMap label can never inject formatting).
 */
final class Notifier {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final StateMarkersPlugin plugin;
    private final Set<String> badSoundKeys = new HashSet<>();

    Notifier(StateMarkersPlugin plugin) {
        this.plugin = plugin;
    }

    /** @param base the global enter/leave presentation - its chat text is the fallback for DO_NOT_DISTURB */
    void send(Player p, PlayerState st, NotifyMode mode, Presentation pr, Presentation base,
              String name, String other, Region region) {
        if (mode == NotifyMode.OFF) return;
        TagResolver ph = TagResolver.resolver(
                Placeholder.unparsed("name", name),
                Placeholder.unparsed("other", other),
                Placeholder.unparsed("set", region.setId),
                Placeholder.unparsed("marker", region.markerId),
                Placeholder.unparsed("player", p.getName()));

        boolean dnd = mode == NotifyMode.DO_NOT_DISTURB;
        Presentation.ChatCfg chat = pr.chat();
        if (chat.enabled() || dnd) {
            // do-not-disturb always gets its chat line, even where the config switched chat off
            for (String line : (chat.enabled() ? chat : base.chat()).lines()) p.sendMessage(MM.deserialize(line, ph));
        }
        if (dnd) return;

        Presentation.TitleCfg t = pr.title();
        if (t.enabled()) {
            p.showTitle(Title.title(MM.deserialize(t.title(), ph), MM.deserialize(t.subtitle(), ph),
                    Title.Times.times(ticks(t.fadeIn()), ticks(t.stay()), ticks(t.fadeOut()))));
        }

        Presentation.ActionBarCfg ab = pr.actionBar();
        if (ab.enabled()) p.sendActionBar(MM.deserialize(ab.message(), ph));

        Presentation.BossCfg b = pr.boss();
        if (b.enabled()) {
            st.hideBar(p); // replace any bar that is still showing
            BossBar bar = BossBar.bossBar(MM.deserialize(b.title(), ph), b.progress(), b.color(), b.overlay());
            p.showBossBar(bar);
            st.bar = bar;
            st.barTask = Bukkit.getScheduler().runTaskLater(plugin, () -> st.hideBar(p), b.durationTicks());
        }

        Presentation.SoundCfg s = pr.sound();
        if (s.enabled() && mode == NotifyMode.DEFAULT) playSound(p, s);
    }

    private void playSound(Player p, Presentation.SoundCfg s) {
        try {
            p.playSound(Sound.sound(Key.key(s.key()), Sound.Source.MASTER, s.volume(), s.pitch()));
        } catch (RuntimeException e) { // invalid key format
            if (badSoundKeys.add(s.key())) plugin.getLogger().warning("Invalid sound key in config: '" + s.key() + "'");
        }
    }

    private static Duration ticks(int ticks) {
        return Duration.ofMillis(ticks * 50L);
    }
}
