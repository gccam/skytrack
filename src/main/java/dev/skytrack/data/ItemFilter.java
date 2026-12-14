package dev.skytrack.data;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Filter choices for one tab. Within a section any selected value matches (OR);
 * across sections all must match (AND). An empty section doesn't filter.
 */
public final class ItemFilter {
    public static final List<String> GROUPS = List.of("Weapons", "Armor", "Equipment", "Tools", "Accessories", "Pets", "Other");
    public static final List<String> STAGES = List.of("STARTER", "AMATEUR", "SKILLED", "INTERMEDIATE", "EXPERT", "PROFESSIONAL", "MASTER");
    public static final List<String> SLAYERS = List.of("zombie", "spider", "wolf", "enderman", "blaze", "vampire");

    public final Set<String> groups = new LinkedHashSet<>();
    public final Set<String> rarities = new LinkedHashSet<>();
    public final Set<String> activities = new LinkedHashSet<>();
    public final Set<String> slayers = new LinkedHashSet<>();
    public final Set<String> stages = new LinkedHashSet<>();
    /** From synced player data: "owned", "missing", "donated", "not_donated". */
    public final Set<String> collection = new LinkedHashSet<>();

    public static final List<String> COLLECTION = List.of("owned", "missing", "donated", "not_donated");

    public static String collectionLabel(String v) {
        return switch (v) {
            case "owned" -> "Owned";
            case "missing" -> "Missing";
            case "donated" -> "Donated";
            default -> "Not donated";
        };
    }

    public int count() {
        return groups.size() + rarities.size() + activities.size() + slayers.size() + stages.size() + collection.size();
    }

    public void clear() {
        groups.clear();
        rarities.clear();
        activities.clear();
        slayers.clear();
        stages.clear();
        collection.clear();
    }

    /** Fingerprint of the current choices, for caching filtered results. Includes the sync time. */
    public String key() {
        return groups + "|" + rarities + "|" + activities + "|" + slayers + "|" + stages + "|" + collection
                + (collection.isEmpty() ? "" : "@" + PlayerData.syncedAt() + "/" + Upgrades.version());
    }

    private boolean testCollection(Catalog.Entry e) {
        if (collection.isEmpty() || !PlayerData.hasData()) return true;
        boolean owned = PlayerData.ownsOrUpgraded(e);
        boolean donated = PlayerData.donated(e);
        for (String c : collection) {
            boolean ok = switch (c) {
                case "owned" -> owned;
                case "missing" -> !owned && !donated;
                case "donated" -> donated;
                default -> !donated;
            };
            if (ok) return true;
        }
        return false;
    }

    public boolean test(Catalog.Entry e) {
        return (groups.isEmpty() || groups.contains(e.group()))
                && (rarities.isEmpty() || rarities.contains(e.tier()))
                && (activities.isEmpty() || e.tags().stream().anyMatch(activities::contains))
                && (slayers.isEmpty() || e.slayers().stream().anyMatch(slayers::contains))
                && (stages.isEmpty() || (e.gameStage() != null && stages.contains(e.gameStage())))
                && testCollection(e);
    }

    /** Broad type group for a Hypixel item category. */
    public static String groupOf(String category) {
        if (category == null) return "Other";
        return switch (category) {
            case "SWORD", "LONGSWORD", "BOW", "WAND", "GAUNTLET" -> "Weapons";
            case "HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS" -> "Armor";
            case "NECKLACE", "CLOAK", "BELT", "GLOVES", "BRACELET" -> "Equipment";
            case "PICKAXE", "AXE", "SPADE", "DRILL", "FARMING_TOOL", "FISHING_ROD", "CHISEL", "SHEARS",
                 "VACUUM", "WATERING_CAN", "LASSO", "FISHING_NET" -> "Tools";
            case "ACCESSORY" -> "Accessories";
            case "PET_ITEM", "PET" -> "Pets";
            default -> "Other";
        };
    }
}
