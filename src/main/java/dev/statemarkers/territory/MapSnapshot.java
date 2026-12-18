package dev.statemarkers.territory;

import dev.statemarkers.config.Settings;
import dev.statemarkers.region.Region;

import java.util.List;

/** Everything the BlueMap sync has to draw, captured on the main thread so it can be drawn on any thread. */
public record MapSnapshot(List<Drawable> drawables, Settings settings) {

    /** OWNED = "Player owned" set, UNION = rebranded union members, CUSTOM = recoloured/renamed countries nobody owns. */
    public enum Layer { OWNED, UNION, CUSTOM }

    /** @param worldRef the Bukkit World (or its name if it is not loaded) used to find the BlueMap world */
    public record Drawable(Layer layer, Region region, Object worldRef, String markerId, int rgb, String label, String detailHtml) {}
}
