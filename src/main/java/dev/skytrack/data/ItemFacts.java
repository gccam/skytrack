package dev.skytrack.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Readable facts from an item's raw API JSON, for the detail page. */
public final class ItemFacts {
    /** One stat line, e.g. ("Strength", 150, 0xFFFF5555). */
    public record Stat(String name, double value, int color) {}

    private ItemFacts() {}

    public static List<Stat> stats(String id) {
        JsonObject o = ItemDatabase.raw(id);
        List<Stat> out = new ArrayList<>();
        if (o == null || !(o.get("stats") instanceof JsonObject stats)) return out;
        for (var e : stats.entrySet()) {
            if (!e.getValue().isJsonPrimitive()) continue;
            String key = e.getKey().toUpperCase(Locale.ROOT);
            out.add(new Stat(statName(key), e.getValue().getAsDouble(), statColor(key)));
        }
        return out;
    }

    public static String statName(String key) {
        return switch (key) {
            case "WALK_SPEED" -> "Speed";
            case "CRITICAL_CHANCE" -> "Crit Chance";
            case "CRITICAL_DAMAGE" -> "Crit Damage";
            case "WEAPON_ABILITY_DAMAGE" -> "Ability Damage";
            case "ABILITY_DAMAGE_PERCENT" -> "Ability Damage %";
            default -> Catalog.pretty(key);
        };
    }

    private static int statColor(String key) {
        if (key.startsWith("RIFT_")) return 0xFFFF55FF;
        return switch (key) {
            case "DAMAGE", "STRENGTH", "FEROCITY", "HEALTH", "WEAPON_ABILITY_DAMAGE", "ABILITY_DAMAGE_PERCENT" -> 0xFFFF5555;
            case "DEFENSE", "TRUE_DEFENSE" -> 0xFF55FF55;
            case "CRITICAL_CHANCE", "CRITICAL_DAMAGE" -> 0xFF5599FF;
            case "INTELLIGENCE", "SEA_CREATURE_CHANCE", "FISHING_SPEED", "MAGIC_FIND" -> 0xFF55FFFF;
            case "MINING_SPEED", "MINING_FORTUNE", "FARMING_FORTUNE", "FORAGING_FORTUNE", "BREAKING_POWER",
                 "GEMSTONE_FORTUNE", "BLOCK_FORTUNE", "PRISTINE" -> 0xFFFFAA00;
            case "ATTACK_SPEED" -> 0xFFFFFF55;
            default -> 0xFFEDEFF7;
        };
    }

    /** Requirements as readable lines, e.g. "Revenant Slayer 5", "Catacombs Floor 7". */
    public static List<String> requirements(String id) {
        JsonObject o = ItemDatabase.raw(id);
        List<String> out = new ArrayList<>();
        if (o == null || !(o.get("requirements") instanceof JsonArray reqs)) return out;
        for (JsonElement el : reqs) {
            if (el instanceof JsonObject r) out.add(requirement(r));
        }
        return out;
    }

    private static String requirement(JsonObject r) {
        String type = str(r, "type");
        if (type == null) return "?";
        return switch (type) {
            case "SKILL" -> Catalog.pretty(str(r, "skill")) + " Skill " + num(r, "level");
            case "SLAYER" -> SkyblockItem.slayerName(str(r, "slayer_boss_type")) + " Slayer " + num(r, "level");
            case "DUNGEON_TIER" -> ("MASTER_CATACOMBS".equals(str(r, "dungeon_type")) ? "Master Mode Floor " : "Catacombs Floor ") + num(r, "tier");
            case "DUNGEON_SKILL" -> "Catacombs Level " + num(r, "level");
            case "HEART_OF_THE_MOUNTAIN" -> "Heart of the Mountain Tier " + num(r, "tier");
            case "COLLECTION" -> Catalog.pretty(str(r, "collection")) + " Collection " + num(r, "tier");
            case "GARDEN_LEVEL" -> "Garden Level " + num(r, "level");
            default -> {
                // Generic: "Kuudra Completion: Hot" from whatever simple fields it has.
                List<String> parts = new ArrayList<>();
                for (var e : r.entrySet()) {
                    if (!e.getKey().equals("type") && e.getValue().isJsonPrimitive()) {
                        String v = e.getValue().getAsString();
                        parts.add(v.matches("[A-Z_]+") ? Catalog.pretty(v) : v);
                    }
                }
                yield Catalog.pretty(type) + (parts.isEmpty() ? "" : ": " + String.join(", ", parts));
            }
        };
    }

    /** The slayer level this item needs for {@code boss} ("zombie", "spider"...), or 0 if none. */
    public static int slayerLevel(String id, String boss) {
        JsonObject o = ItemDatabase.raw(id);
        if (o == null || !(o.get("requirements") instanceof JsonArray reqs)) return 0;
        for (JsonElement el : reqs) {
            if (el instanceof JsonObject r && "SLAYER".equals(str(r, "type")) && boss.equals(str(r, "slayer_boss_type"))
                    && r.get("level") != null && r.get("level").isJsonPrimitive()) {
                return r.get("level").getAsInt();
            }
        }
        return 0;
    }

    /** Gemstone slot types, e.g. ["Sapphire", "Combat"]. */
    public static List<String> gemstoneSlots(String id) {
        JsonObject o = ItemDatabase.raw(id);
        List<String> out = new ArrayList<>();
        if (o == null || !(o.get("gemstone_slots") instanceof JsonArray slots)) return out;
        for (JsonElement el : slots) {
            if (el instanceof JsonObject s && s.has("slot_type")) out.add(Catalog.pretty(s.get("slot_type").getAsString()));
        }
        return out;
    }

    /** Number of star upgrades (dungeon stars / essence upgrades). */
    public static int starCount(String id) {
        JsonObject o = ItemDatabase.raw(id);
        return o != null && o.get("upgrade_costs") instanceof JsonArray a ? a.size() : 0;
    }

    /** Total cost of all star upgrades: "Wither Essence" -> 3350, "Coins" -> ..., item names -> amounts. */
    public static Map<String, Long> starCosts(String id) {
        JsonObject o = ItemDatabase.raw(id);
        Map<String, Long> out = new LinkedHashMap<>();
        if (o == null || !(o.get("upgrade_costs") instanceof JsonArray tiers)) return out;
        for (JsonElement tier : tiers) {
            if (!tier.isJsonArray()) continue;
            for (JsonElement el : tier.getAsJsonArray()) {
                if (!(el instanceof JsonObject c)) continue;
                String type = str(c, "type");
                String name;
                long amount;
                if ("ESSENCE".equals(type)) {
                    name = Catalog.pretty(str(c, "essence_type")) + " Essence";
                    amount = c.has("amount") ? c.get("amount").getAsLong() : 0;
                } else if ("COINS".equals(type)) {
                    name = "Coins";
                    amount = c.has("coins") ? c.get("coins").getAsLong() : 0;
                } else if ("ITEM".equals(type)) {
                    String itemId = str(c, "item_id");
                    name = ItemDatabase.get(itemId).map(SkyblockItem::name).orElse(itemId);
                    amount = c.has("amount") ? c.get("amount").getAsLong() : 1;
                } else {
                    continue;
                }
                out.merge(name, amount, Long::sum);
            }
        }
        return out;
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() || !e.isJsonPrimitive() ? null : e.getAsString();
    }

    private static String num(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || !e.isJsonPrimitive() ? "?" : e.getAsString();
    }
}
