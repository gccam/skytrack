# SkyTrack

A Hypixel SkyBlock companion for Minecraft 26.2 (Fabric, client-side only).
Press **K** in game to open it.

SkyTrack **only displays information**: Hypixel's public API data and your own profile.
It never clicks, moves, sends chat or performs any in-game action for you.

## Features

- **Items:** a searchable database of every museum item, with rarity, type, tags, upgrade paths,
  stats, in-game tooltips, star costs and filters (type, rarity, activity, slayer, game stage).
- **Museum:** see which items you've donated (upgrades count for their lower tiers), with a progress bar
  and Donated / Not donated filters.
- **Accessories:** every accessory, which ones you own or have covered by an upgrade, which are
  recombobulated, your unique-accessory count and estimated magical power.
- **Cheapest MP:** the cheapest ways to raise your magical power, in coins per MP, using auction
  house and bazaar prices (including crafting from bazaar ingredients and recombobulators).
- **Prices:** lowest BIN, bazaar buy/sell and a full craft-cost breakdown on every item.
- **Skills and slayers:** items grouped by game stage for Mining, Foraging, Combat and Fishing, and by
  required slayer level for all six slayer bosses.

## Install

Requires Minecraft **26.2**, Java 25 and:

- [Fabric Loader](https://fabricmc.net/use/) 0.19.5 or newer
- [Fabric API](https://modrinth.com/mod/fabric-api)
- [Fabric Language Kotlin](https://modrinth.com/mod/fabric-language-kotlin)

Put `skytrack-<version>.jar` and those mods in your `mods` folder. GuiLib is already included.

### Linking your SkyBlock profile (optional)

Owned items, museum donations and accessories need a Hypixel API key, which you get from the
[Hypixel Developer Dashboard](https://developer.hypixel.net). Paste it in **SkyTrack → Settings**.

- Use **your own** key. Never share it: it's stored only on your computer
  (`config/skytrack/settings.json`) and is sent only to `api.hypixel.net`.
- Everything else (items, prices) works without a key.

## Building

```
./gradlew build        # jar in build/libs/
./gradlew runClient    # dev client
```

Stack: Fabric Loom 1.17, Fabric Loader 0.19.5, Fabric API 0.161.0+26.2, Kotlin 2.4, Java 25, Gradle 9.5.1.
The UI is written in Kotlin with SBO GuiLib (`src/main/kotlin`), the data layer in Java (`src/main/java`).

## Credits

- **[SBO GuiLib](https://github.com/SkyblockOverhaul)** by the SkyblockOverhaul team: the UI framework.
  Bundled unmodified under the **GNU LGPL v3.0**. See `licenses/` and the note at the end of `LICENSE`.
- **[Hypixel Public API](https://api.hypixel.net)**: items, bazaar, auctions, profiles and museum data.
- **[NotEnoughUpdates repository](https://github.com/NotEnoughUpdates/NotEnoughUpdates-REPO)**: item
  tooltips, crafting recipes and accessory upgrade lists.
- **[Fabric](https://fabricmc.net)** and **Fabric Language Kotlin**.
- Layout inspired by AlecaFrame.

SkyTrack is a fan project. It is not affiliated with or endorsed by Hypixel Inc., Mojang Studios,
Microsoft, AlecaFrame or the NotEnoughUpdates team.

## License

SkyTrack is released under the [MIT License](LICENSE). The bundled GuiLib keeps its own license (LGPL-3.0).
