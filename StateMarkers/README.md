# StateMarkers

Tells players when they enter or leave an area drawn on your BlueMap (a state, country, city...), records every stay
in its own database, and turns that data into a **visit log** and a **leaderboard** you browse in game menus.

* Needs **Paper** (or a Paper fork such as Purpur) - not plain Spigot, not Forge/NeoForge/Fabric, not Folia.
* No other plugin required. BlueMap does *not* have to be running - we read its files.

| Command | Who | What |
|---|---|---|
| `/statemarkers lookup` | everybody | visit log. Players see only their own; admins choose a player or the global list |
| `/statemarkers top` | everybody | leaderboard: pick a country, see the top 10 players by time spent |
| `/statemarkers mode` | everybody | how you want to be notified: default / silent / do_not_disturb / off |
| `/statemarkers reload`, `info`, `where` | admin | maintenance |

Alias: `/smk`. Admin = permission `statemarkers.admin` (default: ops).

---------------------------------------------------------------------------------------------------

## Part 1 - Building the plugin (first time, step by step)

A Minecraft plugin is a `.jar` file with Java code plus a `plugin.yml` that tells the server what the plugin is called
and where its entry class is. You write the code, a build tool (Maven) compiles it and packs the jar.

1. **Install the tools**
   * A JDK, version 21 or newer (e.g. Temurin from adoptium.net). Check with `java -version` and `javac -version`.
   * IntelliJ IDEA Community Edition (free). It bundles Maven, so you do not install Maven separately.
2. **Open the project**: unzip, then in IntelliJ choose *File -> Open* and select the `StateMarkers` folder
   (the one containing `pom.xml`). Say yes to "Trust project" / "Load Maven project". IntelliJ now downloads the
   dependencies (Paper API, ...) - wait for the progress bar at the bottom to finish.
3. **Build**: open the *Maven* panel on the right -> `StateMarkers` -> *Lifecycle* -> double-click **package**.
   (Command line alternative if you have Maven: `mvn package`.)
4. **Find the result**: `target/StateMarkers-1.1.0.jar`.
5. **Install**: copy the jar into your server's `plugins/` folder and start (or restart) the server.
   On first start the server downloads one small library (Typesafe Config) from Maven Central - it needs internet once.
6. **Configure**: edit `plugins/StateMarkers/config.yml` (at minimum the `sources:` path), then run
   `/statemarkers reload` in game or console. No restart needed from now on (except to move the database file).
7. **Updating from version 1.0**: stop the server, replace the jar, start. The old `coreprotect:` section of your
   config.yml is simply ignored; new options use their defaults. Old CoreProtect entries stay in CoreProtect -
   the new history starts empty.

If the build fails with "release version 21 not supported", your JDK is too old - install JDK 21+.
If you run a Paper 26.x server you can leave `pom.xml` as it is. Only change `paper.version` if you want to compile
against your exact server version.

---------------------------------------------------------------------------------------------------

## Part 2 - Setting up the markers in BlueMap

BlueMap markers live in the map config, e.g. `plugins/BlueMap/maps/world.conf`. A state is a `shape` marker
(or an `extrude` marker if it should only count between two heights):

```hocon
marker-sets {
  states {
    label: "States"
    toggleable: true
    default-hidden: false
    markers {
      texas {
        type: "shape"
        label: "Texas"
        position: { x: 1000, y: 64, z: 2000 }
        shape: [
          { x: 800,  z: 1800 }
          { x: 800,  z: 2200 }
          { x: 1200, z: 2200 }
          { x: 1200, z: 1800 }
        ]
        shape-y: 64
        detail: "189316 blocks"
      }
    }
  }
}
```

In `StateMarkers/config.yml` point `sources` at that file and set the Bukkit world it belongs to:

```yaml
sources:
  - path: "plugins/BlueMap/maps/world.conf"
    world: "world"
```

The marker's **detail** text is shown as the country's description in the leaderboard menu. If it contains a number
followed by the word "blocks" (`189316 blocks`, `1 234 567 Blocks`), that number is used to sort countries by size.
Without such text, the polygon's own area is used instead.

