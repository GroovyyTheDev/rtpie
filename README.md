# RTPie

[![Build](https://github.com/GroovyyTheDev/rtpie/actions/workflows/build.yml/badge.svg)](https://github.com/GroovyyTheDev/rtpie/actions/workflows/build.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

Fast random teleports for Paper and Folia that work out of the box.

Put the jar in `plugins`, start the server, and players can use `/rtp`. That is the whole setup.

- **Quick.** Safe spots are found in advance, one for every player online, so `/rtp` does not wait for a search. When it has to search, it generates as few chunks as it can.
- **Safe.** Never in lava, water, leaves or a tree trunk, never outside the world border, and never in someone's claim (WorldGuard, GriefPrevention, GriefDefender, HuskClaims, HuskTowns, Lands, Residence, Towny).
- **Clear.** Every setting can differ per world and per rank, and you only write what is different. A typo is named in the console, and `/rtpie info` shows what the settings work out to.
- **Small.** One jar without dependencies. It sends nothing anywhere.

## Install

1. Download `RTPie-<version>.jar` from the [releases](https://github.com/GroovyyTheDev/rtpie/releases) and put it in `plugins`.
2. Restart the server.

One jar for Paper, Purpur and Folia, from 1.21.4 to the newest 26.x. Needs Java 21 or newer. Tested with players on Paper 1.21.4, 1.21.11 and 26.3 and on Folia 1.21.11 and 26.3, and without players on the Paper 26.4.1 beta. Vault, PlaceholderAPI and the claim plugins above are used when they are installed.

Players land 250 to 5000 blocks from spawn, after standing still for 3 seconds, once every 5 minutes. The nether works too and searches in caves. The End is off until you turn it on, because `/rtp` would let players skip the stronghold.

## Commands

| Command | What it does | Permission |
| --- | --- | --- |
| `/rtp`, `/wild` | Teleport to a random place in this world | `rtpie.use` (everyone) |
| `/rtp <world>` | In another world | `rtpie.use`, and `rtpie.world.<world>` if `per-world-permission` is on |
| `/rtp [world] <biome>` | To a biome, for example `/rtp cherry_grove` | `rtpie.use` and `rtpie.biome` (operators) |
| `/rtpie send <player> [world]` | Teleport someone, without delay, cooldown or cost. For portals, menus and command blocks | `rtpie.admin` (operators) |
| `/rtpie info [world]` | What the settings work out to, and a test search | `rtpie.admin` |
| `/rtpie reset <player>` | End someone's cooldown | `rtpie.admin` |
| `/rtpie reload` | Read the files again | `rtpie.admin` |

More permissions: `rtpie.bypass.cooldown`, `rtpie.bypass.delay` and `rtpie.bypass.cost` (operators), `rtpie.world.*`, and `rtpie.group.<name>` for the groups in the config.

## Configure

```yaml
defaults:
  radius: { min: 250, max: 5000 }
  cooldown: 300
  delay: 3

worlds:
  world_nether:
    radius: { max: 1500 }
  lobby:
    redirect: world          # /rtp in the lobby leads to "world"

groups:
  vip:                       # players with rtpie.group.vip
    cooldown: 30
    delay: 0
```

There is more: circles, centre, heights, biomes, cost, free fall, commands, first joins and respawns. See [Configuration](docs/CONFIGURATION.md) for everything, with examples. All texts are in `messages.yml`, in [MiniMessage](https://docs.papermc.io/adventure/minimessage/format).

**PlaceholderAPI:** `%rtpie_cooldown%` (seconds left), `%rtpie_cooldown_formatted%`, `%rtpie_ready%` and `%rtpie_cost%`.

## Performance

What costs a server something is generating chunks. RTPie asks the world generator about the biome before it generates anything, and looks at a chunk in 16 places before it moves on to the next. So one new chunk is usually enough:

| | New chunks per spot | CPU time per spot | Found after |
| --- | --- | --- | --- |
| Overworld, one search at a time | 1.00 | 1.7 s | 0.5 s each |
| Overworld, 32 at a time | 1.03 | 1.7 s | 64 spots in 24 s |
| Nether caves, 8 at a time | 1.13 | 0.8 s | 32 spots in 5 s |

Players rarely wait for that, because spots are found in advance. Chunks load on the server's worker threads, and no teleport makes the main thread wait. Reading a placeholder takes 0.4 µs, and saving 10,000 cooldowns 6 ms.

<sub>Median of three rounds on Paper 1.21.11 with a new world, ready spots turned off, Ryzen 5 5500, 1.5 GB heap. Run it yourself with [`bench/run.py`](bench/run.py).</sub>

## For developers

`RTPiePreTeleportEvent` is called before a player is charged and teleported. Cancel it, or change the destination. `RTPieTeleportEvent` is called after the landing.

```
./gradlew build        # the jar is in build/libs
./gradlew runServer    # a test server with RTPie on it
```

Found a bug? Open an [issue](https://github.com/GroovyyTheDev/rtpie/issues) with the output of `/rtpie info` and your `config.yml`. Pull requests are welcome; `./gradlew build` has to pass.

## License

[MIT](LICENSE)
