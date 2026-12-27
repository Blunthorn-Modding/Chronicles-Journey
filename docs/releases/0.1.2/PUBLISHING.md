# Chronicle Journey 0.1.2 upload preparation

This repository also supports [independent automated publishing](../../AUTOMATED_RELEASES.md). Use [the release-note guidelines](../../RELEASE_NOTES.md) for the public version changelog.

Use the existing project associated with https://github.com/Blunthorn-Modding/Chronicles-Journey. Preserve its project identity and license; do not create a duplicate project.

- Channel: **Beta**; loader: **Fabric**; environment: **Client and server**.
- Mod version: **0.1.2** on both Minecraft targets. Prepare a separate upload per target with the matching Minecraft-qualified jar.
- Java 21+, Fabric Loader 0.19.5+, and Fabric API are required. Tested API: 0.116.19+1.21.1 for Minecraft 1.21.1; 0.138.4+1.21.10 for Minecraft 1.21.10.
- Minecraft 1.21.1 primary file: `chronicle_journey-mc1.21.1-0.1.2.jar`.
- Minecraft 1.21.10 primary file: `chronicle_journey-mc1.21.10-0.1.2.jar`.
- Paste [CHANGELOG.md](CHANGELOG.md) for the corresponding upload. Sources jars are optional source attachments, never the primary runtime jar.
- Require **Chronicle Core 0.4.2**, matching the Minecraft target. Upload Core first and select its actual hosted version ID; do not invent that ID.

Simple Voice Chat remains optional; choose a build compatible with the selected Minecraft target. Keep LICENSE and NOTICE, Quiet Below's sound credits, and Core's nested-library license notices. Journey prepared-world installations retain their existing Multiworld/iCommon requirements.

The parent workspace's `releases/map-setup-2026-12-26/` contains per-target upload settings, final jars, sources, licenses, manifest and checksums. The settings are a manual upload worksheet, not an API upload request. Verify hosted hashes after any future publication and retain its actual version URL. No third-party mod jars or maps belong in these attachments. Existing release packages remain preserved.
