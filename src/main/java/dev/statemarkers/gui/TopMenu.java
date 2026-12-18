package dev.statemarkers.gui;

import dev.statemarkers.db.Rows;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static dev.statemarkers.gui.Messages.p;

/**
 * Leaderboard step 2: the ten players with the most time in one place.
 * 1st-3rd stand on a podium, 4th-10th in a centred row underneath:
 *
 *            .  .  .  .  H1 .  .  .  .
 *            .  .  .  H2 G  H3 .  .  .
 *            .  .  .  I  G  C  .  .  .
 *            .  r4 r5 r6 r7 r8 r9 r10 .      (row 5)
 */
final class TopMenu extends Menu {

    private static final int[] PODIUM_HEADS = {4, 12, 14};          // ranks 1, 2, 3
    private static final int FIRST_OF_ROW = 37;                      // ranks 4..10 -> slots 37..43
    private static final int INFO = 49, ME = 52;

    private record Result(List<Rows.Top> top, Rows.Top me) {}

    private final PlacePickerMenu.Place place;

    TopMenu(Gui gui, Player viewer, PlacePickerMenu.Place place) {
        super(gui, viewer, 6, gui.msg.c("top.title", p("place", place.name())));
        this.place = place;
    }

    @Override
    protected void onOpen() {
        navigation();
        showLoading();
        long now = System.currentTimeMillis();
        var db = gui.plugin.database();
        CompletableFuture<Result> future = db.top(place.dbPlace(), 10, now)
                .thenCombine(db.standing(place.dbPlace(), viewer.getUniqueId(), viewer.getName(), now), Result::new);
        load(future, this::render);
    }

    private void render(Result r) {
        clearRange(0, 44);
        navigation();
        set(INFO, Items.make(place.icon(), gui.msg.c("top.place-name", p("place", place.name())), place.lore(), false));

        if (r.top().isEmpty()) {
            set(22, Items.make(Material.BARRIER, gui.msg.c("top.empty"), gui.msg.list("top.empty-lore"), false));
        }
        for (Rows.Top t : r.top()) {
            int rank = t.rank();
            boolean podium = rank <= 3;
            var name = gui.msg.c(podium ? "top.head-name-podium" : "top.head-name", p("rank", String.valueOf(rank)), p("player", t.name()));
            var lore = gui.msg.list("top.head-lore", p("total", Fmt.duration(t.totalMs())), p("visits", String.valueOf(t.visits())));
            if (podium) {
                set(PODIUM_HEADS[rank - 1], Items.head(t.uuid(), name, lore));
                var pedestalName = gui.msg.c("top.pedestal-" + rank, p("rank", String.valueOf(rank)));
                switch (rank) {
                    case 1 -> {
                        set(13, Items.make(Material.GOLD_BLOCK, pedestalName, lore, false));
                        set(22, Items.make(Material.GOLD_BLOCK, pedestalName, lore, false));
                    }
                    case 2 -> set(21, Items.make(Material.IRON_BLOCK, pedestalName, lore, false));
                    default -> set(23, Items.make(Material.COPPER_BLOCK, pedestalName, lore, false));
                }
            } else {
                set(FIRST_OF_ROW + (rank - 4), Items.head(t.uuid(), name, lore));
            }
        }

        Rows.Top me = r.me();
        if (me == null) {
            set(ME, Items.head(viewer.getUniqueId(), gui.msg.c("top.me-none"), gui.msg.list("top.me-none-lore")));
        } else {
            set(ME, Items.head(viewer.getUniqueId(), gui.msg.c("top.me", p("rank", String.valueOf(me.rank()))),
                    gui.msg.list("top.me-lore", p("total", Fmt.duration(me.totalMs())), p("visits", String.valueOf(me.visits())))));
        }
    }
}
