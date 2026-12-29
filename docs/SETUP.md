# Chronicle Journey development setup

First stage Core as described in the repository README. Build with `gradlew.bat build` from the repository root, or use `powershell -NoProfile -ExecutionPolicy Bypass -File ./dev.ps1 -Task build -Offline` with the workspace's cached toolchain. The remapped Journey jar is under `build/libs`. Install it with Core `0.4.2`, Fabric Loader and Fabric API on a disposable test instance. Use the same Journey build on the server and each client.

If the test server has several scenarios installed, use `{"schema":1,"scenarioId":"chronicle_journey:scenario"}` in `config/chronicle/scenario-selection.json`. Use a fresh Journey save. Chronicle records the chosen scenario in the save when it starts.

## Set up an expedition in game

Create each landing Point in Chronicle's Locations editor. Use **Regions** to mark the hull, deck and the space the crew stands in. Operator editing mode and a non-active session are required to save Journey settings. In the Chronicle menu, open **Game setup → Journey expedition**.

1. In **Islands**, add or select an island in the left list. Give it a name and choose its Core landing Point. Click the chart or enter its X and Y coordinates to place its marker.
2. In **Routes**, add or select a route by its destination in the left list. Set its origin, destination and distance under **Route**. Add a separate route for the return. In **Costs**, use **Add cost** to choose Fuel, Food or Other item, then select existing costs on the left and edit them on the right. A route with no costs is free. For an island discovery, use **Clues**.
3. Open **Game setup → Ship**, register the ship and choose its initial dock and hull Region. In Core's Locations editor, mark each supply chest or barrel with a **Block** site, then choose it with **Add supply chest**. **Add respawn Point** is directly below it. For an engine, mark the whole assembly with a Core Region and select it for a component in the **Components** tab. Saving captures the blocks in that Region.
4. Back in **Journey expedition → Routes**, use **Check route** on crossings you want to test against the registered ship. Clear any obstructions it reports and check again.
5. In **Game setup → Journey rules**, configure boarding, departure confirmation, ship respawns and resource growth. Save each editor to apply its settings.

### Aircraft and cushions on Minecraft 1.21.1

Install Immersive Aircraft and your chosen cushion backport on both clients and server. Journey discovers these optional integrations at runtime. The tested Fabric versions are Immersive Aircraft 1.8.0+1.21.1 and one of the following cushion providers.

- Vanilla Backport 1.2.2 with Platform 1.4.2
- Cushion Backport 1.0.5
- Cush Cushions 1.0.0

Use the same provider on both sides. Vanilla Backport and Cush Cushions both register `minecraft:cushion`.

1. Mark a Core Region inside the hull over the landing deck. Include enough space above and around the parked aircraft for its entire hitbox.
2. In **Game setup → Ship → Ship**, select that Region under **Aircraft dock** and save. This Region follows the ship. A reusable ship template includes its dock geometry.
3. Park the aircraft on a solid deck in the dock. Place cushions on the deck anywhere inside the hull. Dismount and stand on a clear deck block before confirming departure.
4. Review the navigation table. Aircraft entirely outside the ship stay in their world. An occupied, moving, obstructed or partly docked craft blocks departure.

Journey checks the native entity save data before travel and preserves the same UUID, inventory, fuel, damage, upgrades and cushion color. During a transit encounter, reviewed cargo identities remain in the recovery journal. Observed destructive removal can retire an identity; chunk unloads and server restarts cannot. A missing provider or unexplained missing cargo prevents the next move rather than silently dropping it. A ship carries up to 32 supported entities with 512 KiB of combined save data. Templates carry the dock layout only. Live craft and seats travel with the current ship, including through transit encounters.

If a committed transfer is interrupted, keep the same mods installed and resume the saved transfer. Journey first saves the destination blocks, then stows the original entities and saves their removal before restoring them on the new deck. A missing mod or conflicting entity identity keeps the transfer reserved for recovery.

### Finite crops and trees

