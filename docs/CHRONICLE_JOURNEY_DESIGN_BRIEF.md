# Chronicle Journey — Design Brief

**Status:** Implementation underway. The dedicated-server pilot covers vessel inspection, paid transfers, passenger boarding and restart recovery on Multiworld. Journey includes an in-game navigation table and organizer editor. Required component checks protect departure, and Core book Events unlock authored routes. Live binding relocation and campaign balancing remain open.

**Purpose:** Design brief grounded in the existing Chronicle repository. The implementation sequence and Journey UI review are tracked in the [implementation plan](JOURNEY_IMPLEMENTATION_PLAN.md).

**Target experience:** Session-based, player-driven Minecraft roleplay with persistent expedition assets, meaningful travel choices, a destination-driven narrative, an accompanying mystery, and real possibility of failure.

**Initial campaign:** A crew travels by airship through floating islands and archipelagos; designed for roughly **6–8 sessions**, but not constrained to one world per session.

> **Important:** This is a *gameplay/design specification*, not a request to create a new modding framework from scratch or to redo features already present in Chronicle. Examine the existing codebase before changing anything. Reuse and improve Chronicle's existing systems.

**Review baseline:** `Chronicles` at `65bc4a3`, with no pre-existing working-tree changes. The original Downloads document is preserved. Sections 2–3 distinguish implemented foundations from required additions; the acceptance scenarios below are requirements, not passed tests.

**Precedence:** This brief replaces the older one-world-per-session / two-or-three-chapter-outcomes Journey assumption in [Campaign formats](CAMPAIGN_FORMATS.md). Core sessions remain play windows. Travel does not start a new campaign, reset history or require finishing a session.

---

## 1. Executive summary

**Chronicle Journey** is a proposed expedition/campaign module built on top of **Chronicle Core**. It must let an organizer prepare multiple Minecraft worlds on a single server and connect them into a **predetermined network of destinations**. The crew explores the world, uncovers routes and information **through in-game discoveries**, weighs **exact and visible physical travel costs**, and chooses where to sail or fly next using a navigation table with a roguelike-style map.

The central vessel is **a real, editable, damageable Minecraft structure**, not a stationary hub with cosmetic copies elsewhere. Its actual blocks, block entities, contents, repairs, modifications, and damage move from world to world. Key ship functions can be made from **configurable multiblock structures**, such as an engine built using iron blocks and other vanilla materials. Fuel, food, repair supplies, and carried equipment are **real items**. Explosions, accidents, neglect, and resource depletion create persistent consequences.

On 4 December 2026 the organizer deferred Immersive Aircraft. The initial expedition uses the block-built main vessel. Smaller craft concepts in section 10 are retained for possible later work.

There is **no guaranteed successful ending**: failing to reach the intended destination, losing a ship, becoming stranded, or abandoning the mission are valid campaign outcomes.

### Design principles

1. **One consistent physical world state:** Player actions leave persistent consequences.
2. **Player agency is genuine:** Branches, missed discoveries, resource shortages, and failure matter; do not secretly redirect every choice to the same content.
3. **Mechanics create roleplay:** They provide pressure and opportunities for crew disagreement, cooperation, improvisation, and character development; they do not dictate the plot.
4. **Knowable rules, uncertain information:** Travel prices are exact. Reports about destinations may be incomplete, old, or unreliable in-fiction.
5. **Session ≠ world:** Travel can happen multiple times in one session, or one location can occupy several sessions.
6. **Core is reusable; Journey is configurable:** No floating-island-specific code in the reusable systems unless needed by generic APIs.
7. **Use one world manager:** Integrate with the organizer's selected **Multiworld** mod; this integration is new to Chronicle. Do not implement a general multi-backend compatibility layer or switch to another world manager.
8. **No NPC/quest treadmill, no PvP focus:** The first campaign is about exploration, supplies, environmental dangers, mysteries, and character interaction.

---

## 2. Scope and ownership: Chronicle Core vs Chronicle Journey

At the review baseline, the repository had three Gradle modules: `core`, `campaigns/quiet-below` and `campaigns/last-council`. The Journey implementation plan adds a separate module that follows the existing campaign registration, common/client split and scenario-selection conventions and depends on Core. [Gradle settings](../settings.gradle)

Core already supplies character cards, Player Roles, Books & Lore, Events/flags, Regions/Points/block sites, saved Region states and operation recovery. These are useful foundations with specific limits; they are not a completed ship-transfer system.

### 2.1 Existing foundations and required additions

| Area | Verified repository foundation | Journey requirement still to implement |
|---|---|---|
| Characters and roles | Public character cards, role assignment/capacity, starting supplies/books, starting and respawn Points; `Profiles`, `PlayerRoles`, `RoleFirstEntry` | Journey crew assignments/settings if needed. No generic relationship simulation exists; ordinary relationships remain roleplay/authored content unless a concrete mechanic is specified. |
| Books and discoveries | Central book definitions, managed provenance, inventory discovery, `book_found` and `book_opened` Event sources; `BookRuntime`, `EventSources` | Authored clues and route/intelligence bindings. A plain or preview book is not automatically a trusted discovery. No new clue engine is needed for already-supported triggers. |
| World authoring | Revisioned, dimension-qualified Regions, Points and block sites; `AuthoringRuntime` | Vessel registration, relative ship coordinates, storage/docking/component bindings and their relocation. Existing absolute pins do not follow a moved ship. |
| Saved terrain | `areas`, `AreaChanges`, `WorldAreaOperations`: immutable Start/End snapshots applied to the same pinned Region, with loaded-only validation and durable operation evidence | Capturing the current live vessel, cross-dimension placement/removal, relative transforms and one recoverable travel transaction. Saved-state application is not relocation. |
| Block/entity support | Vanilla snapshot capture permits chests, barrels, shulker boxes and signs. Other block entities require explicit adapters. It rejects lecterns and skips players and entities. | Tested live relocation of lecterns, other supported block entities and passengers. Refuse unsupported state. |
| Inventories | Registry-aware `InventorySnapshots`, chest transaction journals and exact before/after recovery patterns | Deterministic withdrawal from multiple ship stores coordinated with travel; loot refill and first-entry grants are not a travel-payment API. |
| Events and progression | Configurable media, flags, gameplay sources, saved-Region outcomes, encounter spawning and optional Event pools | Journey-specific committed discovery/travel sources and any new destructive world effects. Existing Events do not provide arbitrary TNT/lightning/fire actions. |
| Departures | Single-use group departures mark participants departed/Spectator and may conclude the campaign; `departures`, `Departures` | Repeatable travel retaining active crew and campaign identity. Reuse validation/recovery patterns, not the existing departure effect or receipt as a travel shortcut. |
| Navigation and readiness | Shared menu/payload patterns, setup extensions and Region geometry | Navigation table/view, known-route graph, vessel condition and configurable block-pattern checks. No navigation or multiblock readiness engine exists. |
| Voice | Optional Core `voice` / `VoiceRooms` integration with Simple Voice Chat and dimension-qualified Regions | Reuse existing voice behavior. Ship-bound room geometry would need deliberate relocation if enabled. |

