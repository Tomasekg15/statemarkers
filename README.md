# StateMarkers 1.2

Tells players when they enter or leave an area drawn on your BlueMap (a state, country, city...), records every stay
in its own database, and turns that data into a **visit log**, a **leaderboard**, **player territory** (owners, trusted and
forbidden players), **unions**, and optionally draws it all back onto **BlueMap**.

* Needs **Paper** (or a fork such as Purpur) - not plain Spigot, not Forge/NeoForge/Fabric, not Folia.
* BlueMap is **optional**. Markers are read from its files; with the BlueMap plugin installed, owned countries and unions are also drawn on the map.

| Command | Who | What |
|---|---|---|
| `/statemarkers lookup` | everybody | hub: own visit log, profiles, countries (admins: any player, everybody) |
| `/statemarkers top` | everybody | leaderboard: pick a country, see the top 10 players by time spent |
| `/statemarkers unions` | everybody | browse unions (admins also create / delete them) |
| `/statemarkers mode` | everybody | how you want to be notified: default / silent / do_not_disturb / off |
| `/statemarkers stateowner add\|remove "players" "countries"` | admin | bulk-assign owners (see Part 4) |
| `/statemarkers reload`, `info`, `where`, `size <country>` | admin | maintenance |

Alias: `/smk`. Admin = permission `statemarkers.admin` (default: ops).

---------------------------------------------------------------------------------------------------

## What's new in 1.2

1. **Flag banners** for countries in every country list (`flags.yml`).
2. **Block counts fixed** (`gui.size-mode`, `/statemarkers size <country>`).
3. **Player territory**: owners, trusted list, forbidden list, country administration, country lookup, player profiles.
4. **BlueMap sync**: "Player owned" marker set, union rebranding.
5. **Unions** of countries.

**Updating from 1.1:** stop the server, replace the jar, start. The database is upgraded automatically (visits get a `forbidden` column,
new tables are added; old data is kept). `config.yml` and `messages.yml` keep working - missing keys use defaults. New texts only reach
your `messages.yml` if you delete the lines (or the whole file) and `/statemarkers reload`. `flags.yml` is created on first start.

---------------------------------------------------------------------------------------------------

## Part 1 - Building the plugin

1. Install a **JDK 21+** (e.g. Temurin) and IntelliJ IDEA Community (it bundles Maven).
2. Open the `StateMarkers` folder (the one with `pom.xml`) in IntelliJ, "Trust project", wait for Maven to download dependencies
   (Paper API, **BlueMap API** - new in 1.2 - from `repo.bluecolored.de`).
3. Maven panel -> *Lifecycle* -> **package** (or `mvn package`). Result: `target/StateMarkers-1.2.0.jar`.
4. Copy the jar into `plugins/`, start the server. First start downloads Typesafe Config from Maven Central (internet once).
5. Edit `plugins/StateMarkers/config.yml` (at minimum `sources:`), then `/statemarkers reload`.

If the build fails with "release version 21 not supported" your JDK is too old. If you run Paper 26.x you can leave `pom.xml` as it is.
The BlueMap API is only needed to *compile*; at runtime the BlueMap plugin provides it, and the jar also starts without BlueMap.

---------------------------------------------------------------------------------------------------

## Part 2 - BlueMap markers (unchanged)

A country is a `shape` (or `extrude`) marker in your BlueMap map config, e.g. `plugins/BlueMap/maps/world.conf`. Point `sources` at it in
`config.yml`. Markers that share a display name (`overrides.<set/marker>.name`) are **one country**. Test with `/statemarkers where`.

The marker's **detail** text is the country's description in menus. A number in front of the word `blocks` (`189316 blocks`,
`1 234 567 Blocks`) is its size.

### Why country sizes could be wrong (and the fix)
Before 1.2 every marker of a country was added up. If a script copies the country total into each part (islands, exclaves), a country made
of 800 parts showed 800x its size. Now `gui.size-mode: auto` counts a detail text that is **repeated** on several markers of one country
only once. Other modes: `sum` (old behaviour), `polygon` (real polygon areas). The number is also read line by line now, so a population or
year on the line above can no longer be glued to the size.

Still looks wrong? Run `/statemarkers size Canada` - it lists every marker of that country with its detail text, the number it read, and its
polygon area. Send me one such output if a number is still off.

---------------------------------------------------------------------------------------------------

## Part 3 - Flags (`flags.yml`)

Every country list shows the country's flag as a banner. `flags.yml` has ~100 built-in approximations; your own `plugins/StateMarkers/flags.yml`
is loaded on top and always wins. A country with `overrides.<id>.icon` in `config.yml` uses that item instead.

**Adding / replacing a flag from mcgic.com:** click the flag on https://www.mcgic.com/banner/flags/ (it copies a `/give` command), then add a line
to the `flags:` list - name(s), `=`, the pasted command, whole line in single quotes:

```yaml
flags:
  - 'Germany, Německo = /give @p minecraft:red_banner[banner_patterns=[{pattern:"minecraft:stripe_top",color:"black"},{pattern:"minecraft:stripe_bottom",color:"yellow"}]] 1'
```

Or write it by hand: `"Name, Alias = base_colour ; pattern:colour, pattern:colour"`. Names ignore capitals and accents and are matched against the
country's original name **and** its current display name. `/statemarkers reload` applies it.

---------------------------------------------------------------------------------------------------

## Part 4 - Territory

### Owners, trusted, forbidden
Open **/statemarkers lookup -> Countries**, pick a country, press **Country administration** (bottom row of the country log).

