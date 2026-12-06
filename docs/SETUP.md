# Chronicle Journey development setup

First stage Core as described in the repository README. Build with `gradlew.bat build` from the repository root, or use `powershell -NoProfile -ExecutionPolicy Bypass -File ./dev.ps1 -Task build -Offline` with the workspace's cached toolchain. The remapped Journey jar is under `build/libs`. Install it with Core `0.4.0`, Fabric Loader and Fabric API on a disposable test instance. The runtime dependency is pinned in `gradle.properties`.

If the test server has several scenarios installed, use `{"schema":1,"scenarioId":"chronicle_journey:scenario"}` in `config/chronicle/scenario-selection.json`. Use a fresh Journey save. Chronicle records the chosen scenario in the save when it starts.

Create landing Points using Core's Locations editor. Get each Point's ID, dimension and revision from the stopped save's `chronicle/authoring.json`. Copy the example below to `chronicle/journey.json` in the same save with the server stopped. Replace the illustrative dimension keys, Point IDs and revisions with those of your test map.

```json
{
  "schema": 4,
  "destinations": [
    {"id":"sky_dock","label":"Sky Dock","dimension":"minecraft:overworld","landingPoint":"dock_landing","pointRevision":1},
    {"id":"verdant_isles","label":"Verdant Isles","dimension":"journey:verdant_isles","landingPoint":"isles_landing","pointRevision":2}
  ],
  "routes": [
    {"id":"to_isles","from":"sky_dock","to":"verdant_isles","costs":[{"item":"minecraft:coal","count":16}],
      "discovery":{"event":"journey:isles_chart_found","book":"journey:isles_chart"}},
    {"id":"to_dock","from":"verdant_isles","to":"sky_dock","costs":[{"item":"minecraft:coal","count":12}],
      "discovery":{"event":"journey:isles_chart_found","book":"journey:isles_chart"}}
  ],
  "requiredComponents": [
    {"label":"Engine","blocks":[
      {"x":0,"y":0,"z":0,"block":"minecraft:iron_block"},
      {"x":1,"y":0,"z":0,"block":"minecraft:iron_block"}
    ]}
  ],
  "vessel": {"name":"Wayfarer","initialDestination":"sky_dock","region":"hull","regionRevision":1,
    "stores":[{"x":2,"y":0,"z":0},{"x":3,"y":0,"z":0}]}
}
```

Open **Game setup → Journey expedition** as an operator after startup. It reports the configured route count, unknown cost items, world availability and landing Point validity. It checks the current Core Point revision each time the status is requested. Recheck a Point after moving it and update the Journey configuration on the next stopped edit. Fix parse errors using the server log. Routes are directional and each listed cost is a positive item count. An empty `costs` list defines a free route. Empty destination and route lists allow an initial setup with no routes.

Use `/chronicle journey inspect <route>` as an operator to check a registered vessel. With schema 1–3, append `<region>` in the route's source world. Quote IDs containing a colon. Journey translates the Region by the difference between the two landing Points, rounded down to their block positions. The check covers up to 4,096 cells, requires both footprints already loaded and clear of entities, and refuses blocks in the landing footprint. It reconstructs supported block entity data in memory at the new coordinates, including chests and lecterns. The vessel and cargo stay where they are. [Implementation plan](JOURNEY_IMPLEMENTATION_PLAN.md)

## Vessel registration and supplies

Schema 4 registers the vessel at a configured destination in its initial Core Region. Enter the Region's current revision. On a save with completed older transfers, use a Region matching the last recorded footprint and select the destination where the ship is actually docked. Journey records the departure and arrival destination IDs with each move. Once moved, the journal supplies the current bounds, so you can prepare a return trip without creating another Region. Use a route whose origin is the ship's current destination.

The `stores` list names up to 16 single chests or barrels by their block offsets from the Region's minimum corner. Paid passages count plain stacks of the required item types in these stores only. The quote shows what is aboard and what will remain. Journey debits stores in the order listed and slots in order within each store. Named, customized and unrelated items stay aboard.

For a registered ship use `/chronicle journey boarding`, `/chronicle journey passage prepare <route>`, or `/chronicle journey transfer prepare <route>` from the appropriate pilot. These commands use the registered footprint and stores. The chart also shows the current dock.

## Route discovery

Schema 3 lets routes bind to a Core Event and a managed book. In Books & Lore, prepare the clue book. In Events, create an enabled, once-per-campaign system Event with **Book found** or **Book opened** as its source and select that exact book. Enter the Event and book IDs in the route's `discovery` object. Arm the Event before the crew can encounter the clue. Use the same discovery on both directed edges if both would reveal a secret destination.

Enrolled crew can run `/chronicle journey routes` to see their shared chart. A completed gameplay Event makes the route visible and available for departure. A manual Event run, a flag edit, a plain book or an editor preview leaves the route locked. Use editor preview for authoring checks. Manually running the Event consumes its once-per-campaign run.

Discovery carries across normal session changes and server restarts. An explicit Core reset of the Event removes its active completion and locks the route again. A committed transfer can still finish using its saved evidence.

