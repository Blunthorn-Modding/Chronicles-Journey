# Verification

## 0.1.2 map setup release preparation - 26 December 2026

The matching set is Core/Council 0.4.2, Quiet Below 0.2.2 and Journey 0.1.2 with exact Core 0.4.2 pins. The gameplay candidate passed 2,453 Java tests across both targets (14 existing Windows symlink skips) and 72 native checks. These include the ordinary organizer setup/recovery/Heart/restart paths, inactive companion behavior, Council voting/lecterns, Journey template/Departure cancellation, and a combined mechanics profile. Final release build, class comparison, metadata and startup receipts are in `reports/map-setup-release-2026-12-26/` in the parent workspace. This record does not claim production-world or full multiplayer campaign acceptance. Publishing/deployment is separate from source merge.


## Historical 23 December multi-version verification

The multi-version build now checks both Fabric targets with one shared mod version. See [the layout and commands](MULTIVERSION.md). The 1.21.10 gameplay classes remain byte-identical to the 22 December release. The 1.21.1 port passed its ordinary Java suite, native synthetic character-card UI, all mixin-target class loads and combined online-mode server startup with each campaign selected. The optional FancyMenu/SpiffyHUD stack also initialized in the native client.

The 1.21.1 release record is `reports/mc-1.21.1-2026-12-23/REVIEW.md` in the parent workspace. This verification does not replace full multiplayer campaign, production-map, cross-world travel or live voice acceptance on 1.21.1. Existing detailed gameplay evidence below applies to its recorded Minecraft version.


## 0.1.1 release preparation — 22 December 2026

- Full Java 21 offline build passed with **66 tests passed and 0 existing skips**, no failures or errors. Production artifact metadata declares the final version and exact matching Core dependency where applicable.
- The final release JAR matches the gameplay-reviewed artifact byte for byte except for release metadata. The combined online-mode dedicated-server tests passed for all three selected scenarios and Core alone. Each scenario initialized its own registered death defaults.
- Native gameplay verified ordinary respawn at a ship bunk, disabled ship-respawn fallback, permanent exclusion overriding the bunk, and vanilla Hardcore.
- Across the four mods, 1,213 Java tests passed with 7 existing skips. The companion death review passed 44 checks. Campaign-scale map, balance and group/voice acceptance remain pending.

Workspace evidence: `reports/modrinth-2026-12-22/`, `reports/death-rules-2026-12-22/`, and `reports/death-companion-review-2026-12-22/`. Use the matching version's Modrinth upload guide for the final release package.

## Current 0.1.0 release preparation - 19 December 2026

- Full Java 21 offline build passed: **66 tests passed, 0 existing skips**, no failures or errors. Common/client compilation and the remapped production jar passed. Companion builds use their checked-in exact Core 0.4.0 pins, without version overrides.
- The final Core/Council/Quiet Below/Journey jars started together on isolated online-mode dedicated servers with each of the three scenarios selected. Each saved and stopped cleanly, with the expected world identity and no unexpected errors or authentication-service failures.
- Source tracking, documentation-link and diff checks passed. Prepared release artifacts preserve license/notice files and have SHA-256/SHA-512 checksums. The Modrinth package is manual upload preparation, not a publication receipt.

The latest ordinary suites cover 1,200 passing tests with seven existing skips across all four mods. Earlier explicit ecology scale checks were not repeated for this UI/metadata release. Full native campaign gameplay, production-map balance and live group/voice acceptance remain outstanding. Back up saves/configuration before upgrades; Journey backups include all managed dimensions.

Reproduce the normal build with `powershell -NoProfile -ExecutionPolicy Bypass -File ./dev.ps1 -Task build -Offline` after staging Core. Core staging uses `./dev.ps1 -Task publish -Offline`. Workspace evidence is in `../reports/core-040-modrinth-2026-12-19/`: exact expanded Gradle commands and jar hashes in `builds.json`, final server commands/logs in `runtime.json`, native render evidence in `native-latest.json`, and documentation-link results in `links-after.json`. Historical checks below remain dated records rather than claims about this release.

## Historical repository split verification - 5 December 2026

This verifies the repository/build split, not a new gameplay release.

- Java tests: 11 passed, 0 existing skips, no failures or errors.
- Independent Git directory and expected GitHub origin verified.
- Required README, contributor instructions, license, ignore rules and checksum-pinned Gradle wrapper present.
- Staged diff whitespace checks passed. The wrapper has executable mode for Unix checkouts.
- All 16 original module source files preserved; only Fabric version/dependency/contact metadata was adapted.
- Production artifact SHA-256: `4feafde3fea8d33ed6628d7d5668f2edaf913a73bc0b694c28efa08f7370c5e4`.
- `powershell -NoProfile -ExecutionPolicy Bypass -File ./dev.ps1 -Task build -Offline` passed, including client compilation where present.
- Production Fabric loader tests passed: exact Core `0.3.4-split.1` starts; missing Core and fixture-only `0.3.4-split.2` are rejected.
- Core classes and its mod jar are not bundled in the companion.

No installed worlds, player data or released artifacts were upgraded. Server
startup/loader checks do not establish client rendering, audio or gameplay
acceptance. The historical native harnesses, full acoustic suite and explicit
large ecology benchmarks were not rerun. First-time dependency downloads on
a clean machine were not tested; the migration used the existing cache.

Workspace evidence is in `../reports/split-verification.json`,
`../reports/split-runtime.json` and the matching build/runtime logs. These are
local evidence, not required source dependencies. Original history is retained
in the verified archive bundle described in MIGRATION.md.
