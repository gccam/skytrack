package dev.skytrack.data;

import java.util.List;
import java.util.Locale;

/**
 * One entry from Hypixel's public items resource.
 * Fields not copied here (full stats, requirements...) stay in the raw JSON cache.
 *
 * @param material        legacy 1.8 Bukkit material name, e.g. "SKULL_ITEM", "INK_SACK"
 * @param durability      1.8 data value that picks a variant of the material (dye color, wool color...), 0 if absent
 * @param skinValue       base64 texture property for player heads, or null
 * @param color           leather dye color as 0xRRGGBB, or -1
 * @param itemModel       Hypixel resource-pack model id (e.g. "hypixel_skyblock:item/..."), or null
 * @param npcSellPrice    coins an NPC pays for one, or 0 if it can't be sold
 * @param hiddenByDefault admin/preview/unobtainable entries that most players never want to see
 * @param museum          museum info, or null if the item can't be donated
 * @param tags            activity tags ("Combat", "Slayer", "Mining"...), in {@link Tags#ORDER} order
 * @param slayerBosses    slayer boss types this item requires a level in ("zombie", "spider"...)
 */
public record SkyblockItem(
        String id,
        String name,
        String tier,
        String category,
        String material,
        int durability,
        String skinValue,
        String skinSignature,
        int color,
        boolean glowing,
        String itemModel,
        double npcSellPrice,
        boolean hiddenByDefault,
        Museum museum,
        List<String> tags,
        List<String> slayerBosses
) {
    /** Hypixel slayer boss type -> the boss's name, as players know it. */
    public static String slayerName(String bossType) {
        return switch (bossType) {
            case "zombie" -> "Revenant";
            case "spider" -> "Tarantula";
            case "wolf" -> "Sven";
            case "enderman" -> "Voidgloom";
            case "blaze" -> "Inferno";
            case "vampire" -> "Riftstalker";
            default -> bossType;
        };
    }

    /**
     * Museum data. {@code armorSet} is the set key (e.g. "ANGLER") for armor-set pieces.
     * {@code parentFrom -> parentTo} is the upgrade link: an item id or set key, pointing at the better version.
     */
    public record Museum(String category, String gameStage, String armorSet, String parentFrom, String parentTo) {}

    public static final List<String> TIERS = List.of(
            "COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC", "DIVINE", "SPECIAL", "VERY_SPECIAL", "SUPREME", "UNOBTAINABLE");

    /** Name used for sorting: lowercased, with leading quotes/symbols dropped so "Fragranced" sorts under F. */
    public String sortKey() {
        return sortKey(name);
    }

    public static String sortKey(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        int i = 0;
        while (i < n.length() && !Character.isLetterOrDigit(n.charAt(i))) i++;
        return n.substring(i);
    }

    /** Rarity, with Hypixel's missing tier treated as COMMON. */
    public String tierOrCommon() {
        return tier == null || tier.isEmpty() ? "COMMON" : tier;
    }

    public int tierRank() {
        return Math.max(0, TIERS.indexOf(tierOrCommon()));
    }

    public int tierColor() {
        return tierColor(tierOrCommon());
    }

    /** ARGB text color for a rarity (Minecraft's rarity colors, slightly brightened for a dark UI). */
    public static int tierColor(String tier) {
        return switch (tier) {
            case "UNCOMMON" -> 0xFF55FF55;
            case "RARE" -> 0xFF5599FF;
            case "EPIC" -> 0xFFC34DFF;
            case "LEGENDARY" -> 0xFFFFAA00;
            case "MYTHIC" -> 0xFFFF55FF;
            case "DIVINE" -> 0xFF55FFFF;
            case "SPECIAL", "VERY_SPECIAL" -> 0xFFFF5555;
            case "SUPREME", "UNOBTAINABLE" -> 0xFFCC2222;
            default -> 0xFFE6E8EE;
        };
    }
}