Select **Game setup → Journey rules → Resource growth**, choose **Crops and trees stay depleted**, and save. This applies throughout every destination world and `journey:transit`, including crops aboard the ship. Ripe crops, berries, mushrooms and trees can still be harvested. Affected plants stop growing through random ticks, bone meal and bee pollination. The rule leaves fishing and animal breeding available. Existing worlds start with normal growth, and switching back resumes growth from the current blocks.

The block tag `chronicle_journey:finite_growth` lists the plants covered by the rule. A datapack can extend the tag for other crops that use the same growth mechanisms.

### Return harvest

Mark the planted rows of each field as a Core Region. In **Journey rules → Resource growth**, use **Choose plot Region** to add it. Set the expedition to **Return to initial dock required**. The first completed passage to the final destination ripens planted vanilla wheat, carrots, potatoes, and beetroot on farmland in the marked Regions. The crew can harvest and replant before the finale so there is another harvest on the way home. Empty rows stay empty and nearby unmarked crops follow the normal growth rule.

Journey applies this refresh once per campaign, including across restart. Unloaded plots are processed with temporary chunk tickets. The rule only changes crop age.

The left lists support scrolling. Use Core Locations and Regions to mark any new ship fixtures where the ship is currently docked.

In **Routes → Route**, cycle **Danger** through Off, Low, Medium and High. The presets start at 5%, 15% and 35%. Set **Incident chance (%)** to any whole number from 0 to 100. Each direction has its own setting. The navigation table shows the danger tier during review and confirmation. Choose **Crew: Unknown** to hide the tier. The chance stays private for every tier.

**Coal fuel** defaults to a rate per route distance unit. **Food** defaults to **Distance Ã— crew**. Each unit entered as **Items** is worth 6 saturation points, the value of one bread. At a rate of 1 and a distance of 5, one traveler needs 30 saturation points and two need 60. The stores can cover that with any mix of plain consumables in Fabric's `#c:foods` tag that supply positive saturation. The table shows both the saturation total and the whole items that will be spent. Cooked beef is worth 12.8 points each, so three pieces cover a 30-point trip.

For exact item costs, **Stacks** uses that item's own stack size. For pooled food, a stack is 64 bread-equivalent units. Map coordinates position the markers. Enter each passage's distance independently.

## Use the navigation table

Place a vanilla cartography table inside the registered vessel. Enrolled crew can open it with a normal right-click. Sneak-right-click to use its vanilla function. A check mark identifies a visible destination where the ship has docked. Select a known passage to see its distance, supplies, ship condition and boarding split. Boarding uses public Character Card names and falls back to Minecraft account names when available. The supply table lists **Aboard**, **Cost** and **After** for each supply. A negative **After** value shows a shortfall. Choose **Review departure** and then **Confirm departure**. If the crew, cargo, ship or route changes during review, the screen asks for a fresh review. Crew can change the split by physically stepping aboard or ashore.

The ship's visit history follows stable island IDs and updates when a crossing completes. Reusing an ID carries forward its visit status. Older journals recover the docks recorded in their saved leg. Use a new island ID when replacing an island with a different destination.

An enabled route rolls once when the crossing commits. Quiet passenger crossings go straight to the destination. A storm sends the ship and its confirmed travelers to `journey:transit` on the same server and charges supplies on that first leg. The crew can move, use the stores and work on the ship during a vanilla thunderstorm. Thunderstorms, electrical storms and severe storms last 90, 120 and 150 seconds respectively. Each confirmed traveler has an independent 65%, 80% or 90% chance of drawing a bolt in those storms. A successful roll aims one vanilla bolt at the exposed deck or roof over that traveler's current position. If the traveler leaves the ship or is offline when it is due, their strike passes. One bolt can affect several crew standing together.

Vanilla lightning also flashes in the open sky around and below the ship. Those bolts provide light and thunder without causing damage. The three storm types schedule them in roughly 14-, 8- and 4-second intervals respectively. They use open space in already-loaded chunks in transit. Natural lightning can also occur during the storm.