### 2.2 Ownership for the proposed work

| Responsibility | Chronicle Core — shared foundation | Chronicle Journey — expedition rules and orchestration |
|---|---|---|
| Characters, roles and lore | Retain existing cards, roles, books, issuance and discovery services | Crew setup, authored documents, clues and any specific relationship rules |
| Structure state and transfer | Extend existing area/storage mechanisms with explicit live-relocation semantics, safe serialization and recoverable effects | Vessel identity, travel intent, selected source/destination and included cargo/passengers |
| Components and integrity | Small reusable block/tag/pattern checks where required by the vessel contract | Hull/engine/lift/steering definitions, equivalences, thresholds and displayed readiness |
| Physical resources | Exact inventory inspection/withdrawal primitives coordinated with durable operation evidence | Fuel alternatives, provision rules, route prices and chosen stores |
| Multiworld | A narrowly scoped integration with the single selected manager where needed by shared world-transfer primitives | Destination-to-world bindings, landing Points and intended world settings |
| Discovery/navigation | Existing Event sources, flags, audience/permission checks and explicit extension hooks | Graph, visited/known state, intelligence, unlock rules and navigation table |
| Aircraft | Explicit supported entity-transfer primitives and refusal/recovery rules | Immersive Aircraft compatibility, docking eligibility and campaign policy |
| Content and endings | Existing portable-content and campaign lifecycle facilities | Prepared maps, resources, mystery, consequences and failure/success rules |

This is the ownership direction for new work, not a claim that the listed new services already exist. Journey contains gameplay logic as well as configuration. Put demonstrably shared low-level mechanics in Core; keep route selection, expedition state and campaign policy in Journey. Potential use in a future campaign alone does not justify a universal engine. Do not duplicate existing Core systems or move Last Council's political mechanics into Journey.

### 2.3 Integration constraints inherited from the repository

- **One campaign across destination worlds.** Core runtimes are keyed by `MinecraftServer`; campaign identity, sessions, participants and journals use the server save root (`world/chronicle/...`), while Regions/Points identify a dimension. Prepared Multiworld destinations must belong to this same expedition authority. Do not reload a separate Chronicle campaign/profile on each island, switch the selected scenario during play, or reuse campaign replay as travel. Confirm the manager's actual dimension/save lifecycle before defining transfer persistence.
- **Persistent data and portable content are distinct.** Reuse strict bounded stores, revisions, immutable evidence and existing migration conventions. World role definitions live in `world/chronicle/player-roles.yaml`; assignments, discovery receipts and live operations stay world-owned. Portable books/loot/Event content follows the existing scenario profile/export paths. Extend export/import explicitly for new Journey definitions; never package current ship inventories, private discoveries or live transfer journals as defaults.
- **Live relocation differs from reusable snapshots.** Existing template capture rejects managed lore provenance and unresolved vanilla loot, and campaign adapters may normalize transient block state. A ship move must preserve the same actual cargo, managed-book identities and supported live state. Do not disable template-cloning protections globally or route travel through a lossy template. Preserve existing area-policy hooks, quotas, journals and unrelated campaign behavior.
- **Bindings need a relocation policy.** Ship-bound Regions, Points, block sites, storage, managed blocks, voice rooms and any role/respawn references must be explicitly identified and updated or rejected. Revisions and recovery evidence must prevent stale references being silently redirected. Destination infrastructure remains fixed.
- **Loaded-only and bounded operation.** Existing area bounds allow at most 262,144 cells, 512 blocks per axis and 64 chunks; payloads are bounded as well. Ship size, target readiness and any world/chunk loading policy need a scoped design. Multiworld availability alone does not satisfy loaded-terrain checks. Do not silently force-load chunks or raise limits to fit a proposed ship.
- **Server authority and holds.** Travel requests must validate the current route, revisions, exact inventories, ship, passengers and caller on the server thread. Use existing runtime holds and conservative recovery: uncertainty retains evidence and blocks effects, rather than retrying, refunding or cloning speculatively. Respect ACTIVE/non-active, Building Mode and authoring guards; a transfer hold must not end the play session.
- **Persistent resources must stay persistent.** Managed loot chests normally replace contents on new sessions and optionally active intervals. Vessel stores and depleted island caches must not accidentally participate in those refill rules. Configure distribution deliberately; do not globally change existing campaign loot behavior.
- **UI and dependencies.** Reuse Core's typed menu, setup and permission conventions. Design the new player navigation interaction before native UI work. Keep client classes out of common code and scope Multiworld to the Journey feature.

