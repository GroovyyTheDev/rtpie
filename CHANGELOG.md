# Changelog

## 1.4.0

- **A world that is off is now off for everyone.** `/rtpie send` no longer goes to a world with `enabled: false`, and neither does a first join from another world. If you use it for a portal to such a world, set `enabled: true` and `permission: true` there instead
- `/rtpie disable <world>` and `/rtpie enable <world>` turn a world off and on right away, for example to keep the End closed until an event. `/rtpie worlds` does it in a menu, and players see the world as closed in theirs
- `permission: true` for a world: only players with `rtpie.world.<world>` can use `/rtp` there, also when they are already in it
- `/rtp menu`: players click where they want to go. Worlds and biomes are locked or unlocked by permission and show the cooldown that is left. The menus are written like those of DeluxeMenus, with your own items, clicks, slots and pages. `menu-on-rtp: true` opens it with `/rtp` too
- Every world can have a cooldown of its own. New configs have that on. If you update, add `cooldown-per-world: true` to config.yml
- `/rtpie reload` lists every mistake in the files in the chat, with the line if a file cannot be read
- Groups that teleport at the same moment no longer wait for land to be generated: 20 players see where they are after half a second instead of half a minute. Everyone gets a place far from the others while there are ready spots. When they run out, up to nine players land on the same land, about 25 to 45 blocks apart, but only within 30 seconds after the first one. `share-land: false` turns that off
- Large groups leave two per tick, so nobody else on the server feels it: with 20 players the longest tick is about half as long
- The land around the first ready spots is generated before more spots are searched for
- `rtpie.biome.<name>` is the permission for one biome
- Colours of HTML (`<hotpink>`) and more ways to write old codes work in all texts

## 1.2.0

- **The End is now off on every server.** Until now it was only off if it was called `world_the_end`. If yours has another name and players may go there, list it below `worlds` with `enabled: true`
- A teleport that is cancelled no longer wastes its safe spot, and ready spots are kept over reloads and restarts
- The land around ready spots is generated in advance, so players see where they are after 0.2 seconds instead of 3
- Large groups: only a few searches run at a time, so nobody runs into the time limit, and searches that nobody waits for stop
- `search: cave` works in the overworld: players land in caves, and `/rtp lush_caves` finds them
- Hits that golden apple hearts absorb cancel a teleport too, and so do hits while the place is still being searched for
- `/rtpie send` works for a player who is waiting for a teleport of their own
- A `§` in messages.yml no longer breaks `/rtp`
- A single value works where a list is expected (`allowed-biomes: desert`), and typos are also named inside `radius`, `y`, `respawn` and the like
- The console says when a section is in config.yml twice, when a teleport costs money but there is no economy, and when a command in `commands` does not exist. `/rtpie reload` tells you too
- Commands may start with `/`, world names may have a dot, and a `false` permission for one world counts next to `rtpie.world.*`
- Players who carry someone can teleport
- Statistics about servers and versions, see the README. `stats: false` turns them off

## 1.1.0

- Groups teleport much faster: there is a ready spot for every player online, up to 50, and they are found up to eight times as fast
- Single teleports are faster: they need only one chunk instead of up to four
- `/rtp <biome>` and `/rtp <world> <biome>`, with the permission `rtpie.biome`
- Never in a claim of Towny, Lands, Residence or GriefDefender
- Random respawns work on Folia
- No more pause of up to half a second when the first animal appears after a start

## 1.0.0

The first public release.

- `/rtp` to a random safe place, in this world or another one
- Safe spots found in advance, on the surface and in the caves of the nether
- Settings for every world and every rank: area, heights, biomes, cooldown, delay, cost, free fall and commands
- Never in a claim of WorldGuard, GriefPrevention, HuskClaims or HuskTowns
- Random teleports for first joins and respawns
- `/rtpie info` shows what the settings work out to and why places are turned down
- PlaceholderAPI, Vault and Folia support
