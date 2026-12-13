# BetterHorses — Standard 7.1 development

Persistent mount items, genetic breeding, training, traits, custom growth and individual hidden size variation for Minecraft servers.

The [published GitHub wiki](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/wiki) covers installation, configuration, commands and the API. Branch-specific source is in [Standard](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/tree/version/7.1) and [Folia](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/tree/folia/version/7.1).

## Builds and compatibility

| Branch | Server | Build task | Current deployable filename |
| --- | --- | --- | --- |
| `version/7.1` | Standard Bukkit/Spigot or Paper, Minecraft 1.20.4+ with feature API limits | `./gradlew shadowJar` | `BetterHorses-7.1-all.jar` |
| `folia/version/7.1` | Folia | `./gradlew verifyPluginJar` | `BetterHorses-7.1-Folia.jar` |

Both require **Java 21**. Install the matching shaded artifact from `BetterHorses/build/libs/`; install one artifact at a time. See [Installation](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/wiki/installation) for optional PlaceholderAPI, resource-pack requirements and legacy equipment conversion.

Visible growth/random size needs `SCALE`, which Minecraft 1.20.4 does not expose; size data remains saved. Optional postprocessing requires Minecraft **26.3** and the supported Paper/Folia API. Other forks/releases require their own runtime validation; compilation does not certify every combination.

## Features

- Store supported ridden mounts as horse items with their genetic stats, health, ownership, training, traits, equipment and relevant cooldowns. Optional chest storage is disabled by default; conversion failure preserves the source.
- Spawning a horse item makes the spawning player its new Minecraft and BetterHorses owner, allowing horse items to be traded or given to another player.
- Breed genetic health/speed/jump with configured mutation and maxima. Training supplies separate gameplay bonuses and does not inflate inherited/stored genetic stats.
- Custom growth progresses from stage 1 to 10 over nine intervals. The default ride/breed threshold is stage 7; size continues increasing to stage 10.
- Growth schedules only loaded mounts below stage 10. Partial progress is saved across chunk unloading, item storage and restarts. `horse-growth-settings.grow-while-unloaded` and `horse-growth-settings.grow-while-despawned` both default to `false`; enabling either counts that absence when the mount returns, without loading chunks or scanning stored items. Riding pauses also retain partial progress.
- Hidden individual sizes default to ±10%, persist on horse and item, apply after growth, and are freshly rolled for offspring rather than inherited.
- Eleven configurable traits cover fire resistance/trails, slow falling, speed boosts, ice, knockback, invisibility, jump abilities, curse retaliation and undead transformation.
- Ambient trait particles track only loaded mounts with an enabled indicator trait. The particle task stops when none qualify, and ordinary particle ticks never scan all horses.
- Optional block speed effects, trample hits, rider buffs, particle/cooldown displays, item textures/lore layouts, MiniMessage and PlaceholderAPI integration.
- World blacklist/whitelist and per-action permissions. Ownership restriction for riding and legacy despawning is **disabled by default**; enable `settings.restrict-mounting-to-owner` to enforce it. Empty-item captures always check ownership; `betterhorses.bypass` permits capturing another player's mount and also exempts riding and live shears neutering ownership checks.
- Private empty-hand inspection and optional live shears neutering are available in both Standard and Folia.

## Neutering, inspection and size defaults

```yaml
horse-neutering:
  enabled: true
  shears-enabled: false

random-size-factor:
  enabled: true
  factor: 0.1
```

When global neutering is false, new neutering is blocked through commands, shears and newly created API/command items. `/horse neuter` is removed from routing, suggestions and generated help after reload. Previously neutered horses remain infertile.

Enable shears neutering, then sneak/right-click a tamed owned mount with main-hand shears. `betterhorses.neuter` is required; `betterhorses.bypass` permits another owner's mount. Normal durability, Unbreaking, unbreakable tools and Creative mode are respected; event cancellation prevents state, wear and feedback. Sneak/right-click with an empty main hand opens the private inspection card when `horse-inspection.enabled` and `betterhorses.inspect` allow it. Inspection is limited to tamed mounts by default; set `horse-inspection.only-tamed: false` to allow untamed mounts. See [Neutering](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/wiki/command_neuter) and [Configuration](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/wiki/config.yml#horse-inspection).

