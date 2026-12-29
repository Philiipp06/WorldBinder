# Changelog

## 1.9.0

**Faster exports, more data and revision comparison.**

Changes below are relative to **WorldBinder 1.8.1**.

**Back up your projects before updating.** Projects saved with 1.9.0 use a more compact format that older WorldBinder versions cannot open. Existing projects and archives stay readable, and exported Minecraft worlds are not affected.

## Added

- **Compare revisions:** see what was built, torn down, replaced or adjusted between two saves of a project, with block types, places, entities, a small map and a text report. Growing plants, doors, redstone and flowing water do not count.
- **Disk space:** every revision shows its size. A limit keeps only the newest exported worlds per project and Minecraft version; the default keeps all. Worlds you opened or changed, recovery files and archive copies are never cleaned up automatically.
- **Villager and trader offers**, recorded when you open the trading menu. Recorded villagers keep their profession.
- **More contents:** chests of donkeys, mules and llamas, furnace and brewing progress, crafter slots and lectern books.
- **World border, scoreboards and teams.** Both can be switched off under Safety → Export. Scoreboards contain player names.
- **Outdated chunks:** chunks that change after their recording are marked on the map, radar and chunk frames and named in the export review. An optional setting records them again automatically.
- `scripts/qa/check-versions.sh` links the packaged jars against every supported release and runs the regression suite on older game classes. GitHub Actions builds and checks both loaders.

## Improved and fixed

- **Much faster exports:** in the 100-chunk benchmark a save takes about 2 instead of 16 seconds, and under a second when one chunk changed. Archives are about 80 times smaller there and saving needs far less memory.
- **Remaining time** is based on the amount of work and the measured speed instead of fixed percentages.
- **Place Latest** shows area, duration and target world first, fills only air by default and can be stopped. On servers it sends at most ten commands per tick. Afterwards it compares the blocks in the received chunks with the project and says if the server rejected the commands.
- **Settings** are written safely and keep a backup. A damaged file no longer costs you your waypoints and network profiles.
- Plain texts such as `[Shop]` on signs and items were damaged in exports for versions before 1.21.5.
- Saddles and animal armor were missing in exports for versions before 1.21.5.

## Compatibility

- **Fabric:** Minecraft 26.1, 26.1.1, 26.1.2, 26.2, 26.3, 26.4, 26.4.1; Java 25, Fabric Loader 0.19.5+ and matching Fabric API.
- **NeoForge:** 26.3.0.95 or newer on Minecraft 26.3, 26.4.0.5-beta or newer on 26.4, 26.4.1.4-beta or newer on 26.4.1; Java 25.
- See [1.9.0 verification](docs/1.9.0-validation.md) for the tested versions, measurements, release-jar hashes and known limits.

## 1.8.1

**Minecraft 26.4.1 and current NeoForge builds.**

Changes below are relative to **WorldBinder 1.8.0**.

## Added

- **Minecraft 26.4.1** on both loaders, still with one jar per loader: Fabric 26.1–26.4.1 and NeoForge 26.3–26.4.1.
- **26.4.1 export target** (DataVersion 5141), selected automatically on 26.4.1. Blocks, items and game rules are the same as in 26.4.

## Improved and fixed

- **NeoForge on Minecraft 26.4:** NeoForge 26.4.0.6-beta renamed its HUD API, so WorldBinder 1.8.0 only works up to 26.4.0.5-beta there. WorldBinder 1.8.1 supports both the old and the new API. Fabric and NeoForge 26.3 were not affected.
- **Exact heightmaps in 26.4.1 exports:** Minecraft computes them from the exported blocks while loading. Before, plants and solid blocks shared one height.

## Compatibility

- **Fabric:** Minecraft 26.1, 26.1.1, 26.1.2, 26.2, 26.3, 26.4, 26.4.1; Java 25, Fabric Loader 0.19.5+ and matching Fabric API.
- **NeoForge:** 26.3.0.95 or newer on Minecraft 26.3, 26.4.0.5-beta or newer on 26.4, 26.4.1.4-beta or newer on 26.4.1; Java 25.
- See [1.8.1 verification](docs/1.8.1-validation.md) for the tested versions, release-jar hashes and known limits.

## 1.8.0

**Minecraft 26.4 on Fabric and NeoForge, Litematica export and faster repeat exports.**

