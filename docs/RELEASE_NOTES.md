# Version release notes

Write for the player, server owner or map organizer deciding whether to update. The published Modrinth notes are the style reference: describe what this version changed and its practical effect.

- Use a short sentence or a few bullets for a small patch. A backport can be one sentence; a dependency-only update can be one bullet naming the new requirement.
- Group a larger release by the affected feature, such as Map preparation, Recovery or Death and respawn.
- Say what can now be done, what was fixed, or what behavior changed. Name an editor page, command or required action when it helps the reader use the change.
- Mention a new Core requirement, client/server update requirement, migration or Minecraft-specific difference when it affects installation or existing maps.
- Keep unrelated features, general installation instructions and old changes out of this version's notes. Do not pad a compatibility-only release with gameplay claims.
- Keep AI/agent/development statements, work packages, PR numbers, source commits, test counts, build results and verification reports out of the published changelog. Put that evidence in `docs/VERIFICATION.md` or internal release records.
- Gameplay AI changes are ordinary features and may be described. The distinction is relevance to the user, not a ban on the word AI.

Write the complete public text in `docs/releases/<mod_version>/CHANGELOG.md`. The workflow uses that committed file for both Minecraft targets; platform/version metadata is supplied separately. If the targets have materially different changes, set the changelog pattern to `docs/releases/{version}/mc-{minecraft}/CHANGELOG.md` in `.github/modrinth-release.json` and write the complete public text in each target file. A backport can then stay a short backport note. Do not publish a relative-link wrapper as the whole note.

Before publishing, check that every bullet is a change in this version, that requirements match `gradle.properties`, and that a person installing the mod can understand it without the development conversation. Owner edits already made to a published Modrinth changelog are retained on workflow retries.

Examples:

> - Region subtype commands can update one purpose while retaining the Region's other capabilities.
> - Update the required Chronicle Core version to **0.4.2** on the server and clients.

Do not add a verification footer to these examples. The release workflow records its own internal test and upload receipts separately.
