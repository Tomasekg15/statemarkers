package dev.statemarkers.gui;

import dev.statemarkers.territory.Territory;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

import static dev.statemarkers.gui.Messages.p;

/**
 * Country administration. Visible to owners, trusted players and admins; what each may change:
 *   owners list       - admin
 *   trusted list      - owner, admin
 *   forbidden list    - admin only
 *   name / colour / welcome message - owner, admin, and trusted players (config: territory.trusted-can-edit-appearance)
 * Everybody with access can SEE all three lists. Permissions are checked again on every click.
 */
final class CountryAdminMenu extends Menu {

    private static final int INFO = 4, OWNERS = 10, TRUSTED = 12, FORBIDDEN = 14, NAME = 19, COLOR = 21, WELCOME = 23, TOGGLE = 25;

    private final String key;

    CountryAdminMenu(Gui gui, Player viewer, String key) {
        super(gui, viewer, 4, gui.msg.c("admin.title", p("country", gui.plugin.territory().displayName(key))));
        this.key = key;
        render();
    }

    @Override
    protected void onResume() {
        render();
    }

    private void render() {
        Territory t = gui.plugin.territory();
        fillRange(0, 35);
        navigation();
        if (!t.canViewLog(viewer, key)) {
            set(13, Items.make(Material.BARRIER, gui.msg.c("visits.no-access"), gui.msg.list("visits.no-access-lore"), false));
            return;
        }
        Territory.Country c = t.existing(key);
        boolean welcomeOn = c != null && c.welcomeOn();
        String welcome = c == null || c.welcome() == null || c.welcome().isBlank() ? null : c.welcome();

        // info
        List<Component> lore = new ArrayList<>();
        lore.add(gui.msg.c("admin.info-key", p("key", key)));
        lore.add(gui.msg.c("admin.info-owners", p("owners", c == null || c.owners().isEmpty() ? gui.msg.plain("visits.no-owners") : t.namesOf(c.owners()))));
        Territory.Union u = t.unionOf(key);
        if (u != null) lore.add(gui.msg.c("admin.info-union", p("union", u.name())));
        var info = t.infos().get(key);
        if (info != null) lore.add(gui.msg.c("admin.info-size", p("size", Fmt.number(info.size()))));
        set(INFO, Items.make(t.iconOf(key), gui.msg.c("top.place-name", p("place", t.displayName(key))), lore, false));

        // the three lists
        set(OWNERS, Items.make(Material.GOLD_INGOT, gui.msg.c("admin.owners", p("count", String.valueOf(c == null ? 0 : c.owners().size()))),
                gui.msg.list(t.canEditOwners(viewer) ? "admin.list-edit" : "admin.list-view"), false),
                e -> gui.open(viewer, new PlayerSetMenu(gui, viewer, key, Territory.Role.OWNER)));
        set(TRUSTED, Items.make(Material.EMERALD, gui.msg.c("admin.trusted", p("count", String.valueOf(c == null ? 0 : c.trusted().size()))),
                gui.msg.list(t.canEditTrusted(viewer, key) ? "admin.list-edit" : "admin.list-view"), false),
                e -> gui.open(viewer, new PlayerSetMenu(gui, viewer, key, Territory.Role.TRUSTED)));
        set(FORBIDDEN, Items.make(Material.IRON_BARS, gui.msg.c("admin.forbidden", p("count", String.valueOf(c == null ? 0 : c.forbidden().size()))),
                gui.msg.list(t.canEditForbidden(viewer) ? "admin.list-edit" : "admin.list-view"), false),
                e -> gui.open(viewer, new PlayerSetMenu(gui, viewer, key, Territory.Role.FORBIDDEN)));

        // appearance
        boolean edit = t.canEditAppearance(viewer, key);
        String lockKey = edit ? null : "admin.locked";
        set(NAME, Items.make(Material.NAME_TAG, gui.msg.c("admin.name"),
                gui.msg.list(edit ? "admin.name-lore" : lockKey, p("name", t.displayName(key))), false), e -> editName());
        int rgb = c != null && c.color() != null ? c.color() : t.colorOf(key);
        set(COLOR, Items.dye(rgb, gui.msg.c("admin.color"),
                gui.msg.list(edit ? "admin.color-lore" : lockKey, p("hex", hex(rgb))), false), e -> editColor());
        set(WELCOME, Items.make(Material.WRITABLE_BOOK, gui.msg.c("admin.welcome"),
                gui.msg.list(edit ? (welcome == null ? "admin.welcome-lore-empty" : "admin.welcome-lore") : lockKey,
                        p("text", welcome == null ? "" : welcome)), false), e -> editWelcome());
        set(TOGGLE, Items.make(welcomeOn ? Material.LIME_DYE : Material.GRAY_DYE,
                gui.msg.c(welcomeOn ? "admin.welcome-on" : "admin.welcome-off"),
                gui.msg.list(edit ? "admin.welcome-toggle-lore" : lockKey), welcomeOn), e -> toggleWelcome());
    }

