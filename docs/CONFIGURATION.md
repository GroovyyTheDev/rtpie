# Configuration

RTPie works without touching anything. This page is for when you want something different.

There are two files in `plugins/RTPie`: `config.yml` and `messages.yml`. After a change, run `/rtpie reload`.

- **A typo is named.** `config.yml: defaults.cooldwon: there is no such setting, it does nothing`.
- **A value that makes no sense is replaced and named.** `worlds.world.radius: min (900) is not below max (500), using 0 to 500`.
- **A file that is not valid YAML changes nothing.** The settings in use stay, and the console says which line is wrong.
- **`/rtpie info <world>` shows the outcome:** the area in numbers, which claim plugins are asked, and a test search with the reasons places were turned down.

## How the layers work

```
defaults  →  worlds.<name>  →  groups.<name>
```

`defaults` apply everywhere. A world changes them, and a group changes them again for players with the permission `rtpie.group.<name>`. Write only what is different. A player with several groups gets the first one in the file.

Worlds that are not listed use the defaults. That includes worlds that are made later.

## Settings for defaults, worlds and groups

| Setting | Default | What it does |
| --- | --- | --- |
| `shape` | `square` | `square` or `circle`. Every block in the area has the same chance. |
| `center` | `spawn` | `spawn`, `border` (the centre of the world border), `player`, or a point: `{ x: 0, z: 0 }`. |
| `radius.min`, `radius.max` | `250`, `5000` | The distance to the centre, in blocks. The world border always applies too. |
| `y.min`, `y.max` | `auto` | The heights to land between. |
| `search` | `auto` | `surface`, `cave`, or `auto`: caves in the nether, the surface everywhere else. |
| `cooldown` | `300` | Seconds between two teleports. Survives restarts. |
| `delay` | `3` | Seconds to stand still first. |
| `cost` | `0` | Needs Vault and an economy plugin. Paid back if the teleport fails. |
| `free-fall` | `0` | Arrive this many blocks up and fall down unharmed. Ignored in caves. |
| `allowed-biomes` | `[]` | Only land in these. Biomes from data packs work, with their namespace. |
| `blocked-biomes` | `[]` | Never land in these. |
| `commands` | `[]` | Run by the console afterwards. `%player%`, `%world%`, `%x%`, `%y%` and `%z%` are filled in. |

Only for `worlds.<name>`:

| Setting | Default | What it does |
| --- | --- | --- |
| `enabled` | `true` | Whether players can teleport randomly in this world. |
| `redirect` | | `/rtp` in this world leads to another one. |

## Settings for the whole server

| Setting | Default | What it does |
| --- | --- | --- |
| `per-world-permission` | `false` | Going to another world needs `rtpie.world.<world>`. |
| `ready-spots` | `5` | How many safe spots to find in advance for every area. With more players online there is one for each of them, up to 50. `0` searches when someone asks. |
| `avoid-claims` | `true` | Never land in a claim or region of WorldGuard, GriefPrevention, GriefDefender, HuskClaims, HuskTowns, Lands, Residence or Towny. |
| `unsafe-blocks` | `[]` | More blocks to never land on or in. Lava, water, cactus, leaves, magma and so on are already known. |
| `landing-protection` | `5` | Seconds after arriving in which falling or being stuck in a block does no damage. Attacks always do. |
| `cancel-delay-on.move`, `.damage` | `true` | What ends a teleport during the delay. |
| `first-join.enabled`, `.world` | `false`, `world` | Send new players somewhere random. |
| `respawn.enabled`, `.respect-bed` | `false`, `true` | Send players somewhere random when they die. On Folia, a player who respawns next to any bed or respawn anchor counts as having one. |
| `sounds.countdown`, `.arrive` | | Any sound of the game or a resource pack. Empty for none. |

## Examples

**A lobby that leads into the survival world**

```yaml
worlds:
  lobby:
    redirect: survival
```

**Shorter waits for a rank**, with the permission `rtpie.group.vip`

```yaml
groups:
  vip:
    cooldown: 30
    delay: 0
```

**Only plains and forests, and it costs something**

```yaml
defaults:
  allowed-biomes: [plains, forest]
  cost: 100
```

**Drop players from the sky**

```yaml
worlds:
  world:
    free-fall: 100
```

**A portal or menu that sends players:** let the console or a command block run `/rtpie send <player> [world]`. It ignores delay, cooldown, cost and permissions.

**A biome of their choice:** give players the permission `rtpie.biome`, and they can use `/rtp desert` or `/rtp <world> desert`. Tab lists the biomes. It goes by the world generator, so it does not work in a world that was made with another one. It costs a little more than a normal teleport, because there is no ready spot for it.

**The End:** it is turned off, because `/rtp` would let players skip the stronghold. Set `worlds.world_the_end.enabled: true` and players land on the outer islands.

## When something is not right

| What you see | What to do |
| --- | --- |
| "There was no safe place this time" | `/rtpie info <world>`. The line *Turned down* says why: wrong biome, claims, height. |
| "Places were turned down because…" in the console | The same, noticed while finding spots in advance. |
| Teleports are free although a `cost` is set | `/rtpie info` says so when there is no economy. Vault needs an economy plugin next to it. |
| "Asking … for claims failed" | That claim plugin's version is not supported. RTPie does not teleport anyone until you update it or set `avoid-claims: false`. |
| The server stands still for a moment when many players teleport at once | Java's memory is full of new chunks, and it stops everything to clean up. The [settings that Paper recommends](https://docs.papermc.io/paper/aikars-flags) for the start command prevent most of these stops. |
| The first teleports after a start are slow | The ready spots are still being found. Generating the world in advance with a tool such as [Chunky](https://modrinth.com/plugin/chunky) makes every search quick. |
