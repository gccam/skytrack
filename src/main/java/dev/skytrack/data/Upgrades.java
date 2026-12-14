package dev.skytrack.data;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Which items are better versions of which, so owning or donating an upgrade covers the lower tiers:
 * <ul>
 *   <li>Accessory families (Talisman → Ring → Artifact → Relic) from the NEU repo's
 *       {@code constants/misc.json → talisman_upgrades}, cached for a day.</li>
 *   <li>Museum upgrade links ({@code museum_data.parent}) from the Hypixel item data.</li>
 * </ul>
 * Keys are item IDs, or {@code "set:<KEY>"} for museum armor sets (the same keys as {@link Catalog.Entry#key()}).
 */
public final class Upgrades {
    private static final String URL =
            "https://raw.githubusercontent.com/NotEnoughUpdates/NotEnoughUpdates-REPO/master/constants/misc.json";
    private static final Logger LOG = LoggerFactory.getLogger("skytrack");
    private static final long MAX_AGE_MS = 24L * 60 * 60 * 1000;

    /** Accessory ID → IDs of accessories that replace it. */
    private static volatile Map<String, List<String>> talismans = Map.of();
    /** Museum unit key → the unit key one step better. */
    private static Map<String, String> museumNext = Map.of();
    /** Armor-set key ("set:X") → its piece IDs. */
    private static Map<String, List<String>> setPieces = Map.of();
    private static int builtFrom = -1;

    private Upgrades() {}

    /** Every better version of {@code key}, nearest first. */
    public static synchronized List<String> better(String key) {
        rebuildMuseum();
        // Museum chain first (key, its upgrade, that one's upgrade...), then each member's accessory upgrades.
        Set<String> chain = new LinkedHashSet<>();
        chain.add(key);
        String cur = key;
        while (museumNext.containsKey(cur) && chain.add(museumNext.get(cur))) cur = museumNext.get(cur);
        Set<String> out = new LinkedHashSet<>(chain);
        // Accessory families (all tiers above, NEU list + name families), see Accessories.
        for (String k : chain) out.addAll(Accessories.better(k));
        out.remove(key);
        return List.copyOf(out);
    }

    /** Changes when the accessory families load, for UI caches. */
    public static int version() { return talismans.size(); }

    /** NEU's raw accessory ID → the accessories that replace it. */
    static Map<String, List<String>> talismanUpgrades() { return talismans; }

    /** Item IDs a key stands for: the pieces of an armor set, or the item itself. */
    public static synchronized List<String> pieceIds(String key) {
        rebuildMuseum();
        return key.startsWith("set:") ? setPieces.getOrDefault(key, List.of()) : List.of(key);
    }

    private static void rebuildMuseum() {
        int size = ItemDatabase.all().size();
        if (size == builtFrom) return;
        Map<String, String> next = new HashMap<>();
        Map<String, List<String>> sets = new HashMap<>();
        for (SkyblockItem item : ItemDatabase.all()) {
            SkyblockItem.Museum m = item.museum();
            if (m == null) continue;
            String unit = m.armorSet() != null ? "set:" + m.armorSet() : item.id();
            if (m.armorSet() != null) sets.computeIfAbsent(unit, k -> new ArrayList<>()).add(item.id());
            if (m.parentFrom() != null && m.parentTo() != null) {
                boolean setLink = m.armorSet() != null && m.parentFrom().equals(m.armorSet());
                next.put(unit, setLink ? "set:" + m.parentTo() : m.parentTo());
            }
        }
        museumNext = next;
        setPieces = sets;
        builtFrom = size;
    }

    // ------------------------------------------------------------ accessory families

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("skytrack").resolve("talisman_upgrades.json");
    }

    /** Loads the cached accessory families, then refreshes them in the background if over a day old. */
    public static void loadAsync() {
        CompletableFuture.runAsync(() -> {
            Path f = file();
            boolean fresh = false;
            try {
                if (Files.exists(f)) {
                    talismans = parse(JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject());
                    fresh = System.currentTimeMillis() - Files.getLastModifiedTime(f).toMillis() < MAX_AGE_MS;
                }
            } catch (Exception e) {
                LOG.warn("SkyTrack: bad talisman_upgrades cache: {}", e.toString());
            }
            if (fresh) return;
            try {
                JsonObject misc = Http.getJson(URL);
                if (misc.get("talisman_upgrades") instanceof JsonObject t) {
                    talismans = parse(t);
                    Files.createDirectories(f.getParent());
                    Files.writeString(f, new Gson().toJson(t), StandardCharsets.UTF_8);
                    LOG.info("SkyTrack: loaded {} accessory upgrade families", talismans.size());
                }
            } catch (Exception e) {
                LOG.warn("SkyTrack: couldn't load accessory upgrades: {}", e.toString());
            }
        });
    }

    private static Map<String, List<String>> parse(JsonObject o) {
        Map<String, List<String>> out = new HashMap<>();
        for (var e : o.entrySet()) {
            if (!(e.getValue() instanceof JsonArray a)) continue;
            List<String> ids = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (JsonElement el : a) if (el.isJsonPrimitive() && seen.add(el.getAsString())) ids.add(el.getAsString());
            out.put(e.getKey(), List.copyOf(ids));
        }
        return Map.copyOf(out);
    }
}