    static String hex(int rgb) {
        return String.format("#%06X", rgb & 0xFFFFFF);
    }

    private boolean allowed() {
        if (gui.plugin.territory().canEditAppearance(viewer, key)) return true;
        viewer.sendMessage(gui.msg.c("cmd.no-permission"));
        return false;
    }

    private void editName() {
        if (!allowed()) return;
        gui.prompt(viewer, "prompt.country-name", text -> {
            Territory t = gui.plugin.territory();
            if (!t.canEditAppearance(viewer, key)) return;
            String name = text.trim();
            if (name.equalsIgnoreCase("reset")) {
                t.setDisplayName(key, null);
                viewer.sendMessage(gui.msg.c("admin.name-reset"));
            } else if (name.isEmpty() || name.length() > 32) {
                viewer.sendMessage(gui.msg.c("admin.name-invalid"));
            } else if (t.nameTaken(name, key)) {
                viewer.sendMessage(gui.msg.c("admin.name-taken", p("name", name)));
            } else {
                t.setDisplayName(key, name);
                viewer.sendMessage(gui.msg.c("admin.name-set", p("name", name)));
            }
            gui.replace(viewer, new CountryAdminMenu(gui, viewer, key)); // new title
        });
    }

    private void editColor() {
        if (!allowed()) return;
        Territory t = gui.plugin.territory();
        Territory.Country c = t.existing(key);
        int start = c != null && c.color() != null ? c.color() : t.colorOf(key);
        gui.open(viewer, new ColorPickerMenu(gui, viewer, start, rgb -> t.setColor(key, rgb), () -> t.setColor(key, null)));
    }

    private void editWelcome() {
        if (!allowed()) return;
        gui.prompt(viewer, "prompt.welcome", text -> {
            Territory t = gui.plugin.territory();
            if (!t.canEditAppearance(viewer, key)) return;
            String s = text.trim();
            if (s.equalsIgnoreCase("clear")) {
                t.setWelcome(key, null);
                t.setWelcomeOn(key, false);
                viewer.sendMessage(gui.msg.c("admin.welcome-cleared"));
            } else if (s.isEmpty() || s.length() > 200) {
                viewer.sendMessage(gui.msg.c("admin.welcome-invalid"));
            } else {
                t.setWelcome(key, s);
                t.setWelcomeOn(key, true);
                viewer.sendMessage(gui.msg.c("admin.welcome-set"));
            }
            render();
        });
    }

    private void toggleWelcome() {
        if (!allowed()) return;
        Territory t = gui.plugin.territory();
        Territory.Country c = t.existing(key);
        if (c == null || c.welcome() == null || c.welcome().isBlank()) {
            viewer.sendMessage(gui.msg.c("admin.welcome-none"));
            return;
        }
        t.setWelcomeOn(key, !c.welcomeOn());
        render();
    }
}
