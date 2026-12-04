# Backlog

Things planned or postponed. Nothing here is urgent. Released: v0.4.0 (tested in-game).

## Small fixes (from the 0.4.0 review)
- [ ] Window: a second click on "+" before the server answers is applied twice — ignore clicks until the reply arrives.
- [ ] Rate limit for `settings_request` (the "Why" window request already has one).
- [ ] Clean up `LAST_REQUEST` entries when a player leaves.
- [x] Changelogs in the repository: `changelog/<version>.md` (from 0.3.0).
- [x] (02.12, fixed 04.12: `OurRequests.cancelOrphans` each check) Builder without a work order: the tick only looks at builders with a work order, so their tracked requests get no `cleanup` and no timeout. If one of our requests survives a cancelled build, it hangs forever. Fix: each check, also go over every builder in `OUR_REQUESTS` without a work order and cancel our open requests for it (and drop closed ones from tracking). Found while checking "requests stay on the clipboard after cancelling a build": in the test (createcoloniesT, trace on) MineColonies did cancel our request; the campfire and roof left on the clipboard were not ours. Our requests are async, so the clipboard hides them by default.

- [x] `OurRequests.restore`: a saved entry with `count` 0 came back as an active order (empty check ran before `setCount`). Fixed, covered by `OurRequestsTest.restoreIgnoresZeroCount`.

## Ideas from playing (30.11)
- [x] (0.5.0, tested in-game 01.12) Pre-delivery: couriers bring the builder's resources from the warehouse ahead of time (before he asks), to cut idle time — but only if the builder's hut has enough free space on its racks. Rule: the mod must never fill the racks — always keep a reserve of free slots (default 2, configurable); deliver only what fits above the reserve.
  - [x] Use MineColonies priorities (done: builders in town hall order; pre-delivery waits while every courier has N+ deliveries; couriers found by job registry entry — Colony Pathing Edition replaces the courier job class): serve builders in the order of the town hall work-order priority; pre-deliveries must not delay urgent courier jobs (courier tasks have a priority — `Delivery`/`IDeliverymanRequestable.getPriority`, summed in `JobDeliveryman`). Check how much of this an addon can control without internals.
- [x] Settings page: shorter labels, explanation tooltip on hover (0.5.0).
- [x] `/craftersahead debug` without on/off shows the status.

- [x] ~~Mark this mod's requests in the clipboard~~ — rejected (01.12): needs reflection into MineColonies' clipboard window, which the official addon rules forbid; our requests are already listed in the "Ordered" tab of this mod's window.
- [ ] (01.12) Idea about the recipe windows of crafters — moved to Colony EMI Bridge's BACKLOG (it is client-side and reuses its "Needed by the colony" list).

## Before releasing 0.5.0
- [ ] Benchmark (01.12, user's request): 5 more runs with 0.5.0 (pre-delivery on) on the same test as `bench/results.csv` (Residence L1, medieval spruce, `/craftersahead bench`), results in a new table `bench/results_0.5.0.csv`, compared with the old "off" and "on" runs.

## Quality
- [x] Unit tests: Config, SettingsNetwork bounds, OurRequests (NBT, cleanup) — 41 tests (`gradlew test`).
- [ ] Make the rest testable by extracting pure functions: `onCooldown`, `missingCount`, builder queue order (`AheadRequester`); `isTimedOut(now, created, timeout)` (`OurRequests.cancelTimedOut`); `clampNumber(key, value)` (`SettingsNetwork.onSet`); `/craftersahead config` bounds as constants in `Config`.
- [ ] GameTest on a headless server — first check whether a MineColonies colony can be set up there at all.
- [ ] `BenchTracker` (benchmark, off by default since 0.4.0) — move out of the release jar.
- [x] (fixed 04.12: `BenchTracker.onServerStopped` resets and turns it off) Bench bug (01.12): bench state is not reset when you leave a world without finishing - the next world inherits samples (bench-v06-on-4 had 5289 samples for 2498 s). Reset on server stop.
- [ ] Decide: can the mod work as server-only (clients without it)?

## Process
- [x] GitHub Action `release.yml`: a `v*` tag uploads the jar to CurseForge and creates a GitHub release (needs `changelog/<version>.md`).

## Later
- [ ] Version 1.0.
- [ ] Ports to other Minecraft / MineColonies versions.