A severe storm can send tumbling debris toward exposed hull faces. Every 40 blocks actually aboard adds roughly one rock, rounded to the nearest whole rock with a minimum of one for a ship with an exposed face. Empty space in the captured Region does not add rocks. Larger ships receive their impacts at separate times through the storm. On contact a rock produces a vanilla blast and can break up to three nearby blocks inside the surveyed hull, including engine blocks and containers. Cartography tables used for navigation survive debris impacts. A container destroyed by debris loses its contents. The crew can repair the holes during transit or take the damage and cargo losses to the next dock. Paid routes count supplies from the marked stores that remain. If all marked stores are gone, replace at least one and replenish supplies before the next paid departure.

Choose **Pirate waters** to give a route a chance of a pirate stop. Set **Boarding time (seconds)** to 30–1,800 seconds. Existing pirate routes default to five minutes. The raider needs clear, loaded space across open air. Two pillager gunners fire from placeholder cannons while axe-wielding vindicators defend the deck and supply barrel. The crew can take cover aboard their own vessel or cross using their own equipment, such as ender pearls. Use Easy difficulty or higher for hostile defenders.

### Build your own pirate ship

1. Build the raider outside the crew ship and docks. Place **Pirate Cannon** blocks from the Creative inventory, up to eight, with a clear standing tile behind or beside each.
2. Register the hull and deck space as a Core Region. Under **Game setup → Pirate ship**, select the Region and save. The first save publishes its **Pirate ship template** from the current build.
3. In the **Loot** tab, choose a chest or barrel and assign a Core Loot Table. The binding is also visible in Core Chests. **Cannons** shows the captured cannon blocks, their facing and gunner space. Use Core Regions to publish future hull changes, including changes to the locations of cannons or containers.
4. Leave the guard list empty for one axe guard per traveler, up to 24 and limited by safe deck space. To place guards exactly, add one Core Point at each chosen deck tile.

Raid copies preserve the authored orientation, appear across open air and roll new loot. Use permanent chests for Core Books & Lore deliveries. Each committed raid saves the chosen positions and rolled chest contents. Loot taken before a restart stays taken. A raider with no cannons uses the full boarding timer. Older authoring data remains readable, and existing saved Start states can seed the Region's pirate template.

### Share a reusable pirate ship

With Editing enabled, open **Game setup → Pirate ship → Templates**. Select **Capture published ship**, enter a new template ID, and capture it. Journey exports the published Region snapshot, explicit guard Points and the Core loot-table bindings and definitions. Pirate Cannons are included as blocks and detected automatically. The exported file is in `world/chronicle/journey-pirate-templates/`. Its inventories start empty and the bound loot tables roll fresh supplies for each encounter. Updating the source Region's pirate template changes future captures.

On the receiving server, copy the file into that folder, then refresh Templates. Select it, choose an empty Core build Region with matching dimensions and enter a fixture ID prefix. **Preview fit** checks the Region; **Place and register** builds and selects the imported raider for subsequent encounters, creates its guard Points, and restores its loot bindings. Core reuses identical loot tables and creates missing ones. Resolve conflicting table definitions in Core before placing a template. The previous pirate build remains on the map. Interrupted placements can be retried with the original selections. A mod or datapack can bundle templates at `data/<namespace>/journey/pirate_ships/<id>.json`.

Everyone in the traveling crew sees the boarding timer. When it expires, the cannons stop and the loot barrel closes. The raider stays in place until the crew is aboard their own vessel. Once all active cannons are silenced or the timer ends, use **Continue voyage** at the navigation table to resume the paid passage. The second leg has no additional supply charge. For a guaranteed pirate stop in a test world, set the route’s incident chance to 100%.

Operators can see the countdown. The crew sees an underway message with no duration. The ship continues automatically when every traveler is online and standing safely aboard, the vessel is free of fire and the destination is clear. Journey carries the ship and cargo as they actually are at the end of the storm. The second leg is free and the chart only records the planned destination on arrival.