Routes without `discovery` are known at the start. Schema 1 and 2 saves retain those starting routes. When upgrading a schema 1 save to schema 3 for discovery, include `"requiredComponents":[]` if you have no readiness rules.

## Physical readiness

Schema 2 and later support up to 16 required components with up to 64 blocks each. Every offset is measured in blocks from the vessel Region's minimum corner. The Region you use after arrival must match the translated footprint so the same offsets work on the return trip. Choose exact block IDs supported by the transfer pilot, such as `minecraft:iron_block` or `minecraft:oak_planks`.

Inspection reports a missing or incorrect block for each damaged component. Preparing or confirming a departure checks the current pattern, including if someone breaks a block after preparation. Players can repair a component by replacing the required blocks. Changes elsewhere in the vessel still require the draft's block and cargo evidence to match at confirmation.

An empty `requiredComponents` list leaves readiness unconfigured. Existing schema 1 saves retain that behavior automatically. To configure components in an existing save, stop the server, update `schema` to `3`, and add `requiredComponents`. Prepare a fresh draft after changing the configuration. Recovery of a committed passage uses the snapshots that were already approved.

## Transfer drafts

Operators can also prepare one durable draft. These commands work from the server console or in-game with operator permission level 2.

| Command | Result |
| --- | --- |
| `/chronicle journey transfer prepare <route> <region>` | Inspects both footprints and saves their evidence. Returns the draft ID. |
| `/chronicle journey transfer status` | Shows the pending ID and route, including after a restart. |
| `/chronicle journey transfer verify <id>` | Checks the configured route and both loaded footprints against the saved evidence. If cargo, the Region, the landing or the startup configuration changed, prepare a new draft after reviewing the difference. |
| `/chronicle journey transfer discard <id>` | Clears exactly that draft so a new one can be prepared. |

Preparation records snapshots in `world/chronicle/journey-transfer.bin`. Treat the file as private world data because it includes cargo and book contents. If the journal is damaged, preserve it and check the server log. There is one draft per campaign. Changes after preparation can make the draft stale.

## Unoccupied transfer pilot

Use a disposable dedicated server with `-Dchronicle.journey.enableUnoccupiedTransfer=true`. The pilot requires a Journey-only instance with an inactive or paused session, Building Mode off, no players or saved player data, and no bound Core chests, map assignments or saved Areas. Use loaded, empty landing footprints and supported vanilla blocks such as planks, logs, stone, glass, iron blocks, plain chests, barrels and lecterns.

1. Prepare a registered vessel with `/chronicle journey transfer prepare <route>`. For schema 1–3, append `<region>` and the absolute `x y z` of a single chest or barrel for a paid route. Review the quote before committing.
2. From the server console run `chronicle journey transfer commit <id>` after reviewing the quote. The server checks the draft again, saves its commit stage, and keeps player connections out until the move is complete.
3. Run `chronicle journey transfer resume <id>` to place and save the vessel at the destination with the quoted cost removed. The source stays in place under the hold until this save succeeds.
4. Run `chronicle journey transfer resume <id>` again to verify the saved destination and clear the source. The command records the final location and releases the hold. After a restart, use `status` to find the same ID and checkpoint. A conflicting block or inventory stops recovery without guessing which version to keep.

With schema 1–3, author a Region in the destination dimension matching the actual arrival footprint before preparing a return trip. A registered vessel uses the journal's last arrival footprint automatically.

## Passenger transfer pilot

Use a disposable dedicated server with `-Dchronicle.journey.enablePassengerTransfer=true`. The same block and Core binding limits apply. Keep Building Mode off and both footprints loaded. The source Region must include the deck and the space the crew stands in. Travelers need clear standing room on solid deck blocks and enough space between them.

1. Use `/chronicle journey boarding` to preview who travels and who stays ashore. With schema 1–3, append the vessel `<region>`. An offline crew member last saved aboard, unreadable player data or an unexpected occupant blocks departure. Crew who remain ashore keep their positions and campaign membership.
2. Use `/chronicle journey passage prepare <route>` to record the roster, deck positions and cargo for that passage. For schema 1–3, append `<region>` and the fuel chest or barrel coordinates for a paid route. Hold the reviewed positions. If anyone changes the split or moves on deck, discard the draft and prepare a fresh one.
3. Use `/chronicle journey passage confirm <id>` as an operator who is listed aboard, or from the server console. This approves leaving the listed crew ashore. The server saves the destination, moves the confirmed travelers to their translated deck positions and saves them there, then clears the source.
4. If the operation is interrupted, check `/chronicle journey transfer status` and use `chronicle journey transfer resume <id>` from the server console. At `ARRIVING` the vessel has been saved at the destination and the source deck is still present. Confirmed travelers can reconnect at this checkpoint. A traveler still saved aboard at the source must reconnect before the checkpoint can finish. At `RETIRING` all traveler arrivals are saved, and the next resume clears the source and reopens normal admission. Keep using the same operation ID until the vessel is reported docked.
