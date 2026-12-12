# Journey

Journey is a Chronicle companion for expeditions through prepared, persistent worlds. The crew travels with an editable ship and physical supplies. Travel and play sessions are independent.

- Minecraft 1.21.10, Fabric Loader 0.19.5, Fabric API 0.138.4+1.21.10, Java 21.
- Version `0.1.0-dev.28`, a local development build.
- Source: `src/main` (common/server), `src/client` (client-only), tests under `src/test`.
- Build: `./gradlew build` or Windows `./gradlew.bat build`.
- Optional helper: `.\dev.ps1 -Task build -Offline`.

For a fresh checkout, place the [Chronicle Core repository](https://github.com/Blunthorn-Modding/Chronicles) beside Journey. Use the Core checkout at version `0.4.0`, run `cd ../Chronicle; .\gradlew.bat publishMavenJavaPublicationToWorkspaceRepository`, then return here and run `.\gradlew.bat build`. Use `-Pchronicle_maven_url` if you stage Core in a different Maven repository.

Requires a separately installed Core `io.github.chronicle:chronicle_core:0.4.0`. Upgrades require explicit compatibility verification. Start with the [setup guide](docs/SETUP.md), [documentation index](docs/README.md), and [migration history](docs/MIGRATION.md).

[Chronicle Core](https://github.com/Blunthorn-Modding/Chronicles) · [The Last Council](https://github.com/Blunthorn-Modding/Chronicles-The-Last-Council) · [The Quiet Below](https://github.com/Blunthorn-Modding/Chronicles-The-Quite-Below)

[Contribution workflow](CONTRIBUTING.md): use pull requests into `main` and delete merged branches.
