# Minecraft targets

The supported Fabric targets are `1.21.1` and `1.21.10`, using Java 21. One root mod version applies to both. This uses ordinary Loom/Gradle subprojects with the `versions/<minecraft>` layout seen in [ReplayMod](https://github.com/ReplayMod/ReplayMod/blob/stable/settings.gradle.kts) and the [Stonecutter Fabric template](https://github.com/stonecutter-versioning/stonecutter-template-fabric). No source preprocessing plugin is required.

```text
src/main/                     shared common/server source and resources
src/client/                   shared client source
src/test/                     shared regression tests
versions/1.21.1/
  gradle.properties           Minecraft, Yarn and Fabric API pins
  src/main/                   older API replacements and additions
  src/client/                 older input/rendering/HUD implementations
  src/test/                   target-specific regression tests
versions/1.21.10/
  gradle.properties           Minecraft, Yarn and Fabric API pins
gradle/minecraft.gradle       shared Loom build
```

A file under a version's source set replaces the shared file at the identical relative path. Additional version-only files are included. Shared files without replacements compile in both targets. Java and resources use the same rule; duplicate paths are excluded before compilation/packaging. Keep domain logic and assets shared wherever their API contracts permit it. Changes to a shared file with an override require reviewing the corresponding override.

Each target has isolated `build/`, Loom configurations, run directories and test results. A root `build` checks both; `buildAndCollect` collects both versions' qualified jars. Mod metadata names only the target Minecraft release. Each companion retains the exact Core mod version pin, while its compile dependency uses `chronicle_core-mc<minecraft>` so two Core 0.4.1 artifacts cannot overwrite one another.

Stage Core before building companions. `-Pchronicle_maven_url=<URI>` overrides the shared staging location. No sibling Core source is included or bundled. Run `python scripts/verify_source_tracking.py` to check both shared and version-specific sources before publishing, and `python scripts/verify_multiversion.py` to verify both jars' metadata, mixins, dependency separation and legacy item models. Release artifacts and metadata must be checked for each target independently.

This change adds a Minecraft target, not a second mod loader. Compatibility with Create or other mods requires matching Fabric releases and explicit integration checks. Do not open a 1.21.10 world in 1.21.1; use a separate world or an appropriate backup.
