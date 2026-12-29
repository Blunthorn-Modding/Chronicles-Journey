# Journey 0.1.3 upload preparation

Fabric; client and server; Java 21+, Fabric Loader 0.19.5+, matching Fabric API, and **Chronicle Core 0.4.3** are required. Install the same Minecraft target on server and clients.

Prepare separate Minecraft 1.21.1 and 1.21.10 uploads, both with version number **0.1.3**, on the existing Modrinth project. Use the existing Beta channel. Attach the matching `*-sources.jar` only as a sources attachment. Runtime primary files:

- `chronicle_journey-mc1.21.1-0.1.3.jar`
- `chronicle_journey-mc1.21.10-0.1.3.jar`

Use the target's complete changelog and select the matching already-published Core 0.4.3 version as a required dependency. Fabric API is required; Simple Voice Chat remains optional. Existing release packages remain preserved.

Journey is prepared for **manual Modrinth upload**. Do not publish its GitHub Release or invoke a publish-enabled workflow as part of this release. Aircraft/cushion integration is only in the Minecraft 1.21.1 build; the optional providers are not bundled. Prepared cross-world installations retain Multiworld and iCommon.
