# Journey

Journey is a Chronicle companion for players travelling together through contained, session-based campaign worlds, carrying a shared vessel, supplies, and campaign state between destinations.

- Minecraft 1.21.10, Fabric Loader 0.19.5, Fabric API 0.138.4+1.21.10, Java 21.
- Version `0.1.0-dev.1`; local migration prerelease, not a published release.
- Source: `src/main` (common/server), `src/client` (client-only), tests under `src/test`.
- Build: `./gradlew build` or Windows `./gradlew.bat build`.
- Optional helper: `.\dev.ps1 -Task build -Offline`.

Fresh checkout: clone [Chronicle Core](https://github.com/Blunthorn-Modding/Chronicles) beside this repository, run `cd ../Chronicle; .\gradlew.bat publishMavenJavaPublicationToWorkspaceRepository`, then return here and run `.\gradlew.bat build`. For a hosted artifact, configure `-Pchronicle_maven_url`; no hosted artifact is assumed.

Requires separately installed Core `io.github.chronicle:chronicle_core:0.3.4-split.1`; Core is not bundled. Upgrades require explicit compatibility verification. Start with [`docs/SETUP.md`](docs/SETUP.md), [`docs/README.md`](docs/README.md), and [`docs/MIGRATION.md`](docs/MIGRATION.md).

[Chronicle Core](https://github.com/Blunthorn-Modding/Chronicles) · [The Last Council](https://github.com/Blunthorn-Modding/Chronicles-The-Last-Council) · [The Quiet Below](https://github.com/Blunthorn-Modding/Chronicles-The-Quite-Below)

[Contribution workflow](CONTRIBUTING.md): use pull requests into `main` and delete merged branches.
