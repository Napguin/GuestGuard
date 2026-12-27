# GuestGuard

A Paper plugin for community servers: new players join as **guests** and can look around, but can't grief.
Once an admin approves them, they go through a **trial period** before getting full rights.

## Ranks

| Rank | How to get it | What they can do |
|------|---------------|------------------|
| **Guest** | Everyone who hasn't been approved | Walk around, use doors, trapdoors, fence gates, buttons, levers. No building, no damage, no hunger. |
| **Trial** | `/guest approve <player>` | Build normally, but banned items (TNT, lava, fire …) are blocked and they can only open their own containers. |
| **Member** | Automatically after the trial playtime, or `/guest member <player>` | Everything. |

Players with `guestguard.trusted` (all OPs by default) are always treated as members.

## Guest restrictions

- No breaking or placing blocks, no buckets, no using items on blocks (bone meal, flint and steel, spawn eggs …)
- No hunger, no damage (falling into the void teleports them to spawn)
- Mobs ignore guests
- No opening containers, no dropping or picking up items
- No attacking players, animals, item frames, armor stands or vehicles
- No projectiles (bows, ender pearls, snowballs …)
- No interacting with entities (trading, riding, shearing, rotating item frames …)
- No trampling crops or eggs, no editing signs
- Only whitelisted commands (`minecraft:` prefix bypass is blocked)
- Chat cooldown
- `[Guest]` prefix in the tab list
- Admins get a clickable **[Approve]** message when a guest joins

Each restriction can be switched on or off in `config.yml`.

## Trial restrictions

- Configurable list of banned items (TNT, lava bucket, flint and steel, end crystals, wither skulls …)
- Can only open and break containers they placed themselves. Containers placed by trial players and members get an owner tag; containers that existed before the plugin count as foreign.
- Can't place a chest next to someone else's chest (it would merge into a double chest)
- Can't place a hopper under someone else's container, or a hopper or dropper that feeds into one
- Can't destroy minecarts or boats with a chest
- Their dispensers don't fire banned items, and they can't blow up beds or respawn anchors
- No PvP, can't hurt other people's pets or villagers
- Automatically promoted to member after the configured playtime (default 5 hours), checked every minute
- `[Trial]` prefix in the tab list

## Admin menu

`/guest gui` opens a menu where admins can approve, promote and revoke players and, with `guestguard.settings`, change most settings.
Changes are saved to `config.yml` and apply immediately. Lists such as banned items and allowed commands are edited in the file.

## Creeper protection

- Mobs ignore guests, and a creeper that hunts or was ignited by a guest doesn't explode
- With `world.prevent-creeper-block-damage: true` creepers don't destroy blocks, item frames or armor stands for anyone. They still hurt players.

## Hidden coordinates

With `world.hide-coordinates: true` the plugin sets the gamerule `reducedDebugInfo` in every world, which hides coordinates in F3.
This applies to **all players**, including admins. Switching it off in the menu resets the gamerule. After editing the file by hand, run `/gamerule reducedDebugInfo false` in each world.

## Commands

| Command | Permission | Description |
|---------|-----------|-------------|
| `/guest status` | everyone | Shows your own rank and remaining trial time |
| `/guest gui` | `guestguard.admin` | Opens the admin menu |
| `/guest approve <player>` | `guestguard.admin` | Starts the trial (or makes a member if trials are disabled) |
| `/guest member <player>` | `guestguard.admin` | Full member right away |
| `/guest revoke <player>` | `guestguard.admin` | Back to guest |
| `/guest info <player>` | `guestguard.admin` | Rank and remaining trial time |
| `/guest list` | `guestguard.admin` | Members, trial players and online guests |
| `/guest reload` | `guestguard.admin` + `guestguard.settings` | Reloads config and player data |

## Permissions

| Permission | Default | Description |
|-----------|---------|-------------|
| `guestguard.admin` | op | Use the admin subcommands |
| `guestguard.settings` | op | Change settings in the menu and use `/guest reload` (also needs `guestguard.admin`) |
| `guestguard.trusted` | op | Never treated as guest or trial player |

## Installation

1. Requires **Paper 1.21.4** or newer (not plain Spigot) and Java 21.
2. Put `GuestGuard-<version>.jar` into the `plugins` folder and restart the server.
3. Adjust `plugins/GuestGuard/config.yml` and run `/guest reload`.

Approved players are stored in `plugins/GuestGuard/players.yml`.
If a file contains a typo and can't be read, `/guest reload` leaves everything as it is. On a server start a copy is kept as `<file>.broken-<time>`.

## Security notes

- Keep `online-mode=true`, or use a proxy that verifies accounts. Otherwise anyone can join under an admin's name.
- Restart the server to update the plugin instead of reloading plugins.
- Trial players can still break normal blocks and take items from item frames, armor stands and lecterns. Use CoreProtect for that.

## Building

```
mvn package
```

The jar ends up in `target/`.

## Recommended alongside

- [CoreProtect](https://www.spigotmc.org/resources/coreprotect.8631/) to look up and roll back griefing
- [LuckPerms](https://luckperms.net/) to give moderators `guestguard.admin` (without `guestguard.settings` they can manage players but not switch protections off)

## License

[MIT](LICENSE)
