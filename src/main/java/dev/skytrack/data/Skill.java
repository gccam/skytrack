package dev.skytrack.data;

/**
 * Main SkyBlock skills that get their own progression section.
 * Check this list against https://api.hypixel.net/v2/resources/skyblock/skills
 * and add or remove skills to match the game.
 */
public enum Skill {
    FARMING("Farming"),
    MINING("Mining"),
    COMBAT("Combat"),
    FORAGING("Foraging"),
    FISHING("Fishing"),
    ENCHANTING("Enchanting"),
    ALCHEMY("Alchemy"),
    TAMING("Taming"),
    CARPENTRY("Carpentry");

    private final String displayName;

    Skill(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }

    /** File name of this skill's progression JSON under assets/skytrack/progression/. */
    public String fileName() {
        return name().toLowerCase() + ".json";
    }
}
