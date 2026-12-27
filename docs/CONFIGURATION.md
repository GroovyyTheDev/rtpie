# Configuration

RTPie works without touching anything. This page is for when you want something different.

In `plugins/RTPie` are `config.yml`, `messages.yml` and a folder with the [menus](#menus). After a change, run `/rtpie reload`. It lists every mistake in the chat, and the console has them too.

- **A typo is named.** `config.yml: defaults.cooldwon: there is no such setting, it does nothing`.
- **A value that makes no sense is replaced and named.** `worlds.world.radius: min (900) is not below max (500), using 0 to 500`.
- **A file that is not valid YAML changes nothing.** The settings in use stay, and you see which line is wrong.
- **`/rtpie info <world>` shows the outcome:** the area in numbers, which claim plugins are asked, and a test search with the reasons places were turned down.

## How the layers work

```
defaults  →  worlds.<name>  →  groups.<name>
```

`defaults` apply everywhere. A world changes them, and a group changes them again for players with the permission `rtpie.group.<name>`. Write only what is different. A player with several groups gets the first one in the file.

Worlds that are not listed use the defaults, except worlds of the End, which are off. That includes worlds that are made later.

## Settings for defaults, worlds and groups

| Setting | Default | What it does |
| --- | --- | --- |
| `shape` | `square` | `square` or `circle`. Every block in the area has the same chance. |
| `center` | `spawn` | `spawn`, `border` (the centre of the world border), `player`, or a point: `{ x: 0, z: 0 }`. |
| `radius.min`, `radius.max` | `250`, `5000` | The distance to the centre, in blocks. The world border always applies too. |
| `y.min`, `y.max` | `auto` | The heights to land between. |
| `search` | `auto` | `surface`, `cave`, or `auto`: caves in the nether, the surface everywhere else. |
| `cooldown` | `300` | Seconds between two teleports. The world that a player wants to go to decides how long it is. Survives restarts. Operators have none, because of `rtpie.bypass.cooldown`. |
| `delay` | `3` | Seconds to stand still first. |
| `cost` | `0` | Needs Vault and an economy plugin. Paid back if the teleport fails. |
| `free-fall` | `0` | Arrive this many blocks up and fall down unharmed. Ignored in caves. |
| `allowed-biomes` | `[]` | Only land in these. Biomes from data packs work, with their namespace. |
| `blocked-biomes` | `[]` | Never land in these. |
| `commands` | `[]` | Run by the console afterwards. `%player%`, `%world%`, `%x%`, `%y%` and `%z%` are filled in. |

Only for `worlds.<name>`:

| Setting | Default | What it does |
| --- | --- | --- |
| `enabled` | `true` | Whether there are random teleports in this world. Worlds of the End are off until they are listed here with `enabled: true`. See [Turning worlds off and on](#turning-worlds-off-and-on). |
| `permission` | `false` | With `true`, players need `rtpie.world.<world>` to go here, also when they are already in this world. |
| `redirect` | | `/rtp` in this world leads to another one. |

## Settings for the whole server

| Setting | Default | What it does |
| --- | --- | --- |
| `per-world-permission` | `false` | Going to any other world needs `rtpie.world.<world>`. The world a player is in needs none, unless it has `permission: true`. |
| `cooldown-per-world` | `true` | A teleport only starts the cooldown of the world it leads to. With `false`, it counts for all worlds, and so it does in a `config.yml` from before 1.4.0 until you add this line. |
| `menu-on-rtp` | `false` | `/rtp` without anything behind it opens the [menu](#menus) instead of teleporting right away. |
| `ready-spots` | `5` | How many safe spots to find in advance for every area. The land around them, 7 x 7 chunks, is generated too, so players see it as soon as they arrive. Worlds that players use get one for everyone online, up to 50. `0` searches when someone asks. |
| `share-land` | `true` | When many players teleport at the same moment and no ready spot is left, up to nine of them land on the same land, about 25 to 45 blocks from each other. After 30 seconds nobody else is sent there, so nobody lands next to a new base. With `false`, everyone gets a place far from the others and waits until it is found. |
| `avoid-claims` | `true` | Never land in a claim or region of WorldGuard, GriefPrevention, GriefDefender, HuskClaims, HuskTowns, Lands, Residence or Towny. |
| `unsafe-blocks` | `[]` | More blocks to never land on or in. Lava, water, cactus, leaves, magma and so on are already known. |
| `landing-protection` | `5` | Seconds after arriving in which falling or being stuck in a block does no damage. Attacks always do. |
| `cancel-delay-on.move`, `.damage` | `true` | What ends a teleport during the delay. A hit also counts after it, while a safe place is still being searched for. |
| `first-join.enabled`, `.world` | `false`, `world` | Send new players somewhere random. |
| `respawn.enabled`, `.respect-bed` | `false`, `true` | Send players somewhere random when they die, also in worlds where `/rtp` is off. On Folia, a player who respawns next to any bed or respawn anchor counts as having one. |
| `stats` | `true` | Send [statistics](../README.md#statistics). |
| `sounds.countdown`, `.arrive` | | Any sound of the game or a resource pack. Empty for none. |

## Turning worlds off and on

`/rtpie disable <world>` turns the random teleports in a world off, and `/rtpie enable <world>` turns them on again. `/rtpie worlds` opens a menu where you click for the same. It counts right away and after restarts.

Off means for everyone. Operators, all permissions, `/rtp`, the menus and `/rtpie send` are refused, other worlds that lead there with `redirect` too, and so are players who are already standing still for a teleport. The only teleports left are the random first join and respawn, for players who are in that world anyway.

`enabled: false` in `config.yml` does the same. If you use both, the last change counts.

RTPie only looks after its own teleports. To keep players out of the End altogether, end portals have to be off too, for example with `allow-end: false` in `bukkit.yml`.

## Examples

`defaults:`, `worlds:` and `groups:` are in the file already, so add only the lines below them.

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

**A portal or menu that sends players:** let the console or a command block run `/rtpie send <player> [world]`. It ignores delay, cooldown, cost and permissions, but does not go to a world that is off. To let players get to a world only like this, set `permission: true` for it and give nobody the permission.

**A biome of their choice:** give players the permission `rtpie.biome`, or for example `rtpie.biome.desert` for one of them, and they can use `/rtp desert` or `/rtp <world> desert`. Tab lists the biomes. It goes by the world generator, so it does not work in a world that was made with another one. It costs a little more than a normal teleport, because there is no ready spot for it, so someone who cancels one waits 10 seconds before the next `/rtp`.

**The End:** it is turned off, because `/rtp` would let players skip the stronghold. Set `worlds.world_the_end.enabled: true` or use `/rtpie enable world_the_end`, and players land on the outer islands. If your End has another name, copy the whole `world_the_end` section and change the name.

## Menus

Every file in `plugins/RTPie/menus` is a menu. `rtp.yml` opens with `/rtp menu` and `worlds.yml` with `/rtpie worlds`. Add as many as you like: `biomes.yml` is an example, and opens with `[menu] biomes` on an item.

They are written like the menus of DeluxeMenus, so most items can be copied over.

```yaml
menu_title: "<gradient:hotpink:gold>Where to?"
size: 27          # 9, 18, 27, 36, 45 or 54

places:
  slots: 10-16    # the worlds go here
  unlocked:
    display_name: "&a{title}"
    lore: ["&7Click to teleport"]
    click_commands: "[rtp]"
  waiting:
    display_name: "&e{title}"
    lore: ["&7Again in &f{time}"]
  locked:
    material: gray_dye
    display_name: "&c{title}"
    lore: ["&cLocked. &7You need &f{permission}"]
  closed:
    material: barrier
    display_name: "&c{title}"
    lore: ["&7Opens on Saturday"]

items:
  mining: { world: mining, slot: 22, material: iron_pickaxe, display_name: "&6Mining world" }
  filler: { material: black_stained_glass_pane, slots: 0-26, display_name: " " }   # the last one
```

If two items want the same slot, the one higher up in the file gets it, so an item that fills the menu has to stay at the end. `/rtpie reload` names items that never show because of another one.

An open menu follows what changes, such as a cooldown, a new permission or a placeholder, once a second.

### Worlds, biomes and pages

Every world that `/rtp` works in fills one of the `slots` by itself, unless it only leads to another one. A slot is a number, counted from 0 at the top left. Write one (`13`), some of them (`0-8`) or a list (`["10-16", "19-25", 31]`). Leave `slots` out if you want to place everything yourself.

When all the slots are full, the menu gets another page by itself, so it needs an item with `[next]` and one with `[previous]`. They only show when there is a page to go to.

`unlocked`, `waiting`, `locked` and `closed` say how a place looks for a player who can go there, has a cooldown left, or doesn't have the permission, and when the world is off. What the last three leave out is the same as in `unlocked`, also the click. Without a `material`, a world is a grass block, netherrack or end stone.

A world is locked without `rtpie.world.<world>`, but only with `permission: true` or `per-world-permission: true`. A world that was turned off with `/rtpie disable` is closed. One with `enabled: false` in `config.yml` is not in the slots, but give it an item and it shows as closed. A biome is locked without `rtpie.biome` or `rtpie.biome.<name>`.

An item with a `world`, a `biome` or both leads there, and looks like the other places except for what it changes. If `locked`, `waiting` or `closed` of `places` has a `material`, it counts for these items too, unless they have one of their own there. A world with an item is not in the slots above. A biome without a `world` is for the world the player is in, and only shows if that has it:

```yaml
items:
  cherry:
    biome: cherry_grove
    world: world
    slot: 15
    material: cherry_sapling
    locked: { material: iron_bars, display_name: "<red>Only for VIP" }
```

With `every_world: true`, as in `worlds.yml`, all worlds are in the slots, either `unlocked` (on) or `closed` (off).

### Items

| Setting | What it does |
| --- | --- |
| `material` | An item, `head-<player>`, or `basehead-<texture>` for a head from a website |
| `slot`, `slots` | Where it is |
| `page` | Only on this page. Without this, on all of them |
| `priority` | If several items want a slot, the one with the lowest number that can be seen gets it. Those without a number come last, in the order of the file. The worlds in the `slots` of `places` come before all of them |
| `display_name`, `lore`, `amount`, `glow` | How it looks |
| `model_data`, `item_model` | For resource packs |
| `view_requirement` | Who can see it |
| `click_requirement` | Who can click it, with `deny_commands` for the others |
| `click_commands` | What every click does. Also `left_`, `right_`, `shift_left_`, `shift_right_` and `middle_click_commands` |

### Clicks

| Click | What it does |
| --- | --- |
| `[rtp]` | Closes the menu and teleports the player, to the world and biome of the item if it has any. Permissions, cooldown, cost and delay count as with the command |
| `[toggle]` | Turns the world of the item off or on. Only for players with `rtpie.admin` |
| `[player] <command>`, `[console] <command>` | Runs a command as the player or the console |
| `[message] <text>`, `[broadcast] <text>` | Writes to the player or to everyone |
| `[sound] <sound> <volume> <pitch>` | Such as `ui.button.click 0.5 1` |
| `[menu] <menu>`, `[close]` | Opens another menu, or closes this one |
| `[next]`, `[previous]` | Goes to another page |

The next click counts when the commands of the last one have run, so something for one use cannot be taken twice. That does not cover a `[console]` command that finishes its work later, for example after asking a database.

In commands, do not use placeholders that players can choose, such as a nickname. One with spaces in it changes the command. `{player}` is safe.

### Requirements

```yaml
view_requirement:
  requirements:
    rank: { type: has permission, permission: group.vip }
    level: { type: ">=", input: "%player_level%", output: "10" }
```

All of them have to be met. The types are `has permission`, `string equals`, `string equals ignorecase`, `string contains`, `==`, `!=`, `>`, `>=`, `<` and `<=`. With a `!` in front, the ones in words are the other way around.

### Values

| Value | |
| --- | --- |
| `{title}` | The name of the place: "Overworld", "Nether" and "The End", and others such as "Cherry Grove" for `cherry_grove` |
| `{world}`, `{biome}` | Their names in the game |
| `{permission}` | The permission for the place |
| `{time}`, `{cooldown}` | How long the player still has to wait, and the whole cooldown |
| `{cost}` | What a teleport there costs |
| `{player}` | The name of the player |
| `{page}`, `{pages}` | This page, and how many there are. Not in `menu_title` |

On an item without a place, they are about the world the player is in. Placeholders of PlaceholderAPI work everywhere too.

### Colours

In menus and in `messages.yml`: `<red>`, `<#33ccff>`, the colour names of HTML such as `<hotpink>`, `<gradient:red:gold>`, `&c`, `&#33ccff`, `{#33ccff}` and `#33ccffHello`.

## When something is not right

| What you see | What to do |
| --- | --- |
| "There was no safe place this time" | `/rtpie info <world>`. The line *Turned down* says why: wrong biome, claims, height. |
| "Places were turned down because…" in the console | The same, noticed while finding spots in advance. |
| Teleports are free although a `cost` is set | `/rtpie info` says so when there is no economy. Vault needs an economy plugin next to it. |
| "Asking … for claims failed" | That claim plugin's version is not supported. RTPie does not teleport anyone until you update it or set `avoid-claims: false`. |
| The server stands still for a moment when many players teleport at once | Java's memory is full of new chunks, and it stops everything to clean up. The [settings that Paper recommends](https://docs.papermc.io/paper/aikars-flags) for the start command prevent most of these stops. |
| The first teleports after a start are slow | The ready spots are still being found. RTPie keeps them when the server is stopped normally, so this is for the first start and after a crash. Generating the world in advance with a tool such as [Chunky](https://modrinth.com/plugin/chunky) makes every search quick. |