Changes below are relative to **WorldBinder 1.7.0**.

## Added

- **Minecraft 26.4** on both loaders: one Fabric jar for Minecraft 26.1–26.4 and one NeoForge jar for 26.3–26.4. Screens, HUD, live-map textures and key input adapt to the running version, including 26.4's virtual mouse coordinates in scaled WorldBinder screens.
- **26.4 export target** (DataVersion 5136). Chunks use the renamed `status` field and 26.4's per-block biomes: `biomes` holds one biome per block and `noise_biomes` the former 4×4×4 cells. Minecraft 26.4 therefore loads them without regenerating.
- **Per-block biome capture on 26.4:** all 4,096 biomes of each section are recorded and stored compactly in the project. Older targets, `.schem` export and older WorldBinder versions keep using the 4×4×4 cells.
- Stand-ins for 26.4 content in 26.3 and older exports: snow and packed-ice bricks, the calcite set, brittle ice, icicles, ice crystals, chiseled soulshale, Frostbite, ice balls, the Ice Caves biome and the Flurry disc. Stairs stay stairs, slabs stay slabs and walls stay walls.
- **26.3 as a downgrade target** with exact block registry facts from the official 26.3 data report.
- **Litematica `.litematic` export** next to Sponge v3 in the area export. It writes one region with received block entities, inventories and entities, and refuses unreceived positions just like the Sponge export. Format version 7 for 26.x, 6 for 1.20.4 and 5 for older targets.
- **Incremental export:** exporting a project again copies unchanged region files from its newest earlier export and rewrites only changed regions. Chunk payloads and the old file are compared by SHA-256. The earlier export stays untouched and the new one is fully validated. Can be switched off under Safety → Export.
- WorldBinder keys use the in-game key context (Fabric API 0.167+ and NeoForge), so they no longer conflict with keys that only work in screens.
- `scripts/qa/LinkCheck.java` checks that a packaged jar still links against older Minecraft and NeoForge releases.

## Improved and fixed

- **Minecraft 1.13 light:** chunks with replaced or filtered blocks now carry computed sky and block light instead of staying dark. Read-back validation requires this light.
- Game-rule category tabs size themselves to the real label width, so long German and French names are no longer cut off.
- Game rules were re-derived from the 26.4 server. Registered rules and defaults are unchanged from 26.3.
- Sounds and NBT serialization go through version-independent lookups. One jar therefore works on Minecraft 26.1–26.4, although 26.4 changed several field and parameter types.
- About screen, export reports and the generated export README show the current version. The build checks it against `mod_version`.

## Server visibility

- Minecraft 26.4 sends a `minecraft:mod_list` packet at login. Vanilla, Fabric Loader 0.20.1 with Fabric API 0.169.2, and NeoForge 26.4.0.5-beta all send it empty. WorldBinder does not add itself to the list and does not hide or fake the list or the client brand.

## Compatibility

- **Fabric:** Minecraft 26.1, 26.1.1, 26.1.2, 26.2, 26.3, 26.4; Java 25, Fabric Loader 0.19.5+ and matching Fabric API.
- **NeoForge:** Minecraft 26.3 with NeoForge 26.3.0.95 or newer, Minecraft 26.4 with NeoForge 26.4.0.5-beta or older (newer builds need 1.8.1); Java 25.
- See [1.8.0 verification](docs/1.8.0-validation.md) for the tested versions, release-jar hashes and known limits.

## 1.7.0

**Keep a World Project across sessions, capture related dimensions and choose exactly what goes into each export.**

Changes below are relative to **WorldBinder 1.6.3**.

## Added