| | admin | owner | trusted |
|---|---|---|---|
| see the country log (all entries/exits) | yes | yes | yes |
| owners list | edit | view | view |
| trusted list | edit | edit | view |
| forbidden list | edit | view | view |
| name, map colour, welcome message | yes | yes | yes (`territory.trusted-can-edit-appearance`) |

Lists are **purely informational - nobody is ever stopped from entering.**
* A forbidden player who enters gets a warning (chat, title, sound), the entry is recorded as **forbidden**, and the country's owners and
  trusted players get a chat notice. Owners/trusted who are offline hear about it when they join.
* Forbidden entries show a red `⚠` in the visit log and an enchanted red concrete block in the details menu; the log has an
  **all / only forbidden / except forbidden** filter. "Forbidden" is decided at the moment of entry.
* An owner cannot be trusted/forbidden, a trusted player cannot be forbidden (the menu tells you).
* Entering an owned country or union tells the player who owns it. The welcome message (colour tags only, `<country>`/`<player>` placeholders)
  is shown after it. Players in mode `off` get neither (warnings to forbidden players and alerts to owners are always sent).

### Bulk owners: `/statemarkers stateowner`
For assigning many owners quickly (admin only):

```
/statemarkers stateowner add "player1,player2" "country1,country2,country3"
/statemarkers stateowner remove "player1" "country1"
```
Every listed player becomes (or stops being) owner of every listed country. Use quotes around each list; one player or one country is fine
(`add Steve "Czechia"`). Country names match the original or the display name, ignoring capitals and accents. Players must have joined the
server once. Names that are not found are reported, the rest is still applied. Adding an owner also removes them from that country's
trusted/forbidden list.

### Lookup hub (`/statemarkers lookup`)
* **My visits**, **My profile**, **Player profiles** (searchable list), **Countries** - everybody.
* **Countries**: *All countries* and *Search* (admins), *My countries* (owner or trusted).
* Admins also get *Choose a player* and *Everybody*.
* Country log layout: visits in rows 1-4, filters in row 5 (player, time frame, forbidden, order, country administration), navigation in row 6.

### Player profile
Claimed area in blocks (countries the player **owns**; trusted does not count), owned and trusted countries, unions, time in countries and in
the wilderness, countries visited and favourite, recorded visits and longest stay, last-seen status. The border-violation count and the
visit-log button are only shown to the player themself and to admins. Nothing in a profile acts on the player (no teleporting).

---------------------------------------------------------------------------------------------------

## Part 5 - Unions

`/statemarkers unions`: **Create** (admin) = a name + at least two countries that are not yet in a union. **Browse** = everybody.
Admins and the owners/trusted players of any member country can rename the union and change its colour; only admins change members or delete it.

* Players are told the **union name** instead of the country name; moving between two members of the same union shows no border message.
* History, leaderboards and country logs still use the real countries.
* Unions can consist of countries nobody owns.

---------------------------------------------------------------------------------------------------

## Part 6 - BlueMap sync

With the BlueMap plugin installed the plugin adds marker sets through the BlueMap API (they are rebuilt whenever BlueMap reloads):

| Set | Contains | Label |
|---|---|---|
| **Player owned** | countries with owners (not in a union) | country name, next line the owners |
| **Unions** | every country that is in a union | union name, next line the union's owners; details end with `Former country: <country>` |
| **Customised countries** | unowned countries that were renamed or recoloured | name |

Colours come from the colour picker (16 vanilla colours, RGB mixer, hex). With `bluemap.remove-original-markers: true` the original marker of
every country drawn this way is taken out of the **live** map (your `.conf` files are never changed, and it is put back when the country is
no longer drawn), so a union really *replaces* its countries. If your BlueMap version does not expose config marker sets through the API
the originals simply stay underneath - set the option to `false` and use a lower `fill-opacity`.

---------------------------------------------------------------------------------------------------

## Part 7 - Code map

```
src/main/resources/   plugin.yml  config.yml  messages.yml  flags.yml
dev/statemarkers/
  StateMarkersPlugin, PlayerTracker, Notifier, MarkerLoader, PlayerState, StateCommand   core (see 1.1)
  db/Database, Rows, NotifyMode        SQLite; new: forbidden flag, territory tables, profile stats, offline alerts
  region/Region, RegionIndex, MarkerParser   polygons (no Bukkit code); Region now exposes geometry + shape-y
  config/Settings, Presentation        config.yml -> immutable object
  territory/Territory      owners / lists / names / colours / welcome / unions + entry handling + offline alerts
  territory/Countries      country grouping and size modes
  territory/Flags          flags.yml -> banner items
  territory/MapLayers, MapSnapshot, MapSink, MapSinks   what to draw on the web map
  bluemap/BlueMapHook      the only class that touches the BlueMap API (loaded only if BlueMap is installed)
  gui/                     one class per menu: LookupRoot, CountryLookup, PlacePicker, PlayerPicker, VisitList, VisitDetails,
                           Profile, CountryAdmin, PlayerSet, ColorPicker, CountrySelect, UnionsRoot, UnionCreate, UnionList,
                           Union, Confirm, Top, Mode  (+ Gui, Menu, Items, Fmt, Messages)
```

## Known limits
* Only polygon markers (`shape`/`extrude`) are supported. SQLite only. Paper/Purpur only (no Folia).
* Changing a country's *name* does not change its history: the history keeps the original name as the country's stable ID.
* Owner/trusted/forbidden lists show at most 45 players each.
* The 1.2 additions (menus, BlueMap sync, banners) could not be compiled or run against the real Paper/BlueMap jars where they were written,
  so test them in game first and send me any console error.
