# Chronicle Journey 0.1.1: Minecraft 1.21.1 upload

Use the existing project and ownership recorded in [UPLOAD_SETTINGS.json](UPLOAD_SETTINGS.json). Journey's proposed public slug returned 404 during preparation; reuse an existing private/pending project if one exists.

- Mod version: **0.1.1**, unchanged from the 1.21.10 line.
- Version title: **Chronicle Journey 0.1.1 ? Minecraft 1.21.1**.
- Release channel: **Beta**; loader: **Fabric**; Minecraft: **1.21.1**; environment: **Client and server**.
- Primary jar: `chronicle_journey-mc1.21.1-0.1.1.jar`; changelog: [CHANGELOG.md](CHANGELOG.md).
- Java **21+**, Fabric Loader **0.19.5+**, Fabric API **0.116.19+1.21.1**.
- Companions require the separate Core **0.4.1** jar for **Minecraft 1.21.1**. Upload Core first and select its actual newly assigned version ID for each companion. Do not select Core's existing 1.21.10 version or use a version-number-only URL to disambiguate it.
- Keep license/notice and Quiet Below sound attribution. No third-party mod jars or worlds belong in the release attachments.

The workspace handoff is `releases/mc-1.21.1-2026-12-23/`, with checksums, source commits and verification evidence. These files prepare a manual upload; they are not a publication receipt. Do not replace existing 1.21.10 releases or mark a single jar compatible with both game versions.