- Persistent World Projects: resume finished archives after restarting Minecraft, add new areas and deliberately update recorded chunks, including removed blocks.
- Multi-dimension projects and a dimension selector in the 2D/3D map. Related dimensions export into one vanilla world.
- **Version-aware game-rule editor:** 60 rules with exact availability, defaults and 26.x registry keys per export target, seven categories, a "Changed only" filter, per-rule reset, sliders/steps for numbers and detailed tooltips.
- Network-project management with separate proxy backends, saved Recovery before world changes and explicit assignment when the destination is unclear.
- Optional automatic capture on server join, off by default, with global/per-server profiles and resume for explicitly assigned projects.
- Optional sequential container scanner with normal interaction reach, full-response checks, double-chest handling, retries, timeouts and interruption on manual input.
- Manual container merging: **Keep**, **Overwrite confirmed slots** or **Fill missing slots**, with optional project defaults and separate known-empty/unknown slot states.
- Live entity filters for new dropped items, XP orbs, armor stands, hostile mobs and individual registry IDs. Existing saved data is retained.
- Optional ReplayMod/Flashback **playback capture on Fabric**, with pause support, protection on backward seeks, separate earlier-time projects and resume with the same recording after restart.
- Shared F7/F8/F10 area selection with editable Y bounds, size and coverage. Selected-area vanilla world and **Sponge v3 `.schem`** export uses full recorded blocks, states, block entities and supported entities.
- Optional in-world chunk frames for confirmed, processing and failed recording areas.
- Export-only entity/block filters with excluded counts. The source archive stays unchanged.
- Received map-image coverage and original section biome/light data stored with the project. Optional own player state includes available inventory, equipment, XP, health, food, position, ender chest, statistics and advancements.
- Void, Flat or Normal generation outside recorded chunks; optional seed for Normal.
- Separate **NeoForge 26.3** build alongside Fabric.
- Client-only `/worldbinder` plus `settings`, `map`, `capture`, `archives`, `movement`, `tools`, `profiler`, `status` and `help`.
- **French** interface language next to English and German. Every `fr_*` Minecraft language uses it; generated export files stay German/English.
- In-world highlights for **unopened** (amber, pulsing), **partly known** (blue) and optionally **verified** (green) containers, including double chests and container entities, with slot labels and an HUD counter.
- Optional export extras: `worldbinder/players.csv` (opt-in player-list recording from the tab list and visible players, spreadsheet-safe quoting) and `worldbinder/dimensions.txt` (dimension tree with target folders and contents).
- New **Capture** settings tab (containers, world overlay, player lists) and new interface icons.

## Improved and fixed

- Export preparation runs in the background, reuses the reviewed snapshot and reduces duplicate cache/region processing. Compact archives reduce storage use while retaining read-back checks.
- Export monitor with project, target, counts, phases, progress and elapsed/estimated remaining time, including clear disconnect information.
- Written-world validation compares expected chunks, blocks and supported additional content, including player items and advancement data. File validity and capture completeness are reported separately.
- Permanent project-scoped Recovery prevents collisions between equally named projects. Failed writes preserve the previous complete revision.
- Available received server resource packs stay tied to their saved revision for offline resume and re-export; failed pack/archive writes do not replace the previous complete state.
- Missing, zero-byte or corrupt expected cache files stop saving with an error; valid recorded empty chunks remain supported.
- Invalid replacement block IDs, properties and values are rejected without changing the previous selection.
- Block replacement/filter changes invalidate affected light for recalculation.
- Large selections are processed in bounded steps; entities and block entities respect all three selection axes. Unreceived areas are not recorded as air.
- The 2D and 3D maps use received chunks consistently, including outside active recording. Player headings no longer spin across angle wraparound or map rotation.
- Cancelling export review no longer starts another export. Returning to a paused single-dimension project no longer triggers repeated world-change saves.
- Correct game-rule translations, export replacement-button layout and German/English status, menu and report text.
- Improved older-version block/property/biome mappings and sign/spawner data. Minecraft 1.13 receives the correct completed-chunk status so recorded terrain is retained.
- Later received entity metadata and equipment refresh the capture cache, including frame map contents and rotation.
- Verified legacy play-time statistic renames preserve exact tick counts. Conflicting aliases are rejected, and version-specific player progress limits are reported without changing the original archive.
- Minecraft 1.13 export review explicitly reports unavailable map locks and unreliable lighting recalculation after block replacements or filters. Original map pixels and capture data remain in the archive for newer export targets.

## Retained from 1.6.3

- Existing 2D/3D live map, chunk radar, waypoints, received resource-pack colors, PNG/tile exports, GLB/OBJ models and rendered map images.
- HUD Widget Editor, Queue Dashboard/Profiler, theme/accessibility/notification controls and 24 optional Movement Tools with profiles and hotkeys.
- The 1.6.3 fixes for Minecraft 26.3 block-state palettes and bundled world packs, plus terrain visibility below barriers/glass and the Invisible blocks layer. These are retained behavior, not new 1.7.0 features. Nonstandard Void/Flat generators can still show the separate experimental-settings warning described below.

## Compatibility

