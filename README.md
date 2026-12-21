# Crafters Ahead

An addon for [MineColonies](https://github.com/ldtteam/minecolonies) (Minecraft 1.20.1, Forge).

> **This is the Minecraft 1.20.1 / Forge version** (branch `1.20.1`, files named `…+1.20.1`). The version for Minecraft 1.21.1 / NeoForge is on the `main` branch.

In MineColonies a builder asks crafters for materials only when he reaches the step that needs them, and then waits. **Crafters Ahead** looks at what each builder's current job will need and, while crafters have nothing else to do, orders those items in advance.

![With mod vs without mod](bench/chart_en_v3.png)

## Test results

Same colony template, same building (Residence level 1, Medieval Spruce style), in-game minutes. 10 runs without the mod, 6 with version 0.5.0 (measured on Minecraft 1.21.1 / NeoForge):

| | Without mod | With mod | Change |
|---|---|---|---|
| Time to build the house | 47.4 (37–59) | 37.1 (34–42) | **−22%** |
| Builder waiting for materials | 27.0 | 17.1 | **−37%** |

That's a small test on one building. Raw data: [`bench/results.csv`](bench/results.csv) and [`bench/results_0.5.0.csv`](bench/results_0.5.0.csv), chart script: [`bench/make_chart_v3.py`](bench/make_chart_v3.py).

## How it works

- Every 30 seconds the mod checks builders with a work order.
- If a crafter in the colony can make an item the builder still needs, the mod creates a normal MineColonies request for it, by default at most 1 active request per builder.
- **Pre-delivery (since 0.5.0):** what nobody in the colony crafts (cobblestone, logs, dirt...) is ordered from the warehouse ahead of time, and a courier brings it. Crafter orders go first; deliveries have their own limit, so they never hold up crafting. Deliveries wait while every courier is busy.
- Orders never fill the builder's racks: the mod keeps a few slots free (2 by default) and counts its orders still on the way.
- Builders are served in town hall work order priority, then the one waiting longest.
- It skips items already requested or already lying at the builder's hut.
- It won't use the last 64 of ingredients nobody in the colony can craft (diamonds, shroomlight, ...) and never touches blacklisted items.
- Requests that hang for more than 20 minutes (e.g. the crafter lacks ingredients) are cancelled.
- Mines are off by default, so they don't take crafters away from builders.
- It reads some MineColonies internals (builder resources, crafter jobs), so a major MineColonies update may break it until Crafters Ahead is updated. If that happens, the automation turns itself off with an error in the server log instead of crashing the server.

All numbers above are configurable.

## "Crafting ahead" window (since 0.2.0, tabs since 0.3.0, settings since 0.4.0)

A MineColonies-style window with three tabs:

- **Builds.** For every builder with a work order: whether each needed item is pre-ordered and if not, why (already requested, already at the builder, no crafter knows the recipe, the crafter is busy, blacklisted...). Same as `/craftersahead why`, without the chat spam.
- **Ordered (N).** The mod's active orders, grouped by builder: item, crafter, how long ago, when it will be cancelled. Same as `/craftersahead list`.
- **Excluded (N).** Items and tags the mod never orders or uses as ingredients. Same as `/craftersahead blacklist`.

Operators (and the owner of a single player world) can also change things right in the window:

- click **"Automation: on/off"** under the title to switch automation;
- on the Excluded tab, **"+ Add the item in your hand"** adds the item in your main hand, and the red **✕** removes an entry.

**Settings page (0.4.0).** The gear in the top right corner of the window opens all the mod's settings on a second page of the same window; the arrow goes back. General settings (automation, mines, the clipboard rule, check interval, orders per builder, repeat cooldown, timeout for stuck orders, ingredient reserve; since 0.5.0 also pre-delivery, free slots at the builder, busy couriers): hover a setting to see what it does; toggles have an on/off button, numbers have -/+ (Shift: 10 times bigger step), and each crafter can be allowed or forbidden in collapsible groups (wood, stone, metal, food, other). Changes apply at once and are saved to the config file.

Other players see the same data, read-only. The server checks the permission itself.

- **Open it** with the hammer button on the Resources tab of the builder's hut, or with the **J** key (rebindable in Controls).
- By default the key works only with a **MineColonies clipboard** in your inventory (or in creative); the hut button always works. Setting: `windowNeedsClipboard`. This is for immersion, not a restriction: `/craftersahead why` shows the same data to anyone.
- Click a builder to collapse or expand its items. The open tab and collapsed builders are remembered until you quit the game. Builders the mod skips (mines, unless enabled) are listed last.

## Installation

1. Install Forge 47.4 or newer for Minecraft 1.20.1. NeoForge for 1.20.1 is not supported (it reports itself as Forge 47.1, below the tested version).
2. Install **MineColonies** (required; tested with 1.20.1-1.1.1323 and 1.20.1-1.1.1335) with its libraries. The window needs **BlockUI 1.20.1-1.0.194 or newer** on the client.
3. Put the Crafters Ahead jar into the `mods` folder, **on both the server and the client**. The server and the players should use the same version of the mod (0.4.0 and newer can't connect to 0.3.x or older).

## Commands

| Command | What it does |
|---|---|
| `/craftersahead help` | List of commands |
| `/craftersahead show` | What builders need and who can craft it |
| `/craftersahead why` | Why the mod is or isn't ordering each item right now |
| `/craftersahead list` | The mod's pending requests in this colony: item, builder, crafter, time left |
| `/craftersahead auto [on/off]` | Show status / turn automation on or off (op) |
| `/craftersahead config` | Show settings; change them with `config <setting> <value>` (op) |
| `/craftersahead blacklist [add/remove <item>]` | Items the mod never orders or uses (op to change) |
| `/craftersahead request [<item> [count]]`, `debug on/off`, `bench [on/off/reset]` | Debugging and benchmark tools (op; `bench` in creative only, off by default) |

In single player the world owner can change settings even with cheats off.

## Config

`saves/<world>/serverconfig/craftersahead-server.toml` (on a dedicated server: `world/serverconfig/`), created on first world load. Can also be edited in-game on the window's settings page or with `/craftersahead config` (Forge 1.20.1 has no in-game mod config screen). The window setting `windowNeedsClipboard` is changed on the settings page, or in the file, not by the command.

## Languages

English, Russian, Ukrainian, German, French, Spanish, Brazilian Portuguese, Polish, Simplified Chinese, Japanese and Korean. Building and job names follow MineColonies' own translations. The translations other than English and Russian were made with AI (see below) — if something reads wrong in your language, please open an issue or a pull request.

## Building from source

Requires JDK 17 or newer (the build uses a Java 17 toolchain). On this branch `./gradlew test` runs only the packet encoding tests; the other unit tests need NeoForge's in-game test runner and run on the `main` branch.

```
./gradlew build
```

The jar appears in `build/libs/`. `./gradlew runClient` starts a development client.

## About AI use

**This project contains AI-generated content.** Most of the source code was written with the help of an AI assistant (Claude), under my direction: I came up with the idea, tested it in-game, ran the benchmarks and decided what goes in. The test numbers come from real in-game runs.

## License

GPL-3.0. Crafters Ahead is an unofficial addon and is not affiliated with the MineColonies team.

Files from the NeoForge MDK template are under MIT, see [`TEMPLATE_LICENSE.txt`](TEMPLATE_LICENSE.txt).

The hut button texture (`textures/gui/button_why*.png`) is MineColonies' mini button (`builder_button_mini.png`, GPL-3.0, by the MineColonies team) with a hammer icon drawn on top. The gear and arrow icons (`textures/gui/icon_*.png`) are drawn for this mod. The tab textures (`textures/gui/tab.png`, `tab_inactive.png`) are MineColonies' `builder_button_medium.png` narrowed to 72 px; the inactive one is blended half and half with `builder_button_medium_disabled.png`. The window uses MineColonies' own GUI textures at runtime.
