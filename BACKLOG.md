# Backlog

Things planned or postponed. Nothing here is urgent. Released: v0.4.0 (tested in-game).

## Small fixes (from the 0.4.0 review)
- [ ] Window: a second click on "+" before the server answers is applied twice — ignore clicks until the reply arrives.
- [ ] Rate limit for `settings_request` (the "Why" window request already has one).
- [ ] Clean up `LAST_REQUEST` entries when a player leaves.
- [x] Changelogs in the repository: `changelog/<version>.md` (from 0.3.0).

- [x] `OurRequests.restore`: a saved entry with `count` 0 came back as an active order (empty check ran before `setCount`). Fixed, covered by `OurRequestsTest.restoreIgnoresZeroCount`.

## Quality
- [x] Unit tests: Config, SettingsNetwork bounds, OurRequests (NBT, cleanup) — 41 tests (`gradlew test`).
- [ ] Make the rest testable by extracting pure functions: `onCooldown`, `missingCount`, builder queue order (`AheadRequester`); `isTimedOut(now, created, timeout)` (`OurRequests.cancelTimedOut`); `clampNumber(key, value)` (`SettingsNetwork.onSet`); `/craftersahead config` bounds as constants in `Config`.
- [ ] GameTest on a headless server — first check whether a MineColonies colony can be set up there at all.
- [ ] `BenchTracker` (benchmark, off by default since 0.4.0) — move out of the release jar.
- [ ] Decide: can the mod work as server-only (clients without it)?

## Process
- [x] GitHub Action `release.yml`: a `v*` tag uploads the jar to CurseForge and creates a GitHub release (needs `changelog/<version>.md`).

## Later
- [ ] Version 1.0.
- [ ] Ports to other Minecraft / MineColonies versions.
