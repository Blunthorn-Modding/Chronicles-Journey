# Journey architecture

This repository builds `chronicle_journey`. Common source lives under
`src/main/java/io/github/chronicle/journey/`.

| Source | Responsibility |
| --- | --- |
| `Journey.java`, `JourneyConfig.java` | Scenario registration and prepared routes/destinations |
| `VesselRegistration.java` | Authored vessel and supply store offsets, resolved against the last committed arrival |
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
`src/main/resources`. The [navigation table mockup](review/navigation-table.html)
uses sample data for review before the native client screen is implemented.
