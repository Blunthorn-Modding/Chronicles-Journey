# Chronicle Journey 0.1.2

Map setup and compatibility patch - 26 December 2026. Fabric for Minecraft 1.21.1 and 1.21.10; one mod version across both targets.

- Require the separately installed Chronicle Core 0.4.2 on clients and servers.
- Compatibility update for Core's shared setup extension points and management menu v14; pirate-template and Departure editor workflows remain unchanged.

Use the matching Minecraft target and the same Core 0.4.2 build on clients and servers. All companion releases in this set pin Core exactly. Back up the stopped world and configuration before upgrading. No persisted schema migration or automatic reset is introduced. Already-stale indexed source geometry is diagnosed and preserved; recover it from a verified setup backup. Do not downgrade a Minecraft 1.21.10 world to 1.21.1.

Verification: both-target Java builds and 72 native organizer/compatibility checks cover the tested gameplay candidate. Release verification compares every compiled class against that candidate and checks the final version/pin metadata and dedicated-server startup. See the parent workspace's `reports/map-setup-release-2026-12-26/` for the final receipts. Fourteen existing Windows symlink tests across the release set are skipped. Full production-map, group, balance and live voice acceptance remains outside this automated patch review.

This is prepared release material; Modrinth publication is a separate action.
