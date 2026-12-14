package dev.skytrack.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Derives activity tags ("what is this item for?") from Hypixel's item JSON:
 * the museum category, requirements (slayer level, HOTM, dungeon floor, Kuudra...), and stats.
 */
public final class Tags {
    public static final String COMBAT = "Combat", SLAYER = "Slayer", DUNGEONS = "Dungeons", CRIMSON = "Crimson Isle",
            MINING = "Mining", FORAGING = "Foraging", FARMING = "Farming", FISHING = "Fishing", HUNTING = "Hunting", RIFT = "Rift";

    /** Display order for tags everywhere. */
    public static final List<String> ORDER = List.of(COMBAT, SLAYER, DUNGEONS, CRIMSON, MINING, FORAGING, FARMING, FISHING, HUNTING, RIFT);

    private Tags() {}

    static List<String> derive(JsonObject o, SkyblockItem.Museum museum) {
        Set<String> t = new LinkedHashSet<>();

        if (museum != null && museum.category() != null) {
            switch (museum.category()) {
                case "COMBAT" -> t.add(COMBAT);
                case "DUNGEONEERING" -> t.add(DUNGEONS);
                case "MINING" -> t.add(MINING);
                case "FORAGING" -> t.add(FORAGING);
                case "FARMING" -> t.add(FARMING);
                case "FISHING" -> t.add(FISHING);
                case "HUNTING" -> t.add(HUNTING);
                default -> {}
            }
        }

        if (o.has("dungeon_item") && o.get("dungeon_item").getAsBoolean()) t.add(DUNGEONS);

        if (o.get("requirements") != null && o.get("requirements").isJsonArray()) {
            for (JsonElement el : o.getAsJsonArray("requirements")) {
                if (!(el instanceof JsonObject req) || !req.has("type")) continue;
                switch (req.get("type").getAsString()) {
                    case "SLAYER" -> t.add(SLAYER);
                    case "DUNGEON_TIER", "DUNGEON_SKILL", "DUNGEON_BOSS_COLLECTION" -> t.add(DUNGEONS);
                    case "KUUDRA_COMPLETION", "CRIMSON_ISLE_REPUTATION" -> t.add(CRIMSON);
                    case "HEART_OF_THE_MOUNTAIN" -> t.add(MINING);
                    case "GARDEN_LEVEL" -> t.add(FARMING);
                    case "TROPHY_FISHING" -> t.add(FISHING);
                    case "SKILL" -> {
                        String skill = req.has("skill") ? req.get("skill").getAsString() : "";
                        switch (skill) {
                            case "MINING" -> t.add(MINING);
                            case "FARMING" -> t.add(FARMING);
                            case "FISHING" -> t.add(FISHING);
                            case "FORAGING" -> t.add(FORAGING);
                            case "COMBAT" -> t.add(COMBAT);
                            default -> {}
                        }
                    }
                    default -> {}
                }
            }
        }

        if (o.get("stats") instanceof JsonObject stats) {
            for (String key : stats.keySet()) {
                String k = key.toLowerCase(Locale.ROOT);
                if (k.startsWith("rift_")) t.add(RIFT);
                switch (k) {
                    case "mining_speed", "mining_fortune", "breaking_power", "gemstone_fortune", "pristine" -> t.add(MINING);
                    case "farming_fortune", "bonus_pest_chance" -> t.add(FARMING);
                    case "foraging_fortune", "sweep" -> t.add(FORAGING);
                    case "sea_creature_chance", "fishing_speed", "trophy_fish_chance", "treasure_chance" -> t.add(FISHING);
                    default -> {}
                }
            }
        }

        List<String> out = new ArrayList<>(t);
        out.sort((a, b) -> Integer.compare(ORDER.indexOf(a), ORDER.indexOf(b)));
        return List.copyOf(out);
    }
}