Test it: stand in a state and run `/statemarkers where`. `/statemarkers info` shows how many regions were loaded.

Understood marker types: `shape`, `extrude` (including `holes`). Points, lines and HTML markers are ignored because
they are not areas. If you generate your borders with a script, the file may also be a plain `markers.json` style
file containing only marker-sets - that works too.

---------------------------------------------------------------------------------------------------

## Part 3 - How the code is organised (read this when you want to change something)

```
src/main/resources/plugin.yml     tells the server: name, main class, commands, permissions, libraries
src/main/resources/config.yml     the default config copied to plugins/StateMarkers/
src/main/resources/messages.yml   every menu/command text (translate it here)
src/main/java/dev/statemarkers/
  StateMarkersPlugin.java         entry point: onEnable/onDisable, reload logic
  PlayerTracker.java              THE LOOP: every N ticks check each player, detect enter/leave
  Notifier.java                   shows chat / title / actionbar / bossbar / sound
  MarkerLoader.java               reads BlueMap files from disk (HOCON via Typesafe Config)
  PlayerState.java                small per-player memory (current region, boss bar, ...)
  StateCommand.java               /statemarkers lookup|top|mode|reload|info|where
  db/Database.java                SQLite: one writer thread, all queries (visits, players, top 10, rank)
  db/Rows.java, db/NotifyMode.java  plain data records, the 4 notification modes
  gui/Gui.java                    opens menus, Back/Home path per player, chat-input prompts, click routing
  gui/Menu.java                   base class: an inventory + "slot -> click action"
  gui/VisitListMenu.java          the visit log (filters: time frame, country, player; sort order; pages)
  gui/VisitDetailsMenu.java       entered | live clock | left
  gui/PlacePickerMenu.java, TopMenu.java   leaderboard: country list, then the podium
  gui/ModeMenu.java, LookupRootMenu.java, PlayerPickerMenu.java
  gui/Messages.java               reads messages.yml (all menu texts, MiniMessage)
  config/Settings.java            config.yml -> immutable Java object
  config/Presentation.java        the 5 notification channels + "only override what differs"
  region/MarkerParser.java        parsed-file maps -> Region objects     (no Bukkit code)
  region/Region.java              one polygon: bounding box, holes, point-in-polygon (no Bukkit code)
  region/RegionIndex.java         the spatial grid for fast lookups        (no Bukkit code)
```

### Why it stays fast with thousands of markers

* **Spatial grid.** At load time every world gets a flat grid of 64x64-block cells. Each cell stores only the regions
  whose bounding box touches it. A lookup is one array read plus the exact polygon test on the 1-3 regions in that cell -
  the other 49,997 markers are never looked at. The cell size is configurable.
* **Timer instead of PlayerMoveEvent.** One repeating task (default every 10 ticks) instead of an event that fires
  several times per second per player. A player who has not left their block costs four integer comparisons.
* **Zero allocation in the hot path.** Polygons are `double[]` arrays, one `Location` object is reused for all players.
* **Everything heavy is async.** Parsing BlueMap files happens on a background thread; the finished immutable index is
  swapped in with a single assignment, so `/statemarkers reload` never lags the server.
* On a test machine, 1,000,000 lookups against 5,000 polygons of 500 vertices each took under 2 seconds in total, i.e.
  about 2 microseconds per lookup. A 100-player server does ~200 lookups per second.

### Overlapping regions
Highest `set-priorities` value wins; with equal priority the smaller area wins (a city beats the state around it).

---------------------------------------------------------------------------------------------------

## Part 4 - The visit history, lookup and leaderboard

### What is recorded
Every time a player's region changes, the old **visit** ends and a new one starts, so there are no gaps:
`player | place | entered | left`. Time outside every region is recorded as the wilderness ("international waters").
Spectators and players in `detection.disabled-worlds` are not tracked; their visit ends and a new one starts when they come back.
If the server crashes, open visits are closed at the last "heartbeat" (written once a minute); a clean shutdown closes them exactly.
Everything lives in `plugins/StateMarkers/history.db` (SQLite). Markers that share a display name (see `overrides.<id>.name`)
count as one country, which is how you can merge islands that are drawn as separate markers.
`history.discard-visits-shorter-than-seconds` throws away border flicker, `history.retention-days` limits the age of old data.

