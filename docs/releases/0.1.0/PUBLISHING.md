# Journey 0.1.0 Modrinth project and version

Create a **Mod** project named **Chronicle Journey**, using the same actual owner/team as the existing Chronicle projects. The proposed slug is **chronicle-journey**; the public API returned no project under that slug during preparation on 19 December 2026. Availability can change until the project is created.

## Project fields

- Title: **Chronicle Journey**.
- Short description: **A persistent ship expedition for Chronicle: travel prepared worlds with your crew, physical supplies, discoveries, storms and pirate encounters.**
- Full description: paste [MODRINTH_PAGE.md](MODRINTH_PAGE.md).
- Primary category: **Adventure**. Additional categories: **Game Mechanics**, **Social**.
- Environment: **Client and server** (`client_and_server`).
- License: **MIT**, with the original project `LICENSE` and `NOTICE` retained.
- Source: https://github.com/Blunthorn-Modding/Chronicles-Journey
- Issues: https://github.com/Blunthorn-Modding/Chronicles-Journey/issues
- Wiki/documentation: https://github.com/Blunthorn-Modding/Chronicles-Journey/blob/main/docs/SETUP.md
- Intended visibility: **Public**, subject to Modrinth's review process. Project creation/submission is not approval.

Do not invent a Discord, donation address or owner account. Reuse an approved icon/gallery only if available; the prepared text does not claim that branding or screenshots have been uploaded.

## First version

- Version number: **0.1.0**; title: **Chronicle Journey 0.1.0**; channel: **Beta**.
- Minecraft: **1.21.10**. Loader: **Fabric**. Java: **21+**. Fabric Loader: **0.19.5+**.
- Primary file: `chronicle_journey-0.1.0.jar`.
- Changelog: paste [CHANGELOG.md](CHANGELOG.md).
- Required dependencies: **Chronicle Core 0.4.0** (`chronicles`, `1IxL1QzA`) and **Fabric API** (`P7dR8mSH`; tested **0.138.4+1.21.10**). Upload Core first and select its exact new version ID.
- Optional world-provider dependency: **Multiworld 1.13.1** (`18yokD8a`), with **iCommon API 107** (`XFU1r2i5`) when using the documented prepared-world setup. Follow the provider's side/dependency requirements. Journey itself can start without this external provider; do not mark it universally mandatory.
- Optional: Simple Voice Chat for proximity roleplay.

The workspace package `releases/modrinth-2026-12-19/` contains the final jar, page copy, upload settings, license/notice and SHA-256/SHA-512 checksums. No finished archipelago, launcher pack or third-party mod jars are included. Back up managed dimensions and the campaign save/configuration together before upgrading an existing expedition.

After creating the project and uploading the version, record the assigned project ID, version ID, URLs and moderation status, then verify the hosted jar hash against the package. None of those publication actions is performed by preparing these files.
