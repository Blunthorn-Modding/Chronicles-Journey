# Journey

Journey is a Chronicle companion for expeditions through prepared, persistent worlds. The crew travels with an editable ship and physical supplies. Travel and play sessions are independent.

- Minecraft 1.21.10, Fabric Loader 0.19.5, Fabric API 0.138.4+1.21.10, Java 21.
- Development version `0.1.1-dev.1` with Core `0.4.1-dev.4`; the previous prepared public beta is `0.1.0` on Core 0.4.0.
- Source: `src/main` (common/server), `src/client` (client-only), tests under `src/test`.
- Build: `./gradlew build` or Windows `./gradlew.bat build`.
- Optional helper: `.\dev.ps1 -Task build -Offline`.

For a fresh checkout, place the [Chronicle Core repository](https://github.com/Blunthorn-Modding/Chronicles) beside Journey. Use Core `0.4.1-dev.4`. In Core, run `.\gradlew.bat publishMavenJavaPublicationToWorkspaceRepository`, then return here and run `.\gradlew.bat build`. Set `ORG_GRADLE_PROJECT_chronicle_maven_url` to the same Maven repository URI in both builds when staging a separate review build. The review pack includes the matching Core build.

Requires a separately installed Core `io.github.chronicle:chronicle_core:0.4.1-dev.4`. Upgrades require explicit compatibility verification. Start with the [setup guide](docs/SETUP.md), [documentation index](docs/README.md), and [migration history](docs/MIGRATION.md).

Journey registers ordinary respawn as its initial death policy. Organizers can configure conditional death rules in Chronicle's Death page. Existing ship and role respawn destinations remain available; vanilla hardcore worlds retain their permanent-death behavior.

[Chronicle Core](https://github.com/Blunthorn-Modding/Chronicles) · [The Last Council](https://github.com/Blunthorn-Modding/Chronicles-The-Last-Council) · [The Quiet Below](https://github.com/Blunthorn-Modding/Chronicles-The-Quite-Below)

[Contribution workflow](CONTRIBUTING.md): use pull requests into `main` and delete merged branches.

[Release changelog](docs/releases/0.1.0/CHANGELOG.md) and [Modrinth upload guide](docs/releases/0.1.0/PUBLISHING.md).
