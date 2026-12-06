# Chronicle Journey implementation plan

> Current repository setup is in [`SETUP.md`](SETUP.md). This plan is historical implementation guidance; source paths are relative to this repository, not the former monorepo.

Journey is a shared expedition through prepared worlds. The crew moves the same editable, damageable ship, spends physical supplies, discovers routes in-world, and can fail. The server keeps one campaign across all destinations. Multiple trips can happen in one play session. Section 16 of the design brief supplies the numbered acceptance scenarios. [Journey design brief](CHRONICLE_JOURNEY_DESIGN_BRIEF.md)

Development now lives in this repository. Use disposable maps and loopback fixtures for verification. Do not copy the former monorepo workspace tooling assumptions into release instructions.

## Work sequence

| Work | Scope and dependencies | Completion evidence |
| --- | --- | --- |
| J-01 Dependencies and authoring foundation | Establish candidate mod artifacts and test them on the current pins. Register Journey as an opt-in scenario using existing Core selection. Load a bounded graph from the campaign save and validate routes, exact item costs, destination dimension keys and revisioned Core Points. Expose status to operators in Game setup. | Module builds. Bad configuration is rejected with a usable reason. Setup checks identify missing/stale Points and unavailable worlds without loading terrain. Quiet Below, Last Council and Core-only startup still work independently. |
| J-02 Live ship relocation | Use Core's Region geometry, inventory encoding, world policy and hold patterns. Add dedicated live-state capture and a durable transfer coordinator. Begin with two disposable worlds, one vessel and translation at the same orientation. Cover block state, supported block entities, chest slots, lectern books, safe player placement and ship-owned bindings. | Round trip preserves damage, edits, signs, chests and books, with one accessible ship and no overwritten builds. Fault injection proves restart handling at each durable boundary. Covers scenarios 1–3 and 11. |
| J-03 Physical readiness and departure | Journey owns component patterns, readiness thresholds, route rules and allowed stores. Resolve exact slot debits deterministically and revalidate the confirmed quote as part of the transfer. Reuse trusted Core Events for discoveries. Author incidents as supported effects and measure readiness from the resulting live blocks. | Broken component blocks travel until repaired. Costs reflect real inventory, stale quotes require a new confirmation, and an interrupted move charges once. Covers scenarios 4, 5, 7, 8 and 13. |
| J-04 Navigation and authoring UI | Review the in-world navigation table and the operator setup flow before adding Journey client screens. Extend typed Core conventions and use server-filtered chart data. Show exact supplies, destination, readiness, blockers and included passengers. | Matching clients at normal and compact sizes can discover and use multiple routes in the same session. Undiscovered nodes, edges and intelligence are absent from ordinary client payloads. Covers scenarios 6–8. |
| J-05 Campaign rehearsal | Rehearse a prepared archipelago, revisits, a missed clue and a failed expedition. | Verify scenario 12 on the exact Multiworld pin. Run and record the active scenarios, including the configuration exercise for a sailing ship. |

Dependency research and disposable fixture preparation can run independently. Coordinate schema, save ordering, reservation policy and public data rules before implementing code that relies on them.

## Dependency checks

The baseline is Minecraft 1.21.10, Fabric Loader 0.19.5, Fabric API 0.138.4 and Java 21. The Multiworld runtime fixture uses Fabric release `1.13.1` (`18yokD8a`) and iCommon API `107` (`XFU1r2i5`). Both official bundles are checked against the Modrinth SHA-512 digests by the runner. Journey resolves the resulting dimensions through Minecraft's registry. Use a disposable server to verify configured arrival Points, storage and restart behavior. Per-world difficulty and game rules require separate checks. [Multiworld 1.13.1](https://modrinth.com/mod/multiworld/version/18yokD8a) · [iCommon 107](https://modrinth.com/mod/icommon/version/XFU1r2i5)