Journey supplies the `journey:transit` dimension when its scenario is selected. It generates an empty sky world with a rainy biome, places the ship's minimum corner at `(0, 120, 0)` and loads the standard 64 by 64 boarding area as needed. For an older transit world generated with the Void biome, update the biome around the footprint while the ship is docked to get vanilla precipitation. Keep the transit footprint free of other builds and entities. A route with a nonzero chance checks it before commitment. The console's `chronicle journey transfer status` reports the checkpoint and any blocker. If the ship is underway when the server stops, keep the same world data and have its travelers reconnect. The passage continues from its saved storm deadline and lightning schedule. The server records each attempt before spawning it so a restart cannot repeat a strike. If the console reports a transfer checkpoint, use `chronicle journey transfer resume <id>` after resolving the reported issue.

Opening a singleplayer save to LAN or through e4mc lets both players preview passages on Minecraft's integrated server. Confirmed crossings use Journey's [dedicated-server passenger transfer pilot](#passenger-transfer-pilot). The pilot saves the destination, passenger positions and source retirement as separate recovery checkpoints. Launch a standard Fabric server with Java 21 and pass `-Dchronicle.journey.enablePassengerTransfer=true` before `-jar`. The process can run on the same PC as the host's game, and both players join it from Multiplayer. Multiworld and iCommon provide the additional destination worlds.

The solo review pack contains one prepared dedicated save under `Journey Review Server` and a saved **Chronicle Review** entry in Multiplayer at `127.0.0.1:25565`. Run `Start-Journey-Server.cmd` from that folder when the local review server is stopped. The prepared session is active. Join it with `/chronicle players join`, then walk aboard and use the navigation table. Reviews that require a second player can use a separate Player pack with the same server.

## Configuration file reference

The editors save `world/chronicle/journey.json` in schema 12, schema 13 with a custom pirate ship, schema 14 with finite growth enabled, schema 15 with a final destination, schema 16 with a required return, schema 17 with return-harvest plots, or schema 18 with an Aircraft dock. Earlier schemas still load, including earlier Event-based routes and notes. Earlier routes keep danger off until configured. Older readiness components require 100% of their recorded block types. Earlier charts get default marker positions and a route distance of 1 wherever those fields were absent. Schema 5 per-traveler bread and schema 5–6 distance Ã— crew bread become pooled food at the same bread-equivalent quantity. To edit the file directly, stop the server. Replace the illustrative dimension keys, site IDs and revisions with those of your map.

```json
{
  "schema": 12,
  "destinations": [
    {"id":"sky_dock","label":"Sky Dock","dimension":"minecraft:overworld","landingPoint":"dock_landing","pointRevision":1,"x":200,"y":650,"notes":[]},
    {"id":"verdant_isles","label":"Verdant Isles","dimension":"journey:verdant_isles","landingPoint":"isles_landing","pointRevision":2,"x":750,"y":250,"notes":[]}
  ],
  "bookClues": [{"book":"journey:isles_chart","destination":"verdant_isles"}],
  "routes": [
    {"id":"to_isles","from":"sky_dock","to":"verdant_isles","distance":3,"danger":{"level":"low","chance":5,"unknown":false},"costs":[
      {"item":"minecraft:coal","count":4,"unit":"items","basis":"distance"},
      {"item":"#c:foods","count":2,"unit":"items","basis":"distance_traveler"}]},
    {"id":"to_dock","from":"verdant_isles","to":"sky_dock","distance":3,"danger":null,"costs":[
      {"item":"minecraft:coal","count":4,"unit":"items","basis":"distance"},
      {"item":"#c:foods","count":2,"unit":"items","basis":"distance_traveler"}]}
  ],
  "requiredComponents": [
    {"label":"Engine","minimumPercent":100,"replacementTag":null,
     "region":{"id":"engine","revision":1,"origin":{"x":120,"y":64,"z":80}},"blocks":[
      {"x":0,"y":0,"z":0,"block":"minecraft:iron_block"},
      {"x":1,"y":0,"z":0,"block":"minecraft:iron_block"}
    ]}
  ],
  "vessel": {"name":"Wayfarer","initialDestination":"sky_dock","region":"hull","regionRevision":1,
    "stores":[],
    "chests":[{"id":"galley_chest","revision":1,"origin":{"x":120,"y":64,"z":80}}],
    "respawnPoints":[{"id":"captains_cabin","revision":1,"origin":{"x":120,"y":64,"z":80}}]},
  "allowAshore": true,
  "crewCanDepart": true,
  "shipRespawns": false
}
```

**Game setup → Journey expedition** reports configured routes, unknown cost items, world availability and landing Point validity. After moving a Point, reselect it in the editor to use its new revision. Fix configuration parse errors using the server log. Map coordinates range from 0 to 1000, distances from 1 to 1000, and a cost `basis` can be `fixed`, `distance`, `traveler` or `distance_traveler`. Use `"item": "#c:foods"` for pooled food. Empty destination and route lists with `"vessel": null` allow initial setup before a vessel is registered. For each attachment, the editor records the Core site revision and the minimum corner of the hull at the time of registration as its `origin`.

Use `/chronicle journey inspect <route>` as an operator to check a registered vessel. If there is no registered vessel, append `<region>` in the route's source world. Quote IDs containing a colon. Journey translates the Region by the difference between the two landing Points, rounded down to their block positions. The check covers up to 4,096 cells, requires both footprints already loaded and clear of entities, and refuses blocks in the landing footprint. It reconstructs supported block entity data in memory at the new coordinates, including chests and lecterns. The vessel and cargo stay where they are. [Implementation plan](JOURNEY_IMPLEMENTATION_PLAN.md)

Use **Game setup → Journey expedition → Routes → Check route** to survey a crossing before play. The editor also checks newly added routes and routes whose endpoints or landing Points change. It uses the live registered ship and can survey two future berths while the ship stays at its current dock. Both Points must exist in Core. The check uses your draft endpoints and reports obstructions, invalid Points, overlapping berths and ship fit. It also checks the transit berth for routes with an encounter. You can fix the berth and rerun the check. Checking leaves the draft unsaved and uses no supplies.

The navigation table rechecks live conditions during play for eligible crew aboard with departure authority. Journey temporarily requests up to 48 chunks if any of the route's footprints are unloaded. The table updates when the check completes. The crew can then review and confirm departure once the berth, boarding, ship and supply checks pass.

Minecraft can generate terrain in a previously ungenerated chunk. Temporary tickets expire after 30 seconds. Operators can load larger footprints on the server first. `passage prepare` and recovery of a confirmed passenger passage can also request missing chunks. `inspect` checks the live footprints without loading them.

## Vessel registration and supplies

Schema 4 and later can register the vessel at a configured destination in its initial Core Region. On a save with completed older transfers, use a Region matching the last recorded footprint and select the destination where the ship is actually docked. Journey records the departure and arrival destination IDs with each move. Once moved, the journal supplies the current bounds, so you can prepare a return trip without creating another Region. Use a route whose origin is the ship's current destination.

### Export the ship with expedition settings

Pause play and enable Editing. Open Core's **Scenario content**, choose **Chronicle Journey**, then use **Export content**. This includes the configured Journey chart, rules, and reusable ship alongside Core's portable content. Use `/chronicle journey expedition-profile export` after that export to produce a ready-to-install server profile.

Place the exported profile at `config/chronicle/scenario-profile.json` in a fresh dedicated server with Journey and Core installed. Use the expedition editor to attach the chart and crop plots to Core Points and Regions on the receiving map, and prepare an empty Region at the initial dock for the embedded `expedition_ship` template. The Pirate ship Templates tab likewise lists `expedition_pirate_ship` when a custom raider was exported. Place it in its own empty Core build Region. Older profiles retain their original map-bound pirate design settings.

### Share a reusable ship on its own

Pause play and enable Editing. Open **Game setup → Ship → Templates**, select **Capture current ship**, enter a new template ID such as `wayfarer`, and use **Capture ship template**. Save the ship and its components first. Share the exported file under `world/chronicle/journey-ship-templates/wayfarer.json`. Templates include the hull, supply sites, components, and respawn Points. Templates start with empty inventories. After placing a ship, provision its stores and assign any player-role respawn bindings to the newly registered Points.

On the receiving server, put the file in the same folder and configure the starting destination in Journey. Mark an empty Core Region with the hull's dimensions above that dock. In **Ship → Templates**, use **Refresh templates**, select the imported template in the left list, and choose the dock Region, initial island and fixture ID prefix. **Preview fit** checks the Region and shows the template's dimensions and fixture counts. **Place and register** installs the ship and its Core fixtures in an expedition without a registered ship or saved voyages. The prefix keeps the new fixture IDs distinct. If placement is interrupted, repeat placement with the same selections after resolving the reported conflict.

Mods and datapacks can provide the same template as `data/<namespace>/journey/ships/<id>.json`. Bundled templates and the embedded `expedition_ship` from an imported scenario profile appear in the same Templates list. Journey can load starter ships through this path when their builds are provided. Operators can also use `/chronicle journey ship-template capture <id>`, `preview <id> <dock-region>` and `place <id> <dock-region> <island> <fixture-prefix>` in chat.

Vanilla standing, wall and hanging signs travel with the ship, including both faces, color, glow and wax. Include the deck, wall or ceiling holding the sign in the vessel Region. A wall-hanging sign chain needs a mount at one end inside the same Region.

Vanilla furnaces, smokers and blast furnaces can stay lit with both input and fuel loaded. Journey captures their exact progress at confirmation, then pauses smelting until the crossing is complete. Their inventories, burn time, cooking progress and recipe history travel with them. A change to furnace contents after review, including a finished recipe, calls for a fresh review.

The ship supports up to 16 single chests or barrels as supply stores. Journey follows attached Core **Block** sites to the ship's current dock and retains the legacy `stores` offsets in existing saves. Keep Core-managed loot chests outside the departure and landing footprints. Their refill and collection history is tied to world coordinates. Paid passages count plain stacks in the registered stores. Journey reserves exact item costs first, then draws pooled food from the remaining inventory in store and slot order. The quote shows what is aboard, what will remain, and the whole food items spent. A final food item can supply more saturation than needed. Named, customized and unrelated items stay aboard.

For a registered ship use `/chronicle journey boarding`, `/chronicle journey passage prepare <route>`, or `/chronicle journey transfer prepare <route>` from the appropriate pilot. These commands use the registered footprint and stores. The chart also shows the current dock.

## Book clues

1. Write the book in Core’s **Books & Lore**. Include the island’s lore and the information the crew can learn.
2. Open **Game setup → Journey expedition → Clues**. Select the existing book, choose **Mark as clue**, select the island, and save.
3. Give the crew a way to obtain a managed copy. An enrolled player opens the actual book from their hand during play. The island and any eligible passages appear on the shared chart the next time it opens or refreshes.

The initial dock is visible from the start. Every other island assigned to a clue stays hidden until the crew opens one of its assigned books. The same book can reveal one island at a time. Discovery is saved for the book and island together in `world/chronicle/journey-clues.json`, so changing the assigned island requires opening the book again for that island.

Place clues as one-time finds in the intended locations. Leave Core's **Keep placed until found** and recurring loot distribution off for Journey clues. Use clues to reveal optional passages, supply islands and other advantages.

Under **Game setup → Journey expedition → Final destination**, select an island, choose **Set as destination**, and save. The final destination marks a voyage objective. The GM ends the session through Chronicle's session controls, whether the crew has reached the objective, missed it, or continued sailing.

Enable **Return to initial dock required** to make the round trip the objective. Game setup shows when the crew reaches the final destination and when the ship returns. Journey records a completed return with the same saved passage that publishes the destination and crew positions. The editor checks both directions using only routes and islands available before clues are found. Supplies, damage and encounters still affect the actual voyage.

### Events after a voyage

In **Game Events**, use **Ship arrived at island** to react to the crew reaching a destination by any route. Use **Journey passage completed** to target one direction on a particular route. Choose a Participants or Region audience. Journey checks the Event prerequisites when the occupied passage is confirmed during active play. Chronicle receives the trigger when the destination and crew are saved, the source has been retired, and Journey has recorded arrival. Storms and pirate stops leave the trigger waiting for the final dock. Core handles any configured delay, repeat frequency and outcomes. For a cue on the return home, you can have the final destination's arrival Event set a flag, then require that flag on the initial dock's arrival Event.

## Route discovery

For a route that needs its own discovery condition, choose an enabled, once-per-campaign Core Event under **Routes → Discovery**. The Event pins a specific **Book found** or **Book opened** source. The route appears after both islands are visible and the route's own Event completes. Choose **No extra clue** to use the islands' visibility alone.

Enrolled crew see their shared chart at the navigation table or via `/chronicle journey routes`. A completed gameplay Event makes the route visible and available for departure. A manual Event run, a flag edit, a plain book or an editor preview leaves the route locked. Manually running the Event consumes its once-per-campaign run.

Discovery carries across normal session changes and server restarts. An explicit Core reset of the Event removes its active completion and locks the route again. A committed transfer can still finish using its saved evidence.

Routes without `discovery` become visible with their islands. Schema 1 and 2 saves retain their starting routes. When updating a schema 1 save to schema 3 for route discovery, include `"requiredComponents":[]` if you have no readiness rules.

## Destination notes

Existing charts with separate Event-based notes retain those notes. Select that island in the expedition editor and open **Notes** to edit or remove an existing entry. Keep new lore in the book you assign on the **Clues** tab.

The crew reads discovered notes in **Notes** on the navigation table. A note appears when its book Event completes and the island is visible on the chart. The discovery is shared across the crew and survives a restart. Refresh or reopen the chart after finding a clue. Resetting the Core Event hides the note until the crew earns the corresponding completion again.

## Physical readiness

In **Ship → Components**, add a component such as an engine, deck or steering assembly and select its Region. Each of the 16 supported components can capture up to 512 non-air blocks inside the hull. Use blocks supported by the transfer pilot, such as iron blocks and oak planks. The captured pattern follows the hull on later passages. Use **Recapture region** and save after deliberately rebuilding a component.

Set **Minimum (%)** to the share of baseline positions that must still match. A four-block deck at 75% can travel with three matching blocks. An engine at 100% needs every captured block. The check compares the exact fraction to the threshold. Decorations outside those positions have no effect on integrity.

Leave **Replacement tag** blank for exact materials. To allow interchangeable planks, enter `#minecraft:planks`. The tag applies to positions whose original block belongs to it. An iron block in the same component still requires iron. In JSON, use the tag ID without the leading `#`, or use `null` for exact materials.

The navigation table's **Ship condition** page shows current integrity and the minimum for each component. Inspection also shows block counts and gives a repair location when integrity is below the minimum. Journey checks the live blocks again at confirmation. Damage and repairs move with the ship.

An empty `requiredComponents` list leaves readiness unconfigured. Use the **Ship → Components** entry to add components to an existing save. Resolve any prepared transfer before saving editor changes. Recovery of a committed passage uses the snapshots that were already approved.

## Ship respawns and crew roles

Create a Core **Point** on a safe deck or cabin, with the floor and standing room inside the hull Region. Attach it in **Vessel** with **Add respawn Point**. In Core, assign that same Point as a player's manual respawn or as a role's respawn. Create and assign roles such as Captain and First Mate through Core's player and role menus.

Enable **Ship respawns** in Journey's **Rules** to resolve those assigned Points against the ship's current dock after death. Manual respawn assignments keep Core's precedence. The translated Point still needs safe standing space. With the default disabled setting, a death assigned to an attached Point falls back to vanilla respawn. Minecraft's world Hardcore setting governs Hardcore deaths.

## Transfer drafts

Operators can also prepare one durable draft. These commands work from the server console or in-game with operator permission level 2.

| Command | Result |
| --- | --- |
| `/chronicle journey transfer prepare <route>` | Inspects both footprints and saves their evidence. Returns the draft ID. Append `<region>` when using an unregistered vessel. |
| `/chronicle journey transfer status` | Shows the pending ID and route, including after a restart. |
| `/chronicle journey transfer verify <id>` | Checks the configured route and both loaded footprints against the saved evidence. If cargo, the Region, the landing or the startup configuration changed, prepare a new draft after reviewing the difference. |
| `/chronicle journey transfer discard <id>` | Clears exactly that draft so a new one can be prepared. |

Preparation records snapshots in `world/chronicle/journey-transfer.bin`. Treat the file as private world data because it includes cargo and book contents. If the journal is damaged, preserve it and check the server log. There is one draft per campaign. Changes after preparation can make the draft stale.

## Carrying Chronicle books

Put an issued Chronicle book in a direct slot of a single chest or barrel, or display it on a lectern inside the vessel Region. A crossing keeps its pages, slot, delivery identity and existing discovery history. If the book is a Journey clue, a crew member can open it from their hand during active play after arrival.

Resolve unfinished deliveries before carrying a book. For general lore that uses Core's **Keep placed until found**, resolve the placement request before carrying it. Set up Journey clues as one-time finds in their original locations. Move managed books out of packed items and double chests into one of the supported blocks. Keep Core loot chests outside both footprints. Route payment preserves managed books aboard.

## Unoccupied transfer pilot

Use a disposable dedicated server with `-Dchronicle.journey.enableUnoccupiedTransfer=true`. The pilot requires a Journey-only instance with an inactive or paused session, Building Mode off, no players or saved player data, no Core-managed loot chests in either footprint, and no map assignments or overlapping Core saved Regions. Use loaded, empty landing footprints and supported vanilla blocks such as planks, logs, stone, glass, iron blocks, plain chests, barrels, lecterns and signs with onboard mounts.

1. Prepare a registered vessel with `/chronicle journey transfer prepare <route>`. For an unregistered vessel, append `<region>` and the absolute `x y z` of a single chest or barrel for a paid route. Review the quote before committing.
2. From the server console run `chronicle journey transfer commit <id>` after reviewing the quote. The server checks the draft again, saves its commit stage, and keeps player connections out until the move is complete.
3. Run `chronicle journey transfer resume <id>` to place and save the vessel at the destination with the quoted cost removed. The source stays in place under the hold until this save succeeds.
4. Run `chronicle journey transfer resume <id>` again to verify the saved destination and clear the source. The command records the final location and releases the hold. After a restart, use `status` to find the same ID and checkpoint. A conflicting block or inventory stops recovery without guessing which version to keep.

For an unregistered vessel, author a Region in the destination dimension matching the actual arrival footprint before preparing a return trip. A registered vessel uses the journal's last arrival footprint automatically.

## Passenger transfer pilot

Use a disposable dedicated server with `-Dchronicle.journey.enablePassengerTransfer=true`. The same block and Core binding limits apply. Keep Building Mode off and both footprints loaded. The source Region must include the deck and the space the crew stands in. Travelers need clear standing room on solid deck blocks and enough space between them.

1. Use `/chronicle journey boarding` to preview who travels and who stays ashore. For an unregistered vessel, append `<region>`. An offline crew member last saved aboard, unreadable player data or an unexpected occupant blocks departure. Crew who remain ashore keep their positions and campaign membership.
2. Use `/chronicle journey passage prepare <route>` to record the roster, deck positions and cargo for that passage. For an unregistered vessel, append `<region>` and the fuel chest or barrel coordinates for a paid route. Hold the reviewed positions. If anyone changes the split or moves on deck, discard the draft and prepare a fresh one.
3. Use `/chronicle journey passage confirm <id>` as an operator who is listed aboard, or from the server console. This approves leaving the listed crew ashore. The server saves the destination, moves the confirmed travelers to their translated deck positions and saves them there, then clears the source.
4. If the operation is interrupted, check `/chronicle journey transfer status` and use `chronicle journey transfer resume <id>` from the server console. At `ARRIVING` the vessel has been saved at the destination and the source deck is still present. Confirmed travelers can reconnect at this checkpoint. A traveler still saved aboard at the source must reconnect before the checkpoint can finish. At `RETIRING` all traveler arrivals are saved, and the next resume clears the source and reopens normal admission. Keep using the same operation ID until the vessel is reported docked.
