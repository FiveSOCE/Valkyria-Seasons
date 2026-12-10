# ValkyriaSeasons

Season lifecycle and explicit allowlisted reset coordinator. Version 0.3.1, Paper 1.21.11–26.3. Requires ValkyriaCore; PlaceholderAPI optional.

## Downloads and compatibility

| Server target | Java | Final JAR name | Download |
| --- | --- | --- | --- |
| **Paper 1.21.11–26.3** | Java 21 baseline; Paper 26.3 requires Java 25 | `ValkyriaSeasons_1.21.11-26.3.jar` | [Download modern JAR](https://github.com/FiveSOCE/Valkyria-Seasons/releases/download/valkyria-modern-1.21.11-26.3/ValkyriaSeasons_1.21.11-26.3.jar) |

**Build status:** Source `45725b4b` passed [CI run 47663542478](https://github.com/FiveSOCE/Valkyria-Seasons/actions/runs/47663542478); published asset SHA-256: `94bd8d48213ca3ca3c63cba797e4d5b8d6b112fe4dd680094699018bfe24b460`.

[All releases](https://github.com/FiveSOCE/Valkyria-Seasons/releases) · [Build status](https://github.com/FiveSOCE/Valkyria-Seasons/actions)


## Commands
- /season: current season
- /season start <id> <duration> [name]: first season or prepared next season
- /season end [id]: archive and enter maintenance
- /season winner <name>: record a winner before end
- /season history: archive
- /season status: reset journal
- /season worlds: list loaded world names, environments, UUIDs and storage paths
- /season reset preview: read-only validation of all required handlers, with specific errors; confirmation requires a successful preview
- /season reset confirm: console only; all required automated handlers must validate before any reset
- /season reset worlds confirm <ended-season-id>: console only; manual mode, after a restart, attests map restoration

Permission: valkyriaseasons.admin (OP). Confirmation is console-only and requires an empty server, including maintenance bypass users.

## Core maintenance integration

Season end (manual or automatic) activates ValkyriaCore maintenance and its configured MOTD. Core kicks all connected players once; users with Core's configured bypass permission (default `miracore.maintenance.bypass`, OP by default) may rejoin during ordinary season maintenance and after preparation. During reset, offline world restoration or failed-reset recovery, all logins remain blocked. Disconnect bypass users before console reset confirmation. Starting the next season releases only maintenance owned by Seasons, not independently enabled maintenance. If Core maintenance is manually disabled while a season reset is pending, Seasons restores it. Existing Core maintenance schedules are cleared when Seasons takes ownership.

## Reset contract
Each owning plugin must register a SeasonResetHandler with Bukkit ServicesManager or expose the narrow validateSeasonReset/resetSeasonData bridge. The fixed enum identifies the allowed owner and target. Missing or duplicate required automated handlers block reset. In manual mode the three world targets are operator-attested, not executed by a handler. Handlers must be idempotent, validate before execution, persist their own data and never access protected data. Completed targets are journalled. Restart during reset keeps maintenance active; retry requires a fresh preview.

No arbitrary directory deletion, wildcard targets or command execution. LuckPerms, ranks, entitlements, ResetVault, cosmetics, tags, punishments, reports, staff permissions, configurations, lifetime statistics and season history are excluded. These protections are architectural, not an OS sandbox.

## Development status
Coordinator and all 17 owning-plugin reset targets implemented at source level. v0.3.1 compilation and publication passed. Full live integration testing, including the offline world restore workflow, remains outstanding. Standings snapshots, automatic winner selection and admin GUI are not fully implemented. Not approved for production resets.

The existing lifecycle events and Core service retain their legacy Java API types for compatibility. Placeholder identifier: valkyriaseasons.

## Required first-start setup (v0.3.0)

ValkyriaSeasons generates `plugins/ValkyriaSeasons/season-setup.properties` and requests server shutdown unless `setup-version=1` and `accepted=true`. This is independent of config.yml and the Minecraft EULA. On first startup, read the generated file, complete its requirements, then change `accepted=false` to `accepted=true` and restart manually. The startup stopper applies to existing installations upgrading to v0.3.0 too. Hosts with automatic restart enabled should disable it until setup is complete. Complete the documented backup, pristine map, permanent data and staging requirements before accepting. The plugin denies login and does not initialize its season services while unaccepted. Paper may have loaded worlds and other plugins before the shutdown request.

## Integrated reset workflow

Default `world-reset.mode: manual` supports managed hosts without a system terminal. In manual mode configure `world-reset.seasonal-worlds` with exact loaded Bukkit world names or UUIDs from `/season worlds` (Overworld, Nether and End); list permanent worlds under `world-reset.protected-worlds`. The validated UUID scope is pinned before reset and shared with ValkyriaSpawners v0.1.17+. No world-plugin dependency in manual mode. A failed preview does not execute resets. Confirmation repeats validation and rejects changed scope. At season end the plugin prints a guide in the console and writes `plugins/ValkyriaSeasons/RESET-GUIDE.txt`. Run preview and confirm from console; all 14 non-world targets must complete. The journal then records WAITING_FOR_WORLDS; no players may join. Stop the server, restore the intended map data using the file manager while preserving current player records and permanent data, restart, and run `/season reset worlds confirm <ended-season-id>` from console. This is an operator attestation, not independent proof of restoration. Inspect maps before starting the next season. The reset mode is pinned in the journal. Existing pending legacy automatic resets remain automatic.

Optional `world-reset.mode: automatic` retains ValkyriaWorlds integration. After shutdown run the offline helper `java -jar plugins/ValkyriaWorlds_1.21.11-26.3.jar . season-restore`, restart with the guarded launcher, then repeat preview/confirm to validate the receipt. Core economy scope and Warps classifications require explicit configuration. Full live tests remain outstanding.

## Seasons integration verification (modern build)

v0.3.1 targets Core v0.6.2 with pinned SHA-256. All 17 target bridges are implemented at source level; full live reset validation remains outstanding.

Use only on a disposable staging server until full integration testing passes.


## Latest modern update

Season standings archive before reset, Hall of Fame history and display support. Use matching Core and Leaderboards builds.

### Twilight seasonal reset
The coordinator includes an optional TWILIGHT target before world restoration. If ValkyriaTwilight is installed, its read-only preflight and durable reset methods must succeed. If it is absent, the optional target is journalled as skipped. An installed but disabled/incompatible Twilight module blocks preflight. Deploy matching Twilight and Seasons versions together; never upgrade during an in-progress reset journal.