The size multiplier is omitted from item lore and inspection. Missing legacy values are initialized once; capture/respawn, restart and undead transformation preserve it. Changing the factor does not reroll existing data. Disabling sizing keeps stored values and stops applying its own variation while preserving unrelated external changes. See [Random size](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/wiki/Growth#individual-random-size).

## Commands

| Command | Permission | Notes |
| --- | --- | --- |
| `/horse spawn` | `betterhorses.spawn.command` | Restore main-hand horse item |
| `/horse despawn` | `betterhorses.despawn` | Store ridden mount; empty-item mode requires taming and checks ownership |
| `/horse neuter` | `betterhorses.neuter` | Permanent item neutering; registered only when enabled |
| `/horse info` | `betterhorses.info` | Also requires `debug.enabled` |
| `/horse reload` | `betterhorses.reload` | Operator default; console supported |
| `/horsecreate` | `betterhorses.create` | Operator default; player-only |

```text
/horsecreate <health> <speed> <jump> [gender] [name] [trait] [growth] [mounttype] [neutered]
/horsecreate 20 0.3 0.7 null null null null donkey null
```

All six optional arguments accept case-insensitive `null`, keeping their position and using the omitted default. Required numbers remain raw finite positive stats. Defaults are random gender, localized horse name, configured random trait selection, growth 10, horse type and not neutered. See [Command reference](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/wiki/command_horsecreate) and [Permissions](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/wiki/Permissions).

## Configuration and API

Edit `plugins/BetterHorses/config.yml` and `language.yml`, then `/horse reload`. See the complete [config reference](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/wiki/config.yml), [language reference](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/wiki/language.yml), [training](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/wiki/training), [growth](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/wiki/Growth), and [shader guide](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/wiki/postprocessing‐shaders). The obsolete `sand-slowness` setting is replaced by `settings.block-speed-effects`.

Changing either absence setting applies its current value when a mount returns. Existing timers are migrated once using their previous elapsed-time behavior because older versions did not record unloaded periods; subsequent growth uses the new settings.

Use `BetterHorse.setTrait(...)` for live trait changes so particle tracking updates immediately.

```java
ItemStack item = BetterHorsesAPI.createHorseItem(
        30.0, 0.25, 0.8, "female", "Daisy",
        player, null, false, "fireheart", false, 10,
        SupportedMountType.HORSE);
BetterHorse horse = BetterHorsesAPI.getBetterHorse(mount);
if (horse != null) {
    horse.setSpeed(0.3);
}
```

`getBetterHorse` returns a nullable direct wrapper. Creation has 12- and 13-argument overloads, with the last overload adding texture data. Synchronous entity/inventory operations require their owning thread on Folia. For custom spawns, use the cancellation-returning dispatcher and roll back before consuming the source when cancelled. Unified neuter events require item/entity target guards; trample events expose damage, knockback and cooldown overrides. The [API reference](https://github.com/Luis-GameDev/Minecraft-Better-Horses-Plugin/wiki/API) covers these contracts and shader refresh methods.

## Optional empty horse items

Set `empty-horse-items.enabled: true` to require a reusable empty container for capturing mounts. The feature is disabled by default, preserving the existing capture and spawn behavior.

With it enabled, `/horsecreate empty` gives one empty item to a player with `betterhorses.create`. A configurable shaped recipe is under `empty-horse-items.recipe`; the item uses the existing `settings.horse-item` material and texture settings. Names, lore, and feedback are configurable in `language.yml` and use the normal Adventure/PlaceholderAPI formatting pipeline.

Hold an empty item in the main hand when using `/horse despawn` or automatic sneak capture, or right-click a tamed mount with it. All empty-item captures require `betterhorses.despawn` and a tamed mount. Another player's mount cannot be captured without `betterhorses.bypass`, regardless of `settings.restrict-mounting-to-owner`; ownerless tamed mounts remain capturable. Bypass skips only ownership, retaining the other permissions and capture requirements. Capturing fills that held container; spawning a filled item returns one empty container to the hand. Stack remainders go to inventory or a dropped item; a cancelled exchange preserves the source. Existing stored chest-stack safeguards still apply.

`empty-horse-items.drop-on-death` defaults to true and drops one empty item when an enabled supported mount dies. Set it to false to disable that drop. Reload with `/horse reload` after changing settings or the recipe.

Plugins can call `BetterHorsesAPI.createEmptyHorseItem()` or `createEmptyHorseItem(player)` and identify containers with `isEmptyHorseItem(item)`. Creation returns null while the feature is disabled. Pass a player on their owning thread when player-specific PlaceholderAPI text is needed; the no-player overload is appropriate for global recipe/death output.
