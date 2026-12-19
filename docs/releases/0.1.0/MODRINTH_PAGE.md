# Chronicle Journey

**One crew. One ship. An expedition shaped by the choices you make together.**

Chronicle Journey is a multiplayer expedition companion for [Chronicle Core](https://modrinth.com/mod/chronicles). Build or prepare a vessel, load it with physical supplies and take your crew through an authored network of destinations. The ship you arrive in is the ship you left in: its cargo, damage, repairs and supported fixtures travel with you.

Journey is made for server owners and organizers building their own campaigns. It provides the travel systems and in-game setup tools; it does not generate an archipelago or include a finished story map.

## Your ship is part of the adventure

Register a block-built vessel and choose its navigation table, supply containers, structural components and crew respawn Points. The crew can edit and repair it during play. A damaged required component can prevent departure until someone fixes it.

Travel uses real supplies from the marked stores. Routes can charge fuel and food according to distance and the number of travelers. Before sailing, the navigator reviews the destination, exact supply quote, readiness and who is coming aboard. A changed crew, damaged component, occupied berth or stale quote requires a fresh review.

Depending on the campaign rules, everyone must board or the crew can explicitly leave people ashore. Those left behind stay in their world; they are not silently teleported into the expedition.

## Discover routes in the world

Open the crew chart at the ship's cartography table. It shows the destinations and route information the campaign has revealed to your crew. Undiscovered islands and hidden details stay off the ordinary player view.

Organizers can connect discoveries to Chronicle's managed lore books. An old chart or explorer's journal can reveal a shortcut, resupply stop or another destination. A campaign can also provide a clue-free route to its finale, leaving discoveries as useful opportunities rather than mandatory instructions.

## A crossing can change the ship

Routes can be quiet or carry configured danger. Optional storm passages use Journey's transit world for thunderstorms, scheduled lightning and flying debris that can damage the vessel and its cargo. Pirate waters can introduce a temporary raider with cannons, guards, loot and a boarding opportunity.

Encounter progress and committed travel outcomes survive a restart. Damage, lost supplies and player repairs remain part of the ship's actual state. The navigation table is protected so a damaged crew can still review its next move.

These are configurable campaign tools, not unavoidable encounters on every route.

## Build a campaign that can be revisited

- **Persistent destinations:** return to prepared worlds and keep the campaign's progress across visits.
- **Independent play sessions:** make several crossings in one Chronicle session without resetting the campaign.
- **Travel Events:** connect completed crossings and arrivals to authored Chronicle Events, including a finale.
- **Return voyages:** require the crew to return home when that fits the campaign.
- **Finite resources:** optionally disable the supported natural crop/tree growth across expedition worlds.
- **A second harvest:** mark replanted crop plots for a one-time refresh when the crew first reaches the qualifying finale on a return voyage.
- **Reusable ships:** capture, export and import crew or pirate ship templates, by themselves or with the expedition's settings.

## In-game preparation

Operators use Chronicle's **Game setup** entries for the expedition, ship, pirate ship and Journey rules. Prepare the destination worlds, bind their Core landing Points, author routes and discoveries, then register the vessel and its fixtures. The route editor can check departure and arrival berths against the actual ship before the crew gets there.

Journey supplies the transit dimension and loads selected passage footprints temporarily when needed. It does not keep every island permanently loaded.

See the [setup guide](https://github.com/Blunthorn-Modding/Chronicles-Journey/blob/main/docs/SETUP.md) for supported ship state, configuration and map preparation.

## Installation

Install the matching mods on the **server and every player's client**:

1. Minecraft Java **1.21.10**, **Java 21+** and **Fabric Loader 0.19.5+**.
2. [Fabric API](https://modrinth.com/mod/fabric-api). The tested release is **0.138.4+1.21.10**.
3. [Chronicle Core](https://modrinth.com/mod/chronicles) **0.4.0**.
4. **Chronicle Journey 0.1.0**.

For the documented cross-world campaign setup, the tested provider is [Multiworld](https://modrinth.com/mod/multiworld) **1.13.1** with [iCommon](https://modrinth.com/mod/icommon) **API 107**. Install these when using that prepared-world arrangement and follow their own dependency instructions. Journey's transit dimension is already bundled.

Simple Voice Chat can be added separately for proximity roleplay. No third-party mod jars are bundled with Journey.

When several Chronicle companions are installed, select the campaign before creating its world. An existing world's saved scenario identity cannot be switched to another campaign as a live editor action.

## Public beta

The current build has automated tests and dedicated-server compatibility checks. Earlier native development rehearsals cover crossings, restart recovery, discoveries, storms, pirates, return harvest and portable templates. A complete campaign rehearsal with a production archipelago and a real group is still outstanding, along with map-specific balance and content acceptance.

Use the documented supported blocks and block entities when preparing a vessel. Arbitrary modded vehicles and smaller aircraft are not supported by this beta. Confirm per-world difficulty and game rules after restarting the actual campaign server. Back up the campaign save, all managed dimensions and configuration together before an upgrade.

## Source, support and license

- [Source and setup documentation](https://github.com/Blunthorn-Modding/Chronicles-Journey)
- [Report an issue](https://github.com/Blunthorn-Modding/Chronicles-Journey/issues)
- [Chronicle Core](https://modrinth.com/mod/chronicles)

Original Journey code and assets are licensed under **MIT**. Chronicle Core and optional dependencies retain their own licenses and notices. Minecraft is a separate Mojang/Microsoft product; Chronicle Journey is not an official Minecraft product.
