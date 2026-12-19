# Chronicle Journey 0.1.0

First public beta for Minecraft Java 1.21.10 and Fabric, requiring Chronicle Core 0.4.0.

- Travel between authored destinations with one persistent, editable block-built vessel. Carry supported containers, cargo, signs, furnaces, lecterns and crew while preserving damage and repairs.
- Register the vessel, supplies, structural components and respawn Points through the operator setup tools. Check future berths from the route editor.
- Use a physical navigation table and a crew chart that hides undiscovered destinations and route information. Managed lore-book discoveries can unlock authored routes.
- Quote physical fuel and food supplies, including distance/traveler scaling and saturation-based food pools. Revalidate costs, passengers and readiness before a confirmed departure.
- Recover committed passages after a restart without charging the crew again. Keep travel separate from Chronicle's play-session lifecycle.
- Support optional transit storms, lightning, debris damage and boardable pirate encounters with persistent loot and encounter progress.
- Configure required return voyages, travel/arrival Events, finite plant growth and a one-time return harvest in marked crop plots.
- Export and import reusable crew and pirate ship templates, standalone or with expedition settings, and place them at new docks through the same validated setup tools.
- Bundle Journey's transit dimension and temporarily load the selected passage footprints; no permanent dock chunk tickets are required.

## Installation

Install Journey 0.1.0 and Chronicle Core 0.4.0 on the server and every client, with Fabric API, Fabric Loader 0.19.5+ and Java 21+. The tested Fabric API is 0.138.4+1.21.10.

For the documented prepared-world setup, Multiworld 1.13.1 and its iCommon API 107 dependency are the tested world-provider combination. Journey's bundled transit world does not require a separate transit datapack. No finished archipelago or production campaign map is included.

## Beta limits

Earlier native development rehearsals cover paid crossings, recovery, clues, storms, pirates, harvest and template workflows. The release build has automated and server compatibility checks. A complete prepared-archipelago campaign rehearsal, final cost/danger/content balance and production-map/group acceptance remain outstanding. Verify persistent per-world difficulty/game rules on the intended Multiworld setup. Only the documented supported blocks and block entities are covered; smaller modded aircraft remain deferred. Back up all managed dimensions, the campaign save and configuration together before upgrading.
