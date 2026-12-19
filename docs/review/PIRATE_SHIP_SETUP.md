# Journey ship setup design review

## Game setup

| Entry | Tabs | What belongs here |
| --- | --- | --- |
| Journey expedition | Islands · Routes · Clues | Chart, route costs, discoverable routes, and danger settings |
| Ship | Ship · Components | Hull Region, initial dock, supply chests, respawn Points, and required components |
| Pirate ship | Ship · Loot · Cannons · Guards | Raider template, loot bindings, detected cannons, and guard placement |
| Journey rules | Boarding · Departure · Respawns | Campaign rules for crew travel and respawning |

Use **Ship** and **Components** in player-facing text. The Ship form saves registration and components together. The existing left-hand selection list stays within each tab. **Back to Game setup** and Esc return to the originating entry with a fresh view and working controls.

## Pirate ship authoring

1. Build the raider. Place physical chests or barrels and Pirate Cannon blocks.
2. Select its existing Core Region in **Pirate ship → Ship**. Saving a new raider captures its first template in the same flow. Show the capture result and any specific fixture errors on this screen.
3. Use **Loot** to select a chest or barrel from the build and choose a Core Loot Table. Use **Cannons** to check that each gun has a valid place for its operator to stand.
4. For later structural edits, use the Region's **Pirate ship template** subtype to save the updated build. The Pirate ship screen shows the last published template and links straight to its Region.

Use a Journey-provided subtype on an ordinary Core Region. The subtype owns one published blueprint and has no terrain-restore action. The existing Core snapshot representation, validation and storage can serve it. Capture a consistent hull and fixture layout and publish only after verification, so a failed update leaves the last usable template available. Bounds changes require publishing a new blueprint. Point users to the exact affected block or marker when validation fails. Capture and binding changes require operator Editing while play is paused or stopped. Keep the existing size and loaded-chunk checks.

The crew's Ship uses its current live blocks, damage and inventories at departure. A pirate encounter creates a temporary copy from the published blueprint and rolls fresh loot. The capture mechanics can be shared. The operational difference belongs at the caller that chooses what to capture or place. Once a pirate encounter commits, it keeps its exact template, loot and crew placements through restart. Defeated guards and looted chests stay as they were.

## Pirate ship tabs

| Tab | Selection list | Details and controls |
| --- | --- | --- |
| Ship | Built-in ship or selected Region | Choose Region, template status, counts of containers and cannons, link to the template controls in Core Regions |
| Loot | Each detected chest or barrel, including unbound ones | Block type, position, current table, **Choose loot table** or **Clear binding** |
| Cannons | Each detected Pirate Cannon block | Count, position, facing, and status of the adjacent gunner tile |
| Guards | Optional authored Points | Default is one vindicator per confirmed traveler, up to 24 and limited by safe deck space. An authored list uses those exact Points. |

The Loot tab edits the same binding Core Chests uses. Core Chests continues to expose those bindings. The binding lives at the source container. Journey rolls that table into the corresponding container in a temporary raid. Use Core's binding validation and revision checks for both entry points. Editing a loot table or binding is independent of updating hull geometry. Managed Books & Lore deliveries continue to use permanent chests.

For Loot and Cannons, show which fixtures are in the published template and flag edits that need an updated capture. Flag missing blocks, unavailable tables, and blocked gunner tiles beside the affected row. A cannon requires its physical block and a legal adjacent standing tile. The list exposes that validation without requiring a second cannon marker.

## Menu return defect

The Core **Edit** button sends a tool request and marks the parent menu pending. The server opens the Journey editor from that request, then sends its ordinary Core menu acknowledgement. In dev.32 the Journey view can arrive first and replace the active screen. The Core client drops the acknowledgement, and Journey's Back handler restores a menu that is waiting with an old token. A native dev.32 regression fixture pressed the real Edit button and reproduced that state when closing the editor.

Repair the handoff so the Core parent receives its authoritative reply while a Journey child is active and refreshes the current Game setup selection on return when necessary. Use the same path for save, cancel and Esc. A delayed reply must neither reopen a closed screen nor replace an active child. Verify with a native client that uses the actual Edit button, returns, and can immediately open and save another setup entry.

## Implementation order

1. Repair and test the Core–Journey menu handoff. Merge Ship and Components into one Game setup entry and preserve the existing saved settings.
2. Add the Region template subtype and first-save capture flow. Adopt the existing dev.32 Start capture if available and keep older Journey templates usable. Leave authored Core save slots intact. Verify failed capture retains the working blueprint, and confirm the crew Ship still carries live damage and cargo.
3. Add the fixture lists and Core loot picker. Verify an empty bound barrel can generate loot in a raid, changing the table affects a later raid, and changing a cannon in the Region updates the next published copy. Test both random crew-scaled guard placement and authored Points. Restart during the raid and verify the current layout and loot persist.