### /statemarkers lookup
* **Players**: opens their own log directly.
* **Admins**: first menu offers *Choose a player*, *My visits* and *Everybody* (the global list). `/statemarkers lookup <name>` jumps straight to a player.
* The log shows one block per visit (entered / left / time spent, newest first). Click a block for the **details menu**: entry time on the left,
  a clock with the time spent (HH:MM:ss, counting live if the player is still inside) in the middle, exit time on the right.
* Bottom row: **Back**, **Home**, player filter (global list), **time frame** (click = next, right-click = previous; presets in `gui.lookup.time-frames`),
  **country search** (click, then type in chat; right-click clears), **order** (newest/oldest), page info and page arrows.
* Non-admins cannot reach anybody else's data - the check is made in the command, in the menu constructor and on every refresh.

### /statemarkers top
1. Pick a country (or *International waters*, always first). Each entry shows the marker's detail text ("189316 blocks") as lore.
   Sort by name or size (both directions) and search by name.
2. The **top 10** by total time: 1st-3rd on a podium (gold / iron / copper blocks), 4th-10th in a centred row below,
   plus your own rank at the bottom. Visits that are still going on count up to now.

### /statemarkers mode  (or `/statemarkers mode <name>`)
| Mode | What the player gets |
|---|---|
| `default` | everything the config enables |
| `silent` | the same, but no sound |
| `do_not_disturb` | only a chat message, no sound, no title/bar |
| `off` | nothing (recording continues) |

Saved per player in the database. No permission needed.

### Texts and looks
All menu/command texts are in `messages.yml` (MiniMessage, with `<placeholders>`) - translate it to Czech or restyle it, then `/statemarkers reload`.
Item per country: `gui.region-icon`, or `overrides.<set/marker>.icon`. Date format and time zone: `gui.date-format`, `gui.time-zone`.

### Permissions
* `statemarkers.admin` (default: op): other players' logs, `reload`, `info`, `where`.
* Everything else is open to everybody. (The old `statemarkers.ignore` permission was removed.)

---------------------------------------------------------------------------------------------------

## Troubleshooting

* **"Marker source not found"** - the path is relative to the folder you start the server from; use the exact path of
  the BlueMap `.conf` file.
* **`/statemarkers info` shows 0 regions** - check the marker has `type: "shape"` or `"extrude"` and a `shape:` list of
  at least 3 `{ x: .., z: .. }` points. Check `filters.include-sets`.
* **Nothing happens in the nether/end** - each dimension is a separate BlueMap map: add another entry under `sources`
  with `world: "world_nether"` (the Bukkit world name).
* **Message spam on a jagged border** - set `detection.stable-checks: 2` (or 3).
* **"Could not open the history database"** - the server must provide SQLite (Paper does). Check the console for the exact error and
  that `plugins/StateMarkers/` is writable.
* **Search does nothing** - searches are typed in chat after clicking the button; type `cancel` to go back.
* **IDs with a dot** (`my.set`) cannot be used as keys under `overrides`/`set-priorities` (YAML path separator). Rename the id.

## Known limits
* Only polygon markers (`shape`/`extrude`) are supported, not ellipses.
* Markers that exist only in memory (created at runtime by another plugin and never written to a file) cannot be read.
* Paper/Purpur only; Folia is not supported (the plugin uses the normal Bukkit scheduler).
* Searches (country / player names) are typed in chat because inventories have no text box; the menu closes while you type.
* Menus are chest inventories, so Bedrock players on Geyser see them as normal chests (they work).
* The history database is SQLite only (no MySQL). It handles millions of rows fine for one server.
* The menus were written against the Paper API but could only be compiled here against stand-in classes, so test them in game first.
