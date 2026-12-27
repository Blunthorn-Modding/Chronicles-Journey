# Automated Modrinth releases

Each repository releases independently. Publishing a Quiet Below version does not publish Core, Council or Journey, and does not change any of their versions. The same mod version has separate jars and Modrinth versions for Minecraft 1.21.1 and 1.21.10.

## One-time setup

In this repository's Settings -> Secrets and variables -> Actions, add a repository secret named `MODRINTH_TOKEN`. Use a Modrinth personal access token belonging to an account allowed to upload versions to this project, with version-creation and project/version-read permissions. Do not put it in a workflow, file, issue or chat message. An organization secret restricted to the intended repositories also works.

Project identity is in `.github/modrinth-release.json`. Core, Council and Quiet Below use their existing project IDs. Journey uses its existing slug so an owner token can resolve the private project; publication waits for the project to be ready after moderation. A repository variable `MODRINTH_PROJECT_ID` can override Journey's identifier if needed. No workflow creates projects, changes moderation status or visibility, or publishes another repository.

The shared workflow and upload helper live in Core. Companion callers pin the automation to an immutable commit. This automation reference is independent of the Core binary version required by the mod; changing shared workflow code does not require a Core mod release. Official GitHub/Gradle actions are also pinned to reviewed commits. Gradle uses its checked-in distribution checksum and basic GitHub cache; no build scans or dependency submissions are enabled.

## Prepare a version

1. Change this mod's `mod_version` in `gradle.properties` only when this mod needs a new release. Keep its exact Core dependency unchanged for an ordinary companion update.
2. Write `docs/releases/<version>/CHANGELOG.md` using [the release-note guidelines](RELEASE_NOTES.md). This is the complete public text; test evidence belongs in VERIFICATION, not the changelog. For different target notes, the configured path also supports `{minecraft}` as described in the guidelines.
3. If intentionally upgrading Core, verify compatibility, update both `core_version` and `core_dependency`, and set `core_source_ref` to the immutable source commit of that exact Core version. A companion workflow stages that pinned source into a temporary Maven repository only to compile/test the dependency. It does not release Core. Gradle configures both Minecraft subprojects, so both pinned Core artifacts are staged even when a matrix job builds only one companion target. Core itself has no Core source dependency.
4. Merge through the normal PR route. PR workflows build and test both targets without receiving publication credentials.

A companion's exact Core version must already be published on Modrinth for the corresponding Minecraft target before the companion can publish. Missing or ambiguous Core versions stop that companion release with a clear message; there is no fallback to latest, no automatic Core upload and no dependency-range relaxation. An independent Core release also leaves every companion's existing pin alone. Installing a different Core version with companions remains an explicit compatibility decision.

## Build-only dry run

Actions -> **Release to Modrinth** -> **Run workflow**. Choose a source ref and keep **publish** false (the default). Both targets build/test and produce workflow artifacts containing runtime/source jars, hashes, the public changelog, test counts and publication plans. This needs no Modrinth token and works while Journey is private/pending. Modrinth access and dependency availability are checked only for an actual publication.

## Publish

Create a tag named `v<mod_version>` on a reviewed commit in main history, then publish that repository's GitHub Release. A GitHub pre-release maps to Modrinth Beta; a normal GitHub release maps to Modrinth Release. Alternatively, run the workflow manually against that tag, select an explicit Alpha/Beta/Release channel and set publish true. Merging source does not publish anything by itself.

Both Minecraft builds must pass before any upload. The publisher preflights both plans, project readiness, existing versions and exact Core version IDs before posting either target. It attaches the runtime jar as primary and the sources as a sources-jar attachment, uses the committed notes, declares Fabric API and optional Simple Voice Chat, and adds the precise already-published Core dependency for a companion.

The publish job alone receives the Modrinth secret. GitHub's token is read-only. Jars and receipts are workflow artifacts; the job summary links the actual Modrinth versions and verifies the API's stored file hashes. Creating a GitHub Release is the trigger; these workflows do not create tags, source merges or additional releases for you.

## Retries and recovery

GitHub build artifacts are retained for 30 days; publication receipts for 90 days. Prefer **Re-run failed jobs** after a transient upload failure so the successful build artifacts are reused. Existing uploads are reused only if target, release channel, dependencies and runtime/source hashes match. Different artifacts for an existing version fail instead of being overwritten or deleted. Names and notes already edited by the owner on Modrinth are left alone.

Archives use stable timestamps/order. Changed source or toolchain bytes can still produce a hash conflict: publish changed artifacts under a new mod version. An interrupted upload is reconciled by reading versions; it is not blindly posted twice. A partial two-target publication can be completed by retrying, reusing the matching target already uploaded. There is no automatic rollback/deletion of a public version.

Missing tokens, account permissions, pending moderation, unresolved Core dependencies and conflicting versions are actionable failures. Resolve the specific prerequisite and retry this repository only. Setup/dry-run validation does not upload the currently prepared releases. Existing worlds, servers, launcher packs and previous release packages are untouched.

## Integration contract

The helper uses Modrinth API v2 (`https://api.modrinth.com/v2`), owner PAT authentication in the Authorization header, GET project/version reads and POST /version multipart uploads. No authenticated redirects are followed. Reads use bounded retries and respect a bounded Retry-After on HTTP 429; publishing stops on rate limits or uncertain unreconciled writes. API responses/hashes and source IDs are recorded without credentials. Official reference: https://docs.modrinth.com/api/operations/createversion/ .

Tests use standard-library fakes, temporary jar fixtures and failure cases; no real publication is performed by tests. Shared helper tests: `python -m unittest discover -s scripts/release/tests -v` in Core. Live builds happen on the selected source commit with Java 21 and the wrapper-pinned Gradle. Upgrading automation/action pins is a reviewed source change, not an automatic updater.