Source map: [Core bootstrap](../core/src/main/java/io/github/chronicle/core/ChronicleCore.java), [campaign runtime](../core/src/main/java/io/github/chronicle/core/server/ChronicleRuntime.java), [scenario selection](../core/src/main/java/io/github/chronicle/core/server/PackagedScenarios.java), [area capture](../core/src/main/java/io/github/chronicle/core/server/AreaChanges.java), [area application](../core/src/main/java/io/github/chronicle/core/server/WorldAreaOperations.java), [area bounds](../core/src/main/java/io/github/chronicle/core/areas/AreaBounds.java), [inventory encoding](../core/src/main/java/io/github/chronicle/core/server/InventorySnapshots.java), [departure model](../core/src/main/java/io/github/chronicle/core/departures/DepartureDefinition.java), [departure runtime](../core/src/main/java/io/github/chronicle/core/server/Departures.java), [Event sources](../core/src/main/java/io/github/chronicle/core/server/EventSources.java), [role storage](ROLE_MAP_STORAGE.md), [portable content](SCENARIO_CONTENT_EXPORT.md).

---

## 3. Fixed dependencies and target environment

- **Minecraft / loader:** The current repository targets **Minecraft Java 1.21.10, Fabric and Java 21**. `gradle.properties` pins Loader `0.19.5`, Fabric API `0.138.4+1.21.10` and Yarn `1.21.10+build.3`; `build.gradle` sets Java 21. Keep build/bootstrap pins aligned. This brief does not authorize a downgrade to 1.21.1 or another Minecraft migration.
- **World management:** **IsaiahMC's Multiworld** (`https://modrinth.com/mod/multiworld`, repository `https://github.com/IsaiahMC/multiworld`). The organizer reports using it, but it is absent from Chronicle's build/bootstrap pins and the inspected `../server/mods` directory. Treat it as the **one chosen future world-management integration**, not existing Chronicle integration. Do not recommend, add, or implement adapters for other world managers as part of this design.
- **Small flying craft:** Immersive Aircraft is deferred. Its compatibility and vehicle transfer requirements apply only if the organizer reopens smaller craft.
- **Voice:** Existing **Simple Voice Chat** setup and optional Core voice rooms. Bootstrap pins runtime `2.6.22`; Core compiles against API `2.6.20`. No new voice system is required.
- **Existing Chronicle:** Reuse the current Core and its existing systems.

### Known Multiworld pain points

The organizer has seen **world spawn positions** and **per-world difficulty** fail to persist as expected across server restarts. These are integration requirements, not reasons to build a multi-manager abstraction:

- **Journey configurations are authoritative for arrival locations.** Every destination has an explicit world ID, placement/landing anchor and safe player arrival Points. Resolve the manager's world identifiers to actual dimension keys and reuse Core's dimension-qualified Point/site validation; do not equate display names with world identity or rely solely on Multiworld's `/mw spawn` being remembered.
- **Desired world settings must be validated on load/restart.** Document and apply any reliable solution for intended difficulty and other per-world settings; verify the installed Multiworld version's actual capabilities. Do not silently assert that independent difficulty works if it cannot be made reliable.
- World availability must be checked before transfer, and missing/unloaded/renamed worlds must block departure safely.
- Do not use a command-only teleport as a substitute for moving a structure and its contents.

