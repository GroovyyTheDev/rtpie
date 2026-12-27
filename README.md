# RTPie

[![Build](https://github.com/GroovyyTheDev/rtpie/actions/workflows/build.yml/badge.svg)](https://github.com/GroovyyTheDev/rtpie/actions/workflows/build.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

Fast random teleports for Paper and Folia, with safe spots found in advance.

Put the jar in `plugins`, start the server, and players can use `/rtp`.

- `/rtp` rarely has to wait for a search: safe spots are found in advance, one for every player online.
- Players do not land in lava, water, leaves or a tree trunk, outside the world border, or in a claim of WorldGuard, GriefPrevention, GriefDefender, HuskClaims, HuskTowns, Lands, Residence or Towny.
- `/rtp menu` opens a menu of worlds and biomes, locked or unlocked by permission. You can change all of it, in files written like those of DeluxeMenus.
- Turn a world off and nobody gets there, whatever their permissions are: `/rtpie disable world_the_end` until your End event, for example.
- Every setting of a teleport can differ per world and per rank. `/rtpie reload` lists every mistake in the files in the chat, and `/rtpie info` shows what the settings work out to.

## Install

1. Download `RTPie-<version>.jar` from the [releases](https://github.com/GroovyyTheDev/rtpie/releases) and put it in `plugins`.
2. Restart the server.

One jar for Paper, Purpur and Folia, from 1.21.4 to the newest 26.x. Needs Java 21 or newer. Tested with players on Paper 1.21.4, 1.21.11 and 26.3 and on Folia 1.21.11 and 26.3, and without players on the Paper 26.4.1 beta. Vault, PlaceholderAPI and the claim plugins above are used when they are installed.

Players land 250 to 5000 blocks from spawn, after standing still for 3 seconds, once every 5 minutes in each world. The nether works too and searches in caves. The End is off until you turn it on, because `/rtp` would let players skip the stronghold.

## Commands

| Command | What it does | Permission |
| --- | --- | --- |
| `/rtp`, `/wild` | Teleport to a random place in this world | `rtpie.use` (everyone) |
| `/rtp <world>` | In another world | `rtpie.use`, and `rtpie.world.<world>` if the world has `permission: true` or `per-world-permission` is on |
| `/rtp [world] <biome>` | To a biome, for example `/rtp cherry_grove` | `rtpie.use`, and `rtpie.biome` (operators) or `rtpie.biome.<name>` for one of them |
| `/rtp menu` | Choose where to go. `menu-on-rtp: true` opens it with `/rtp` too | `rtpie.use` |
| `/rtpie send <player> [world]` | Teleport someone, without delay, cooldown or cost. For portals, menus and command blocks | `rtpie.admin` (operators) |
| `/rtpie disable <world>`, `/rtpie enable <world>` | Turn the random teleports in a world off or on, right away and for everyone | `rtpie.admin` |
| `/rtpie worlds` | The same in a menu | `rtpie.admin` |
| `/rtpie info [world]` | What the settings work out to, and a test search | `rtpie.admin` |
| `/rtpie reset <player>` | End someone's cooldown | `rtpie.admin` |
| `/rtpie reload` | Read the files again, and see what is wrong in them | `rtpie.admin` |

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

There is more: circles, centre, heights, biomes, cost, free fall, commands, first joins and respawns. See [Configuration](docs/CONFIGURATION.md) for everything, with examples. The menus are in the `menus` folder and all other texts in `messages.yml`, in [MiniMessage](https://docs.papermc.io/adventure/minimessage/format).

**PlaceholderAPI:** `%rtpie_cooldown%` (seconds left), `%rtpie_cooldown_formatted%`, `%rtpie_ready%` and `%rtpie_cost%`.

## Performance

What costs a server something is generating chunks. RTPie asks the world generator about the biome before it generates anything, and looks at a chunk in 16 places before it moves on to the next. So one new chunk is usually enough:

| | New chunks per spot | CPU time per spot | Found after |
| --- | --- | --- | --- |
| Overworld, one search at a time | 1.00 | 1.7 s | 0.5 s each |
| Overworld, 32 at a time | 1.03 | 1.7 s | 64 spots in 24 s |
| Nether caves, 8 at a time | 1.13 | 0.8 s | 32 spots in 5 s |

Players rarely wait for that, because spots are found in advance, and the land around them is generated too. With `delay: 0`, a player is there after 0.05 s and sees the ground after 0.2 s. Without the land it was 3.2 s. When 20 players teleport at the same moment, half of them see it after 0.5 s and the last one after 0.8 s. With 40 it is 0.9 s and 1.4 s. They leave two per tick, so the others on the server do not feel it. Chunks load on the server's worker threads, and no teleport makes the main thread wait. Reading a placeholder takes 0.4 µs, and saving 10,000 cooldowns 6 ms.

<sub>Median of three rounds with RTPie 1.1.0 on Paper 1.21.11 with a new world, ready spots turned off, Ryzen 5 5500, 1.5 GB heap. A search in 1.2.0 costs the same. The times for ready spots are from 1.2.0 and those for groups from 1.4.0 with a 4 GB heap, on a cloud server with 4 cores and `ready-spots: 5`. Run the table yourself with [`bench/run.py`](bench/run.py).</sub>

## Statistics

Every 30 minutes RTPie sends the version of RTPie, Minecraft and Java, the server software, how many players are online, which of the claim plugins and options above are in use, and a random-looking number that tells servers apart. No names of players or worlds, and the address of the server is not stored. It shows how many servers use RTPie and what is worth working on. `stats: false` in `config.yml` turns it off, and so does turning off bStats for the whole server.

Where to send it is in [`docs/stats-address.txt`](docs/stats-address.txt), which RTPie reads once a day. While that file is empty, nothing is sent.

## For developers

`RTPiePreTeleportEvent` is called before a player is charged and teleported. Cancel it, or change the destination. `RTPieTeleportEvent` is called after the landing.

```
./gradlew build        # the jar is in build/libs
./gradlew runServer    # a test server with RTPie on it
```

Found a bug? Open an [issue](https://github.com/GroovyyTheDev/rtpie/issues) with the output of `/rtpie info` and your `config.yml`. Pull requests are welcome; `./gradlew build` has to pass.

## License

[MIT](LICENSE)