The runner seeds a legacy-layout `journey:probe` world under `world/dimensions/journey/probe` and its Multiworld configuration under `config/multiworld/worlds/journey`. The dimension registers under the same key on restart. The fixture explicitly refreshes its chunk ticket because the managed dimension did not restore it during the first restart test. Account for other configured save layouts when backing up a real expedition. [Multiworld 1.11 release notes](https://modrinth.com/mod/multiworld/version/1.11)

On 4 December 2026 the organizer deferred Immersive Aircraft. Smaller craft, their docking and their transfer checks return to scope only if the organizer reopens that work. The block-built expedition airship remains the main vessel.

## Configuration and runtime authority

J-01 uses mod ID `chronicle_journey` and scenario ID `chronicle_journey:scenario`. The existing scenario selection marker establishes campaign identity. `world/chronicle/journey.json` is the organizer's startup configuration. Schema 1 contains `destinations` and `routes`. Each destination pins a stable ID, display name, server dimension key, and Core landing Point ID and revision. Each directed route pins its own ID, endpoints and exact item counts. Schema 2 adds required vessel components. Schema 3 adds optional route discovery conditions. Schema 4 adds one registered vessel with an initial dock, revisioned Core Region and ordered supply store offsets. Edit the file with the server stopped. [Journey setup](SETUP.md)

A registered vessel uses the last committed dock and translated footprint as the source for its next departure. Journal schema 5 pins both destination IDs and the ordered supply cells, and retains readers for older journals. Journey's world-owned transfer journal tracks canonical vessel location and pending operation evidence. Core's durable Event record is the authority for book discoveries. Portable exports can contain authored content and stable IDs. Live cargo, receipt identities and private knowledge stay with the save. Treat a stopped backup of all managed dimensions and the campaign save as one restore unit.

## Transfer contract to prove in J-02

J-02a inspects a live vessel and its translated landing footprint using a configured route and an existing Core Region. The operator command checks dimension and Point pins, loaded chunks, occupancy and bounded block entity reconstruction. It keeps the template capture limits and uses a separate live-data path for lecterns. Inspection is read-only and its result is a momentary observation. The following stages require a separate durable operation and fresh checks after reservation.

J-02b saves one prepared draft in `world/chronicle/journey-transfer.bin` using Core's atomic file and snapshot codecs. The bounded, checksummed record carries an operation ID, route ID, fingerprint of the startup route configuration, original vessel snapshot, original landing snapshot and proposed landing snapshot. Saved geometry carries exact Region revision and coordinates. Cargo is captured before any route debit. On restart the draft can be reviewed and verified by ID against fresh live evidence. Preparation grants no footprint reservation or authority to write terrain. Discard requires the exact draft ID and clears only this uncommitted record. A damaged or externally modified journal is preserved and blocks journal actions.

J-02c implements the first native world-write coordinator for an opt-in empty dedicated fixture. A persisted `PLACING` checkpoint blocks player admission and holds Core gameplay. Each console `resume` verifies both footprints and accepts only exact before/after cells. Destination placement and a flushed save precede `RETIRING`. The next resume verifies that saved destination, then clears and saves the source before `COMPLETE`. The journal holds the latest vessel footprint. Moves with passengers, bound Core data or managed lore require additional evidence and runtime support.

The pilot also supports a paid route quoted against one explicitly chosen onboard chest or barrel. The debit affects the destination snapshot. The source remains untouched until the destination is saved and verified. The journal pins the source container cell and the quoted result so recovery can use that result without charging twice. This established exact payment as the first part of J-03.

The first J-03 readiness slice checks exact block IDs at offsets from the vessel Region's minimum corner. Both preparation and confirmation check the current source snapshot. Missing component blocks block departure, and physical repairs restore readiness. The rule applies to every route with that expedition configuration. Structural thresholds remain separate work. [Readiness configuration](SETUP.md#physical-readiness)

A two-client trial on Core `0.4.0` and Multiworld verified that a missing engine block blocks preparation. Removing it after preparation also blocked confirmation with the journal and fuel intact. Replacing it allowed a paid departure. After a server stop at `ARRIVING`, the recovered passage and return trip preserved the engine pattern, crew split, and active session.

A registered-vessel fixture verified a paid round trip using two stores, rejection of stale cargo and an incorrect origin in the same dimension, and recovery after a restart at `RETIRING`. The return used the saved arrival footprint. A two-client fixture also verified that changes to boarding and readiness invalidate the reviewed departure and that the registered vessel can complete a paid passenger round trip during the same Core session. [Vessel registration and supplies](SETUP.md#vessel-registration-and-supplies)

1. Prepare one immutable operation with source and destination footprint evidence, ship and route revisions, included roster, binding changes and exact pre/post cargo. Refuse missing dimensions, unloaded terrain, occupied landings, overlapping or unsafe footprints, unsupported state and stale requests before effects.
2. Reserve both footprints and acquire the Core runtime hold before mutation. Keep the reservation effective across login, interaction, chunk unload and restart. If the reservation cannot make both copies inaccessible during recovery, the operation must fail before world writes.
3. Use a staged forward operation. Save and verify the destination with post-debit cargo under reservation. Save source retirement without drops. Checkpoint player moves and binding updates against the same immutable intent. Then publish the new canonical location and travel receipt, deliver committed Events and release the hold. Exact stage ordering is conditional on the native save and reservation proof. Prove each world and player save separately.
4. On restart compare observed state with pinned before/after evidence and finish the same operation only when the evidence agrees. An unrecognized result keeps the hold and identifies the failing footprint, inventory, player or binding for operator review. A failed preflight leaves both worlds and inventories untouched. A committed transfer never recharges, regenerates cargo or resets the session.

Keep the initial supported-state list explicit. The pilot covers ordinary chests and lecterns. Furnaces, managed lore, transient state, cross-boundary structures and modded blocks each require their own relocation proof. The first passenger fixture should include a disconnect and a failed destination save. Confirm orientation changes, ship expansion and maximum footprint separately.

## Crew departure policy

The organizer chose to allow the ship to leave crew ashore. The initial confirmation names who travels and who stays. Require explicit acceptance of the split and review the manifest again if the roster changes before commit. Enrolled crew ashore remain where they are. At least one eligible crew member must board.

`/chronicle journey boarding` previews the split for the registered vessel from Core participation and actual vessel occupancy. Configurations without a registered vessel use `boarding <region>`. Crew who logged out ashore can stay ashore. A player partly inside the footprint, an ineligible occupant or a visiting non-crew player in the vessel needs to clear the footprint first. An offline crew member last saved aboard or with an unreadable position needs a safe disposition before the vessel can move.

The dedicated passenger pilot records the split and each traveler's relative deck position in the transfer journal. An operator aboard confirms the reviewed draft in-game. The console can also confirm it. Journey saves the travelers at the source before committing. After the destination is saved, the `ARRIVING` checkpoint lets confirmed travelers reconnect and supports replay from either their saved source or saved destination position. Journey verifies saved arrivals before entering `RETIRING`. Crew ashore keep their positions and membership, and the current play session continues across dimensions. [Pilot commands and recovery](SETUP.md#passenger-transfer-pilot)

A disposable Multiworld run with two matching Fabric clients verified that a changed split invalidates a prepared departure, a confirmed traveler can reconnect to the source after an abrupt stop at `ARRIVING`, and a conflict stops retirement before any source blocks are cleared. The recovered passage and paid return kept the same active session and memberships. The ashore player kept their position throughout.

## Route discovery

The first discovery source is a managed Core book. Each gated edge pins both the Event ID and the book ID. A once-per-campaign Event must have completed through its configured Book found or Book opened source. Journey consults that evidence for the shared crew chart, route suggestions, preparation and confirmation. Core persists the Event across sessions and restarts. An explicit Event reset removes that evidence. The player-facing navigation table and destination intelligence remain later work. [Route discovery setup](SETUP.md#route-discovery)

A two-client Multiworld fixture confirmed that opening the configured managed book revealed the route to a non-operator crew member. The preset flag left it locked. The crew could still view and use the route after a restart and at the start of the next session. An unrelated gated route stayed hidden.

## Navigation table review

The interactive mockup uses sample data to show the known routes, exact supply quote, physical readiness and boarding split. Review selects the displayed manifest before the separate departure confirmation. A change in boarding requires the player to review the updated split. The compact layout gives the chart and passage details separate tabs. [Open the navigation table mockup](review/navigation-table.html)

## Verification commands

Stage the pinned Core artifact and run `powershell -NoProfile -ExecutionPolicy Bypass -File ./dev.ps1 -Task build -Offline` from the Journey checkout. Run `python scripts/verify_source_tracking.py` to verify the checkout inventory. For native transfer checks, use the workspace's disposable fixtures with the matching Core and Journey jars. Check stale Points, occupied and unloaded landings, a stale departure quote, physical repair, a paid round trip and restart recovery. Inspect actual UI frames and private client projections in J-04.