The [Multiworld README](https://github.com/IsaiahMC/multiworld) documents `/mw tp`, `/mw setspawn`, `/mw difficulty` and `/mw gamerule`. Checked on 3 December 2026: [issue #174](https://github.com/IsaiahMC/multiworld/issues/174) reports difficulty reset with Fabric 1.21.1 / Multiworld 1.13.1; [issue #176](https://github.com/IsaiahMC/multiworld/issues/176) reports gamerule reset on Minecraft 1.21.11. These reports do not establish behavior on Chronicle's 1.21.10 target. Exact compatible Multiworld/aircraft artifacts, APIs, spawn/settings persistence and transfer behavior remain unverified; no dependency was installed or changed in this pass.

---

## 4. Format of a Journey campaign

A Journey is a **destination-driven shared expedition with an accompanying mystery**. The crew starts with a destination or mission, but the route, supplies, discovered knowledge, relationships, and outcome develop through play.

For the first campaign:

- The party assembles at a **sky dock** and takes possession of a larger **block-built airship**.
- The world consists of **floating islands, island clusters, archipelagos, ruins, and resupply locations**. A map/world may contain **multiple islands** and is not one-to-one with a session.
- The crew wants to reach a distant destination; something mysterious about the skyways or past civilization emerges as supporting narrative. **The exact plot, destination and lore are not yet fixed.**
- Session count is approximately **6–8** as a preparation target, **not** a hard-coded schedule or predetermined list of mandatory worlds.
- Players may travel between several prepared worlds in one session if gameplay permits, or remain in one for a full session or longer.
- Maps are prepared in advance (including with the floating-island world generator and Axiom). The system must not require generating or editing new terrain live during a session.
- Some destinations are major story locations; others may simply be farms, forests, fuel stops, mines, abandoned ports, or small clusters where the crew can restock and roleplay.
- Islands and resource caches retain their state after exploration; revisiting a place should not magically replenish harvested materials unless a specific in-world mechanism does so.

**Do not implement the previous sample session-by-session progression as the canonical campaign.** The organizer explicitly rejected a fixed sequence of example islands/sessions.

---

## 5. Main expedition vessel: real, movable, persistent structure

The principal ship may be an **airship** for Campaign 01 or a **sailing ship** in a future Journey. It is an actual player-accessible, block-built structure.

### 5.1 Vessel definition

The organizer registers the vessel through Journey's Ship setup using Core Regions, Points and Block sites. The vessel definition covers the following.

- Structure/ship identifier and name.
- Current world and location; intended travel placement anchor/offset.
- Defined capture bounds, with the ability for the organizer to extend them when the vessel is deliberately expanded.
- Optional structural regions (hull, deck, sails/lift envelope, cabins, etc.).
- Configured critical components and patterns (engine, lift, steering, etc.).
- Configured storage inventories and docking zone(s).
- Recognized crew/passenger behavior and safe placement points.

Players can **decorate, rebuild, damage, repair and alter** the vessel. Those changes must persist. It is not a fixed schematic that resets on every arrival.

### 5.2 Transfer between worlds

Departure moves **the current ship**, not a new copy. The transfer includes:

- Blocks, orientation, relevant block states and all supported block-entity data.
- Containers and **exact** stored items (including named/custom/modded items).
- Books on lecterns, signs and other information-bearing blocks.
- Damage and repairs, plus legitimate modifications inside the registered bounds.
- Players aboard and their safe relative positions.
- Docked compatible vehicles and their state, when within the designated docking zone.
- Other explicitly supported passenger/entities as defined by Core; do not silently discard unsupported entities.

**Current limitation:** `AreaChanges.vanillaBlockEntity` deliberately rejects lecterns and other unsupported block entities; this pass does not establish a silent data-loss bug. Lecterns and the furnace/smoker examples below need explicit tested live-state support before they can travel. Keep safe refusal for every unsupported type; do not broaden the allowlist without proving capture, placement and recovery. Static snapshot support alone does not prove a block entity can relocate with its identity and references intact.

### 5.3 Transfer safety and persistence

A transfer must have one durable coordinating operation. It cannot be made atomic merely by teleporting players or calling the existing area service twice: source retirement, destination placement, resource deduction, passengers and metadata span multiple saves. Define ordered stages and exact recovery evidence before implementation. Requirements:

1. Validate source vessel, destination world, destination footprint, crew/passengers, critical systems, route and all required physical resources.
2. Prevent the same supplies being consumed twice (or an item/vehicle/ship being duplicated) if interrupted.
3. Preserve a recoverable state/backup until arrival is confirmed.
4. Transfer and place the ship, its inventories, passengers and eligible vehicles at configured positions.
5. Update the ship's canonical location and deduct travel resources **exactly once**.
6. Clear or otherwise safely retire the old physical instance; there must never be two usable copies as a side effect of a completed travel action.
7. Survive server stop/restart or errors mid-transfer with explicit recovery, not silent loss.

A destination must reserve enough clear space for the actual structure. **Never overwrite prepared world builds or wipe an existing area silently.** Orientation changes should only be used if supported and correctly rotate block states and related entities.

This is **world-to-world relocation**, not a request to implement continuously moving block-ship physics or a real-time flight simulator.

### 5.4 Reusable ships

Organizers can register a ship from a Minecraft build and export it as a reusable template, either on its own or with the expedition's mod settings. A downloadable ship carries its hull, navigation table, supply sites, configured components, and respawn Points. The receiving organizer chooses where to place and register it in their world.

Journey also ships a catalog of starter ships built by the organizer. Bundled and downloaded ships use the same format and setup flow. Once placed, every ship becomes the persistent vessel for that expedition and keeps the crew's changes as it travels.

---

## 6. Damage, structural integrity and critical components

A ship can be damaged physically by TNT, storms, accidents and story events. The resulting holes and missing blocks are real and continue to exist until repaired by the crew.

### 6.1 Structural integrity

The desired system is a **simple, legible condition/flight-readiness model**, not full stress or physics simulation:

- Register structural regions and acceptable block categories/patterns.
- Inspect how much of the required structural material or support still exists.
- Report condition (e.g. percentage or clear status) and specific missing critical components.
- Permit repairs by **physically replacing the required blocks** from the players' inventories.
- Accept configured equivalent replacement materials where appropriate (e.g. valid timber alternatives), rather than requiring exact original block identity everywhere.
- Allow modifications/decorations without treating every changed cosmetic block as damage.
- Enforce configured readiness thresholds before departure.

A valid first implementation might use designated structural positions/regions, permitted block tags and/or a baseline snapshot. Exact algorithm is a Core implementation decision. Avoid connected-component physics, aerodynamics and realistic buoyancy for this project.

### 6.2 Critical components as multiblocks

Key systems can be **player-built combinations of ordinary blocks**, not necessarily custom machine blocks:

- **Engine:** Example concept: iron blocks + furnace/smoker or other configured components.
- **Lift system / sails:** A registered region or multiblock structure appropriate to an airship or sailing ship.
- **Steering/navigation apparatus:** Another configurable pattern or component.
- Other subsystems only if they provide a clear gameplay reason.

Chronicle Core needs **new reusable pattern/region validation** for this contract; existing Region geometry does not evaluate engines or integrity. Journey chooses which components are required and what patterns count as functional.

A destroyed critical component can prevent departure even if the remaining hull is mostly intact. The crew must rebuild it using physical blocks. The organizer should be able to inspect why travel is blocked.

### 6.3 Storm and disaster events

- An authored incident may cause real TNT damage, lightning, fires or a staged explosion. Existing Events can deliver cues, set flags, apply saved Region states and spawn configured encounters; arbitrary destructive incidents need an explicit supported action/integration. Do not assume a generic command executor exists or use saved-state replacement to stand in for damage that should result from play.
- Ship damage should be evaluated from the **actual resulting block state**.
- Repairs and lost cargo matter afterward; there should be no automatic restoration at the next destination.
- Events can affect resource calculations or route availability when specifically authored as part of campaign content.
- **Do not force a rescue, guaranteed spare parts, or an unwinnable cutscene reversal.** Failure is allowed.

### 6.4 Route danger

The organizer sets danger for each directed route. Danger sets the chance that a passage has an incident and the kinds of incidents it can draw. Roll at commitment and save the outcome for recovery. The crew can review the danger before the roll. Each later crossing rolls again. The exact coal and food quote is independent of incident damage or losses.

| Chart label | Starting chance per crossing | Incident examples |
|---|---:|---|
| Low | 5% | Thunderstorm with a lightning strike on the ship |
| Medium | 15% | Stronger storm, repeated strikes, or localized fire damage |
| High | 35% | Severe storm with visible windblown debris that explodes on impact and damages the ship |
| Unknown | Hidden | Uses the organizer's configured chance and incident pool |

These are provisional, editable rates. The organizer sees the chance and allowed incidents in the route editor. The crew sees the danger label on the chart and at departure review. Unknown describes what the crew knows. The server still uses a configured severity and chance and keeps both private for that route. Existing routes retain their current behavior until the organizer configures danger.

Quiet passages go straight to the destination. A complication moves the ship and its confirmed crew to a dedicated transit world during the passage. The supply charge is paid once. Crew can act underway and the finished passage carries actual damage, repairs and cargo changes onward. Storms use Minecraft's vanilla weather. Each confirmed traveler independently rolls for a lightning strike at the exposed deck or roof above their current position while aboard. Stronger storms last longer, raise each traveler's chance of drawing a bolt and send more visible lightning through the sky around the ship. Severe storms can also drive rocks into the vessel. The blast can damage the hull, machinery and loaded containers. The navigation table survives and destroyed containers lose their contents. Only operators see the storm countdown. **Pirate waters** can stop the voyage with a physical raider across open air. Its pillager crews fire cannons and axe guards protect its supplies. The crew can stay aboard or find their own way across to fight and loot during the visible boarding countdown. At expiry or after silencing the cannons, they can regroup and continue from their navigation table using the original passage.

---

## 7. Physical resources, exact travel costs and supply management

Supplies must be **real Minecraft items**, physically collected and put into designated ship storage. Journey must not use purely fictional “fuel points” or “provision tokens” in place of inventories.

### 7.1 Fuel

- Configurable accepted items, e.g. coal, charcoal, logs or other defined combustibles.
- A route requires a **precise amount**, displayed before departure.
- Example: *“Verdant Isles: 16 coal”* vs *“Ashen Observatory: 28 coal.”*
- The interface also shows **what is actually available** in the configured ship stores, e.g. *“Stored: 32 coal.”*
- If multiple materials can be used as fuel, conversion rates must be explicit, and the UI must show **the exact items/amounts that will be deducted** before confirmation. No opaque “fuel units” that hide consumption.
- Fuel must be deducted from actual inventories, not a separate balance that can diverge from chest contents.
- No departure when required resources are unavailable, unless a specific separately designed mechanic explicitly changes the requirements.

### 7.2 Food

- Food is physically gathered, cooked, carried, stored and eaten as usual.
- Travel may additionally deduct a **clearly disclosed, exact quantity** of provisions from the ship stores if this rule is enabled for the campaign.
- Keep normal survival hunger meaningful; avoid double counting food costs without showing that both rules are active.
- Examples and values are for balancing, not yet canon.

#### Return harvest

The organizer can mark crop plots in the expedition's worlds. With a return voyage configured, the first completed arrival at the final destination matures replanted crops in those plots once. The crew can gather those crops when they revisit the plots on the way home. The plot must still contain planted crops. Unplanted plots and resources elsewhere retain their normal campaign growth rules. Repeated trips to the finale give no additional refresh.

### 7.3 Repairs and equipment

- Repair materials are actual placed blocks/items. An engine built from iron must be rebuilt with appropriate materials.
- Supplies can be consumed in competing ways: timber used for fuel is not available for hull repairs.
- Deferred smaller craft can use the chosen vehicle mod's own repair and fuel mechanics if that feature returns to scope.

### 7.4 Honest, exact cost presentation

For each currently known route, the navigation view should disclose **exact deterministic requirements**:

| Example route | Required resources | Current supplies | Result |
|---|---|---|---|
| Nearby farms | 16 coal + 4 bread | 32 coal + 18 bread | Can depart |
| Distant ruins | 28 coal + 8 bread | 32 coal + 18 bread | Can depart; little fuel left |
| Storm passage | 40 coal + 8 bread | 32 coal + 18 bread | Cannot depart yet |

These are **illustrative numbers**. A campaign may make a storm dangerous through authored uncertainty, but known route requirements must not be vague labels like “moderate fuel.” Unforeseen damage or resource loss from an event is a **distinct additional consequence**, not secretly altered base travel cost.

---

## 8. Navigation table and prepared destination network

The central player-facing interaction is a **navigation/map table** on the ship. It should feel like a roguelike path-selection map while remaining an in-world RP tool.

### 8.1 Network configuration

The organizer defines a network of prepared destinations. Each location can represent one world containing **one island or an entire archipelago**. Route connections between worlds are authored in advance; they do not have to form a linear chain.

Every destination has, at minimum:

- Stable destination ID and display name.
- Multiworld world ID and valid ship landing/placement anchor.
- Safe arrival/boarding settings as required.
- Links to other destinations, including allowed direction(s).
- Exact travel cost **per route** in physical items, with explicit fuel alternatives if used.
- Visibility/unlock conditions.
- Potentially discoverable information, such as known forests, ruins, fuel deposits or rumours of danger.
- Optional environment settings and conditions/effects that belong to that destination.
- Persistent visited/discovered state.

A path may be available only after a crew discovery, or may become impractical because the ship is damaged or undersupplied. Route access and the crew's knowledge of it are separate states.

### 8.2 Player-facing navigation

The table should show:

1. The crew's current location.
2. Destinations/routes **currently known** to the crew and their map connections.
3. Exact travel resources and currently held quantities.
4. Readiness problems (e.g. engine destroyed, insufficient fuel, occupied destination).
5. Destination descriptions and intelligence that players have actually acquired.
6. A controlled procedure for committing to departure, with a clear final confirmation.

Undiscovered locations should not be revealed simply because they exist in configuration. They may be absent from the chart or represented as a partial/unknown route **only if the crew has discovered that such a route exists**.

The destination can be chosen through player discussion and an in-game action, with appropriate access/crew authorization configured by the event. **Do not prescribe a single permanent captain or a forced majority vote as the only option**; these can be campaign settings or roleplay arrangements.

### 8.3 No forced narrative routing

- If the crew chooses the farmlands rather than the observatory, it visits the **farmlands**.
- If an optional island is never discovered, that island may never be visited.
- Do not silently spawn its quest, secret, reward or revelation on another island just to force content delivery.
- Do not require the group to visit every prepared map to make an “approved” playthrough.
- Author at least one route from the starting dock to the intended final destination using only islands and passages available without clues. Clues can reveal shorter routes, resupply islands and other advantages. Crew choices, shortages and damage can still leave the expedition unable to finish.

---

## 9. Information and discovery — in-world only

**Hard rule from the organizer: REMOVE “GM-revealed navigation information” as a gameplay content channel.** All player-facing information about routes, destinations and mysteries must come from **in-game discovery**.

Use Chronicle's existing lore books and interactive event systems. Possible sources include:

- Written books, journals, charts, letters and maps found in ruins or settlements.
- Physical signs, landmarks, navigation runes or instruments on islands.
- Interaction with a particular block, item or location.
- Player actions that meet a predefined, in-world discovery condition.
- Initial expedition documents **physically given** to the crew at the starting dock.

Connect discoveries through the existing trusted `book_found`, `book_opened` or successful block-interaction sources and Event flag outcomes where they fit. In Core, **found** means a valid managed book reached player inventory; **opened** is a separate observed gameplay action and does not prove every page was read. Author the intended trigger explicitly. Journey still needs to interpret those flags for route/intelligence state and filter its player view. Private or per-player knowledge requires a separately scoped visibility contract rather than assuming ordinary campaign flags are secret.

### Information must distinguish fact from report

The chart may contain statements such as:

- **Verified logistics:** “Travel requires 16 coal and 4 bread.”
- **Historical record:** “An old trading map lists cultivated fields and fuel stores on the island.”
- **Unverified rumour:** “A damaged journal claims there are workable coal seams.”
- **Learned fact:** “The crew found coal in the eastern mine.”

The latter three are **world information** and may be partial, outdated or incorrect in-fiction. Deterministic **travel costs must not be inaccurate**.

### What GM tools may and may not do

A GM/organizer still needs normal preparation, testing, configuration, debugging and event controls, as well as the ability to trigger world incidents. **However, the normal campaign information-delivery flow must not rely on manual GM reveals or invisible GM unlocks.** A prepared island may simply remain undiscovered. Do not implement an automatic clue-reassignment/failsafe reveal mechanism.

Place each Journey clue at its authored source as a one-time discovery opportunity. Skip Core's **Keep placed until found** and recurring loot distribution for those books. A missed clue stays at its original source if still present, so the crew gains it only if they actually go there and find it. A lost clue stays lost. Journeys can reach the finale with zero clues. Emergency administrative corrections address bugs outside the narrative discovery flow.

---

## 10. Smaller craft

The main ship is a **block-built transferable structure**. The organizer reopened this work for Minecraft 1.21.1 on 27 December 2026. See the [setup guide](SETUP.md#aircraft-and-cushions-on-minecraft-1211) for docking, cushions and the standing crew requirement.

Desired behaviors:

- Players can launch small aircraft from the mothership and fly between islands in the same world.
- Vehicles have their own real condition, inventory and fuel rules as supplied by Immersive Aircraft.
- Aircraft can be damaged, destroyed, abandoned, recovered, repaired and replaced where the mod permits.
- Configure a **docking/cargo region** on the main ship.
- **Only correctly docked/safely registered aircraft** are transferred with the main ship between worlds; those left behind remain in their current world.
- Preserve transferred vehicle identity, fuel, storage, damage and upgrades. No free new vehicle spawns at every arrival.
- Prevent entity duplication or loss during ship transfer.
- Define safe passenger handling: crew should not disappear, be left inside a moving vehicle incorrectly, or arrive inside blocks.

**Compatibility/feasibility must be tested against the installed version and entity serialization rules.** Where an exact state cannot be moved reliably, departure should fail safely or require a documented workaround; do not silently substitute pristine replacement craft.

---

## 11. Consequences, loss and campaign failure

A successful trip to the final destination is **not guaranteed**. Travel decisions can have irreversible consequences.

Examples of legitimate outcomes:

- The ship is destroyed or its essential systems cannot be repaired with available supplies.
- The crew runs out of fuel at an island with no viable source and no affordable route away.
- Food runs out and ordinary survival consequences become serious.
- Supplies at another island become inaccessible to the crew.
- The group deliberately abandons the expedition or settles somewhere.
- The destination is never discovered, or the crew takes a route that makes reaching it impossible.
- The group survives and reaches the intended destination, then faces the final narrative question.

**No unconditional safety net.** Do not automatically grant fuel, spawn rescue craft, teleport the ship to safety, or force-discover a missing route. The GM may narrate an ending based on the actual state of the campaign.

At the same time, outcomes must feel **earned rather than arbitrary**. The player-facing system must communicate known physical requirements and the state of the vessel, while allowing uncertainty about environmental threats and unknown islands.

Character death/permanence rules remain a Journey design decision. Core has role/per-player respawn destinations and participation/departure state, not a universal configurable death/permadeath engine. Reuse those foundations where appropriate; do not inherit Last Council elimination or treat ordinary travel as a permanent departure.

---

## 12. Roleplay and events aboard the vessel

The vessel is the continuity between changing locations. It should be possible for players to:

- Claim cabins or shared spaces, store possessions and personalize the ship.
- Hold meetings around the navigation table and argue over routes, risks and resource allocation.
- Repair real damage caused by environmental incidents.
- Prepare landing parties and decide how many smaller craft to risk.
- Return from an island with supplies or discoveries that genuinely change future options.
- See visible changes to the ship over time.

Reuse Chronicle's existing character cards, roles, lore books and Event tools. Relationships are player-authored roleplay unless a specific new rule requires persisted mechanics. The mod must not become a quest checklist or an automated NPC narrative.

The GM may prepare and trigger complications such as storms or damage **without** controlling what route knowledge the crew receives outside in-world clues. Some sessions may have no major crisis; ordinary resource stops can be useful breathing room for character development.

---

## 13. Configuration owned by Chronicle Journey

The following are **campaign-specific data/settings**, not hard-coded universal Core assumptions:

| Configurable area | Example fields / behavior |
|---|---|
| Expedition identity | Campaign ID, vessel ID, campaign title, enabled rules |
| Destinations | IDs, Multiworld world names, map labels, ship arrival anchors, safe positions |
| Routes | From/to, directions, visibility conditions, exact item requirements, additional authored hazards |
| Knowledge | Starting documents/knowledge, clue triggers, unlock flags, descriptions, rumours |
| Ship definition | Capture bounds, allowed edits, structural zones, docking zones, storage definitions |
| Critical components | Block patterns/tags and required counts for engine, steering, lift/sails |
| Integrity/readiness | Thresholds, repair-equivalence rules, departure blockers |
| Fuel | Accepted item IDs/tags, exchange ratios and exact withdrawal policy |
| Food | Required supplies per journey, supported foods, travel-consumption policy |
| Travel permissions | Who may initiate/confirm departure; optional group approval if desired |
| World settings | Target arrival positions, intended difficulty and supported per-world rules |
| Campaign consequences | Authored events, damage conditions, destination-specific environmental modifiers |

These settings should be authorable **before** play, persisted, and modifiable safely by the organizer between sessions. A coding agent may choose an appropriate data format already used elsewhere in Chronicle; this document does **not** prescribe a new serialization system.

### Example route (illustrative, not final syntax)

- **From:** `sky_dock`
- **To:** `verdant_isles`
- **Destination world:** `journey_verdant_isles`
- **Landing anchor:** Organizer-chosen clear coordinate and orientation
- **Access:** Route visible from campaign start
- **Normal cost:** 16 coal, 4 bread
- **Intelligence shown:** “Former agricultural islands; timber likely. Reports are old.”
- **Intelligence source:** Navigation chart supplied at the sky dock
- **On arrival:** Persistent ship transfer; no world reset; any authored events remain conditional

A separate undiscovered destination might require reading a journal on the island before its route is added to the navigation table.

---

## 14. Interface and player experience requirements

Use Core's existing menu/popup, setup, server validation and payload patterns for organizer workflows. The player-facing navigation table and ship-condition/departure views are new Journey UI; they are not present in the shipped menu. The existing operator-only Players extension is not a public crew interface. Design/review these flows before implementing them, including compact layouts, stale confirmations and undiscovered-data filtering.

### Navigation view

A compelling **in-world navigation table** showing a connected map/graph of known destinations, selected route details and exact requirements. It must not be a purely decorative image; destinations and availability reflect current campaign state.

### Ship condition view

Accessible inspection of vessel readiness, including:

- Hull/structure condition.
- Required critical systems and whether they are functional.
- Exact missing requirements for departure.
- Relevant storage totals and vehicle docking status.

### Departure confirmation

Before committing, show:

- Selected actual destination/world.
- Exact items that will be taken and storage totals afterward.
- Whether the ship is physically ready.
- Which passengers are included. Docked aircraft are deferred.
- Any known special route conditions.

The UI must give an understandable reason when departure is blocked; do not let the action silently fail.

---

## 15. Non-goals / explicitly rejected directions

- **Do not** create a fully simulated, continuously flying block-built airship with rigid-body physics.
- **Do not** use a static hub ship and resettable cosmetic replicas at each island.
- **Do not** replace real supplies with an opaque abstract “fuel point” counter.
- **Do not** treat each world as exactly one session.
- **Do not** create a fixed seven-session sequence or force the crew along specific maps.
- **Do not** hide deterministic travel costs behind vague difficulty ratings.
- **Do not** add a generic multiworld-backend architecture or support a list of alternative world managers. **Multiworld is the chosen dependency.**
- **Do not** require manual GM unlocking or revealing of destinations or mystery information as a normal narrative mechanic.
- **Do not** force optional clues or islands to be encountered; missing content is a permitted outcome.
- **Do not** automatically rescue a stranded expedition or guarantee the intended finale.
- **Do not** build an NPC-driven MMO quest system or make PvP the central challenge.
- **Do not** duplicate existing roles, lore books, area snapshots or Events, or mistake them for completed live transfer. Add only the explicitly needed shared mechanics; relationships do not require a new engine merely because they appear in the story.

---

## 16. Required behavior / acceptance scenarios

These are functional acceptance scenarios, **not** a prescribed milestone or implementation roadmap.

1. **Two prepared worlds, one actual ship:** A registered vessel can move from a sky-dock world to an island world and back, preserving nontrivial changes to its hull.
2. **Block entities survive:** Chests/barrels retain exact inventories; lecterns retain books; signs and other supported block entities survive transfer and server restart. Unsupported state produces a clear safe failure, not silent data loss.
3. **Real damage persists:** TNT damages the ship; the ship transfers while damaged; the damage remains until players manually rebuild the affected region.
4. **Critical component is physical:** Removing part of a configured multiblock engine blocks departure; rebuilding it with required blocks restores functionality.
5. **Resources are real:** A 16-coal trip with 32 coal aboard uses exactly 16 from the relevant actual storage; a trip requiring 28 coal is refused with only 20. No inventory duplication or double charge occurs.
6. **Map is actually navigable:** The crew sees the prepared, currently known route graph, can select a valid route, and can travel more than once in a session.
7. **Clues unlock routes:** A prepared book/item/world interaction reveals a previously unknown route. Without triggering that discoverable clue, the route remains unavailable even if other islands are visited.
8. **No GM information dependency:** A normal playthrough can discover or permanently miss an island without a moderator manually revealing it or the system silently relocating its clues.
9. **Prepared archipelago works:** One prepared destination can contain multiple distinct floating islands. Small aircraft movement is deferred.
10. **Deferred: aircraft persist or are left behind.** A docked aircraft transfers with correct identity, fuel and condition. An undocked aircraft stays in its world. No duplicates appear after restart.
11. **Server restart safe:** Ship state, stored resources, route discoveries, current world, arrival coordinates and compatible entity state persist through restarts.
12. **Known Multiworld issues contained:** A restart does not cause Journey to forget its configured landing position; intended difficulty behavior is tested/documented honestly, including any unresolved upstream limitation.
13. **Failure is real:** With no valid route/resources or an irreparable critical component, the crew cannot depart. The system does not generate free resources or a rescue.
14. **Future setting is viable:** A later campaign can configure a conventional sailing ship and different maps without rewriting Chronicle Core's transferable-structure, resource or component mechanics.
15. **Optional discoveries help the crew:** Starting with no discoveries, the crew can follow an authored baseline path to the finale. Skipping a clue leaves its shortcuts and resupply islands hidden. Finding that clue at its original source opens the corresponding options.
16. **Danger follows the route:** Controlled rolls exercise a quiet crossing and each configured incident pool. Unknown hides the underlying setting from crew. Recovery retains the same outcome, and applied ship damage remains until repaired.
17. **Ships are reusable:** A template can be shared by itself, exported with expedition settings, or bundled with Journey. A fresh campaign can place it at a different dock and sail it with its registered fixtures intact.
18. **The return leg has a second harvest:** Only marked plots with replanted crops mature after the first qualifying finale arrival. A restart during the refresh or another visit to the finale gives no extra harvest.

---

## 17. Open decisions — configurable, not reasons to redesign the concept

The following values and policies have **not** been finalized. They should be selected with the organizer or provisionally configured, not baked in as universal facts:

- Actual fuel conversion rules and whether the first campaign uses coal-only or allows multiple fuels.
- Whether the travel provision cost is enabled alongside vanilla hunger, and its exact quantities.
- Integrity thresholds and which block categories count for each ship section.
- Exact ship footprint and maximum permitted expansion before the registered region must be updated.
- Which block entities, passengers and modded vehicle data can be transferred reliably in the installed modpack.
- The precise rule for selecting/authorizing a destination (captain, shared confirmation, etc.).
- Whether route costs are fixed per edge or affected by *explicitly visible* conditions, such as a known storm detour.
- Route danger rates, the damage limits of individual storms and whether the pirate encounter fits the first campaign.
- Choose which crop plots offer a second harvest and how abundant they are. Place them where they support the return journey's intended route choices.
- Difficulty/gamerule behavior that can be reliably applied to worlds managed by the pinned version of Multiworld.
- Starting destination, final destination, mystery, route graph and the number of prepared world maps.
- Specific defeat/death rules and how the GM narrates a failed expedition.

**These are tuning/compatibility decisions.** They do not reopen the agreed basic design: physical supplies, movable damageable ship, in-game discoveries, predetermined map graph, one Multiworld integration, and genuine failure.

---

## 18. Guidance to the coding agent

When using this brief:

1. **Inspect existing Chronicle Core first.** Identify which role, relationship, lore-book, event, structure capture, world state and UI features actually exist; avoid parallel reimplementations and do not assume unfinished mechanics are complete.
2. Follow the **Core/Journey ownership direction and existing constraints in section 2**. Put concrete shared primitives in Core; keep expedition orchestration, graph, rules and content in Journey. Establish the missing transfer contract before editing schemas or implementing a universal abstraction.
3. Use **IsaiahMC Multiworld** as the **only** world-management dependency. Verify version-specific APIs/capabilities before choosing an integration technique. Do not propose a new world manager or multi-backend adapter.
4. Keep Immersive Aircraft and its docking integration deferred while implementing the main expedition vessel.
5. Treat **book/lectern and other block-entity persistence** and **recoverable no-duplication ship transfer** as fundamental correctness requirements. Preserve live managed-book provenance; do not reuse clone-oriented template normalization. Fault/restart tests must establish the transfer guarantees rather than assuming cross-world saves are atomic.
6. Preserve **real losses and optional discoveries**; do not invent fallback loot, route reveals, or guaranteed success.
7. Prefer existing Chronicle conventions for configuration and UI rather than imposing a new architecture from this document.
8. If an acceptance scenario cannot be achieved with the actual dependencies, document the specific technical blocker and propose the smallest viable change **without changing the game's agreed design behind the organizer's back**.

### First-pass review outcome

The first architecture review established the existing Core surfaces. Implementation progress and dependency checks are tracked in the plan. Fuel values, route graph and story remain the organizer's decisions. Verify the active acceptance scenarios including failure and restart at every travel stage, isolation from other campaigns, session continuity, preserved book identities and private route knowledge. [Implementation plan](JOURNEY_IMPLEMENTATION_PLAN.md)

### Reference links (technical verification)

- Multiworld project: https://modrinth.com/mod/multiworld
- Multiworld documentation/source: https://github.com/IsaiahMC/multiworld
- Reported difficulty restart problem: https://github.com/IsaiahMC/multiworld/issues/174
- Reported gamerules restart problem: https://github.com/IsaiahMC/multiworld/issues/176
- Immersive Aircraft: https://modrinth.com/mod/immersive-aircraft
- Build target and dependency pins: [gradle.properties](../gradle.properties), [bootstrap.lock.json](../bootstrap.lock.json), [Core dependencies](../core/build.gradle). The original 1.21.1 Aircraft example is not a compatible pin for this repository.

---

**Short design statement (target behavior):** *Chronicle Journey will connect prepared worlds into a discoverable expedition. New Core transfer/resource/component support will preserve a real, destructible ship. Journey will determine destinations, actual travel costs, clues and campaign rules. Players will gather physical supplies, choose genuine routes, and may succeed, get lost, or fail outright.*