- **Fabric:** Minecraft 26.1, 26.1.1, 26.1.2, 26.2, 26.3; Java 25, Fabric Loader 0.19.5+ and matching Fabric API.
- **NeoForge:** Minecraft 26.3; Java 25 and NeoForge 26.3.0.95 or newer within 26.3.
- Install the matching loader's JAR. Mod Menu is optional on Fabric.
- Optional Fabric replay integration was tested with the matching Minecraft builds of ReplayMod 2.6.28 and Flashback 0.43.6. It captures playback, not direct file import.
- Schematic imports were checked with WorldEdit 7.4.6, FAWE 2.16.1 and Litematica 0.29.1 / MaLiLib 0.30.2.
- Network tests: BungeeCord Build 2107 on Fabric/NeoForge 26.3; Waterfall Build 615 on Fabric 26.2; server-side ViaVersion 5.12.1 on Velocity with Fabric/NeoForge 26.3 clients and Vanilla 1.20.4 backends. Separate client-side tests use ViaFabric 0.4.22+188-26.x and ViaFabricPlus 5.1.2 on Fabric 26.3 against Vanilla 1.20.4. Both 26.3 loaders were checked with End portal round trips and a custom dimension using a received vanilla type.
- Void/Flat generation in recorded Nether/End dimensions may trigger Minecraft's experimental-settings warning; the version preview reports this consequence.
- Existing settings, archives and legacy Recovery folders remain readable. Back up before upgrading; new format-4 projects should be edited with 1.7.0.

## Deutsch

**Weltprojekte behalten und später fortsetzen:** Neue Gebiete ergänzen, bekannte Chunks samt entfernten Blöcken aktualisieren und zusammengehörige Dimensionen gemeinsam exportieren. Proxy-Backends bleiben getrennt; unklare Wechsel pausieren nach einer Recovery für deine Zuordnung. Optionaler Auto-Start und Serverprofile erleichtern wiederkehrende Aufnahmen.

Neu sind Französisch als dritte Sprache, hervorgehobene ungeöffnete Container in der Welt, Spielerliste (CSV) und Dimensionsbaum (TXT) im Export, der Einstellungsreiter „Aufnahme“ und versionsgenaue Spielregeln mit Kategorien und Tooltips. Außerdem Container-Scanner und manuelles **Behalten / Überschreiben bestätigter Slots / Fehlendes ergänzen**, Live-Entity-Filter, ReplayMod-/Flashback-Aufnahme während der Wiedergabe auf Fabric, eine gemeinsame F7/F8/F10-Auswahl, Sponge-v3-`.schem`-Export und Chunkrahmen. Empfangene Kartenbilder, Biome, Licht und Ressourcenpakete bleiben erhalten; den verfügbaren eigenen Spielerstand kannst du bewusst übernehmen.

Der Export verwendet die vorbereiteten Daten erneut, arbeitet sparsamer und zeigt Phasen sowie Fortschritt ausführlicher an. Die Dateiprüfung vergleicht erwartete Inhalte und trennt gültige Dateien von vollständigen Aufnahmen. Behoben sind unter anderem Recovery-Kollisionen, ungültige Ersatzblöcke, beschädigte Cachedateien, veraltetes Licht nach Ersetzungen, rotierende Spieler-Markierungen, abgeschnittene Ersatzblock-Buttons und wiederholte Exportstarts nach dem Abbrechen. Legacy-Mappings und der 1.13-Chunkstatus wurden verbessert.

Getrennte JARs: **Fabric für 26.1, 26.1.1, 26.1.2, 26.2 und 26.3**, **NeoForge für 26.3**. Java 25; Fabric benötigt zusätzlich die passende Fabric API. Alte Archive und Einstellungen bleiben lesbar.

WorldBinder only saves data received by the client; missing content and uncertain conversions remain visible. Archive only content you own or have permission to save. / WorldBinder sichert ausschließlich empfangene Daten. Fehlende Inhalte und unsichere Konvertierungen bleiben sichtbar. Nimm nur eigene oder zur Sicherung freigegebene Inhalte auf.

[User guide / Anleitung](https://github.com/Philiipp06/WorldBinder/blob/main/HOW_TO_USE.md) · [Tested versions and limits / Prüfmatrix](https://github.com/Philiipp06/WorldBinder/blob/main/docs/1.7.0-validation.md)
