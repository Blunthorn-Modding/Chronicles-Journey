# Journey

Journey is a Chronicle companion for expeditions through prepared, persistent worlds. The crew travels with an editable ship and physical supplies. Travel and play sessions are independent.

- Minecraft 1.21.1 and 1.21.10, Fabric Loader 0.19.5, Java 21. Fabric API is pinned separately for each target.
- Version: `0.1.3` with Core `0.4.3`.
- Source: `src/main` (common/server), `src/client` (client-only), tests under `src/test`.
- Build: `./gradlew build` or Windows `./gradlew.bat build`.
- Optional helper: `.\dev.ps1 -Task build -Offline`.

For a fresh checkout, place the [Chronicle Core repository](https://github.com/Blunthorn-Modding/Chronicles) beside Journey. Use Core `0.4.3`. In Core, run `.\gradlew.bat publishMavenJavaPublicationToWorkspaceRepository`, then return here and run `.\gradlew.bat build`. Set `ORG_GRADLE_PROJECT_chronicle_maven_url` to the same Maven repository URI in both builds when staging a separate review build. The review pack includes the matching Core build.

Requires a separately installed Core `io.github.chronicle:chronicle_core-mc<minecraft>:0.4.3`. Upgrades require explicit compatibility verification. Start with the [setup guide](docs/SETUP.md), [documentation index](docs/README.md), and [migration history](docs/MIGRATION.md).

Journey registers ordinary respawn as its initial death policy. Organizers can configure conditional death rules in Chronicle's Death page. Existing ship and role respawn destinations remain available; vanilla hardcore worlds retain their permanent-death behavior.

[Chronicle Core](https://github.com/Blunthorn-Modding/Chronicles) · [The Last Council](https://github.com/Blunthorn-Modding/Chronicles-The-Last-Council) · [The Quiet Below](https://github.com/Blunthorn-Modding/Chronicles-The-Quite-Below)

[Automated releases](docs/AUTOMATED_RELEASES.md): publish this mod independently for both Minecraft targets. [Release-note guidelines](docs/RELEASE_NOTES.md).

[Contribution workflow](CONTRIBUTING.md): use pull requests into `main` and delete merged branches.

[Release changelog](docs/releases/0.1.3/CHANGELOG.md) and [Modrinth upload guide](docs/releases/0.1.3/PUBLISHING.md).

## Multi-version development

Both Minecraft targets live in this repository. `src/` holds shared source and the 1.21.10 baseline. `versions/1.21.1/src/` overrides only files that require older Minecraft/Fabric APIs; `versions/<minecraft>/gradle.properties` pins target dependencies. `gradle/minecraft.gradle` configures both Loom subprojects. Mod versions are declared once in root `gradle.properties` and stay the same between Minecraft releases.

- `./gradlew build`: build and test both targets.
- `./gradlew :1.21.1:build`: build and test Minecraft 1.21.1.
- `./gradlew :1.21.10:build`: build and test Minecraft 1.21.10.
- `./gradlew buildAndCollect`: collect Minecraft-qualified release and source jars in `build/libs`.
- Core only: `./gradlew publishMavenJavaPublicationToWorkspaceRepository` stages both matching Maven artifacts; `:1.21.1:publishMavenJavaPublicationToWorkspaceRepository` stages one.

Companions resolve `io.github.chronicle:chronicle_core-mc<minecraft>:0.4.3` from the staged repository. Install matching Minecraft targets for Core and every companion. Existing 1.21.10 release jars and their staged artifact remain available.

Use a fresh 1.21.1 world or a verified 1.21.1 backup. Minecraft 1.21.10 worlds are not a supported downgrade path. See [multi-version architecture](docs/MULTIVERSION.md).

[Minecraft 1.21.1 release notes](docs/releases/0.1.3/mc-1.21.1/CHANGELOG.md) and [upload settings](docs/releases/0.1.3/mc-1.21.1/PUBLISHING.md).
