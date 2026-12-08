# Journey architecture

This repository builds `chronicle_journey`. Common source lives under
`src/main/java/io/github/chronicle/journey/`.

| Source | Responsibility |
| --- | --- |
| `Journey.java`, `JourneyConfig.java` | Scenario registration and prepared routes/destinations |
| `JourneyExpeditionEditor.java`, `JourneyUi.java` | Operator setup, revision-checked configuration saves, and bounded client payloads |
| `JourneyNavigation.java`, `JourneyChartScreen.java`, `JourneyEditorScreen.java` | Filtered navigation table, reviewed passage and organizer editing screens |
| `VesselRegistration.java`, `VesselSites.java` | Current hull, revisioned Core chest and Point bindings, and capture of multiblock readiness Regions |
| `JourneyRespawns.java`, `ShipRespawnMixin.java` | Resolve attached ship Points for Core's manual and role respawn policies at the current dock |
| `VesselInspection.java`, `VesselSupplies.java` | Footprint checks, inventory quotes and deterministic debit in the prepared destination snapshot |
| `VesselReadiness.java` | Required component patterns checked against the live source snapshot |
| `RouteDiscovery.java` | Shared chart and departure availability from durable Core book Event completions |
| `TransferJournal.java`, `VesselTransfer.java` | Durable transfer evidence and recovery checkpoints |
| `CrewBoarding.java`, `PassengerManifest.java`, `PassengerTravel.java` | Passenger roster, confirmation and saved arrival handling |

Core's shared authoring, Regions, Points, sessions and runtime holds are
consumed from the pinned artifact. Journey does not contain a fork of Core.
Travel is independent of play-session boundaries. The experimental transfer
pilots retain the explicit opt-ins and limits documented in [SETUP.md](SETUP.md).

Tests are under `src/test`. Packaged configuration is under
`src/main/resources`, and client screens are under `src/client`. The crew chart
carries only known destinations, routes and the live passage projection. The
editor sends the full authored graph to authorized organizers. A review holds
only a configuration revision, manifest and snapshot fingerprints until the
server verifies them and prepares the durable transfer.

Journey stores each attached Core site's ID and revision with the hull origin at
registration. The transfer journal supplies the hull's latest completed position.
Supply lookups, captured engine patterns and death respawns use that position.
Core keeps ownership of role assignments and per-player respawn preferences.
