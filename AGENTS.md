# Contribution rules

- Keep shared common/server code in `src/main`, client code in `src/client` and tests in `src/test`. Minecraft API overrides belong under `versions/<minecraft>/src` with identical source-set paths.
- Use Java 21 and the pinned Minecraft/Fabric versions.
- Run `./gradlew build` (Windows: `./gradlew.bat build`) before handoff.
- Keep the exact Core `0.4.1` pin unless an upgrade is explicitly approved and compatibility is verified.
- Never commit secrets, worlds, runtime logs, generated builds, or caches. Do not deploy, alter EULA/authentication, or publish remotely without authorization.
- Preserve briefs, source docs, and migration provenance; historical docs may retain old monorepo paths.
- Merge changes into `main` through GitHub pull requests; do not push or merge directly to `main`. After a PR merges, delete its source branch and prune stale local remote-tracking refs. Preserve branches with unmerged work.

- One root `mod_version` applies to every Minecraft target. Build both supported targets with `gradlew build`; use `gradlew :1.21.1:build` or `:1.21.10:build` for a focused check. Keep Core Maven dependencies qualified by Minecraft version.
