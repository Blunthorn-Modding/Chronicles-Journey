# Contribution rules

- Keep common/server code in `src/main`, client-only code in `src/client`, and tests in test source sets.
- Use Java 21 and the pinned Minecraft/Fabric versions.
- Run `./gradlew build` (Windows: `./gradlew.bat build`) before handoff.
- Keep Core at `0.4.1-dev.4` for the shared death-rule work unless an upgrade is explicitly approved and compatibility is verified.
- Never commit secrets, worlds, runtime logs, generated builds, or caches. Do not deploy, alter EULA/authentication, or publish remotely without authorization.
- Preserve briefs, source docs, and migration provenance; historical docs may retain old monorepo paths.
- Merge changes into `main` through GitHub pull requests; do not push or merge directly to `main`. After a PR merges, delete its source branch and prune stale local remote-tracking refs. Preserve branches with unmerged work.
