# SkyTrack

An Alecaframe-style companion for Hypixel SkyBlock, built as a client-only Fabric mod for Minecraft 26.2.
Press **K** in game to open it. It has two parts:
- **Items:** a searchable database of every SkyBlock item, colored by rarity.
- **Skill tabs:** item progression stages for each main skill.

## Stack

| Piece | Version |
|---|---|
| Minecraft | 26.2 (unobfuscated, Mojang names) |
| Fabric Loader | 0.19.3+ |
| Fabric Loom | 1.17 (`net.fabricmc.fabric-loom`, no mappings line) |
| Fabric API | 0.154.0+26.2 or newer |
| Gradle | 9.5.1 |
| Java | 25 |

Get current versions at https://fabricmc.net/develop (pick 26.2) and update `gradle.properties` to match.

## Layout

```
skytrack/
├── build.gradle / settings.gradle / gradle.properties
├── gradle/wrapper/gradle-wrapper.properties
└── src/main/
    ├── java/dev/skytrack/
    │   ├── SkyTrackClient.java        hotkey + startup loading
    │   ├── data/
    │   │   ├── ItemDatabase.java      downloads, caches, and searches the Hypixel item list
    │   │   ├── SkyblockItem.java      one item (id, name, tier, category, material)
    │   │   ├── Skill.java             the skill tabs
    │   │   └── Progression.java       reads progression/*.json
    │   └── gui/SkyTrackScreen.java    the in-game window
    └── resources/
        ├── fabric.mod.json
        └── assets/skytrack/
            ├── lang/en_us.json
            └── progression/<skill>.json   your curated item paths
```

Item data comes from `https://api.hypixel.net/v2/resources/skyblock/items`, which needs no API key.
It's cached at `config/skytrack/items.json` and refreshed every 24 hours.

## First-time setup

1. Install **JDK 25** (Temurin is a good choice) and **IntelliJ IDEA Community**, plus the *Minecraft Development* plugin.
2. Open the `skytrack` folder in IntelliJ as a Gradle project.
3. This zip has no Gradle wrapper jar. Generate one with `gradle wrapper --gradle-version 9.5.1`. If you don't have Gradle installed, generate a blank 26.2 project at https://fabricmc.net/develop/template and copy its `gradlew`, `gradlew.bat` and `gradle/wrapper/gradle-wrapper.jar` into this folder.
4. Run `./gradlew genSources`, then `./gradlew runClient`.
5. Join Hypixel (or a singleplayer world) and press **K**.

## Development assignments

Work through these in order. Each one ends with something you can see in game.

**1. Get it building (expect 1 evening).**
Run `runClient` and fix any compile errors. The code follows the 26.2 Fabric docs, but a few names may differ in your exact versions, so check these first:
`KeyMappingHelper` (package), `GuiGraphicsExtractor.fill`, `EditBox`, `rebuildWidgets`, `mouseScrolled`.
IntelliJ's autocomplete on the decompiled sources is the fastest way to find the right names.
Done when: K opens the window and the Items tab shows a number of items.

**2. Get to know the item data.**
Open `config/skytrack/items.json` and look at a few items, such as a weapon, a tool and an armor piece.
Write down which fields matter for progression: `category`, `tier`, `requirements`, `stats`, `npc_sell_price`.
Add the useful ones to `SkyblockItem`.
Done when: hovering an item row shows its stats in a tooltip.

**3. Add filters to the Items tab.**
Add a category dropdown (SWORD, PICKAXE, HOE, HELMET…) and a rarity filter next to the search bar.
Done when: you can show "all LEGENDARY swords".

**4. Fill in one skill path.**
Pick the skill you know best (Farming is a good start) and fill `progression/farming.json` with real item IDs for each stage.
Unknown IDs show in red, which helps you catch typos.
Done when: the Farming tab shows a full path with no red lines.

**5. Show item icons.**
Each item has a `material` field (and `skin` for player heads). Render the vanilla item next to each row.
Done when: rows show icons.

**6. Track what you own (the Alecaframe part).**
Read the player's inventory and the SkyBlock item ID from each stack's custom data (`ExtraAttributes.id`), then mark progression items as owned or missing.
Done when: owned items show a green check.

Later ideas: Bazaar/AH prices (`/v2/skyblock/bazaar` needs no key), a "next upgrade" suggestion per skill, and an armor set tab.

## Hypixel rules

Keep the mod to information display only. Reading public API data and your own inventory is the kind of thing allowed QoL mods (Skyblocker, Firmament) do.
Don't automate any in-game actions. Check Hypixel's allowed-modifications policy before you share the mod.
