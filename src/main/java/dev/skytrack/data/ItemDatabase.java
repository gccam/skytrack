package dev.skytrack.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

/**
 * Loads every SkyBlock item from Hypixel's keyless resources endpoint and caches it on disk.
 * Loading runs off the render thread; the GUI reads {@link #status()} and {@link #all()}.
 */
public final class ItemDatabase {
    private static final Logger LOG = LoggerFactory.getLogger("skytrack");
    private static final String ITEMS_URL = "https://api.hypixel.net/v2/resources/skyblock/items";
    private static final Duration CACHE_MAX_AGE = Duration.ofHours(24);
    private static final Pattern COLOR_CODES = Pattern.compile("§.");
    private static final Pattern PLACEHOLDERS = Pattern.compile("%%[a-z_]+%%");

    private static volatile Map<String, SkyblockItem> items = Map.of();
    private static volatile Map<String, JsonObject> raw = Map.of();
    private static volatile String status = "Not loaded";

    private ItemDatabase() {}

    public static String status() { return status; }

    public static Collection<SkyblockItem> all() { return items.values(); }

    public static Optional<SkyblockItem> get(String id) { return Optional.ofNullable(items.get(id)); }

    /** The item's full JSON from the API (stats, requirements, gemstone slots, upgrade costs...), or null. Read-only. */
    public static JsonObject raw(String id) { return raw.get(id); }

    /** Case-insensitive search on name and ID, sorted by name. */
    public static List<SkyblockItem> search(String query) {
        return search(query, i -> true);
    }

    /** Like {@link #search(String)}, keeping only items that pass {@code filter}. */
    public static List<SkyblockItem> search(String query, java.util.function.Predicate<SkyblockItem> filter) {
        String q = query.toLowerCase(Locale.ROOT).trim();
        return items.values().stream()
                .filter(filter)
                .filter(i -> q.isEmpty()
                        || i.name().toLowerCase(Locale.ROOT).contains(q)
                        || i.id().toLowerCase(Locale.ROOT).contains(q))
                .sorted(Comparator.comparing(SkyblockItem::sortKey))
                .toList();
    }

    public static CompletableFuture<Void> loadAsync() {
        return CompletableFuture.runAsync(ItemDatabase::load);
    }

    private static Path cacheFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("skytrack").resolve("items.json");
    }

    private static void load() {
        Path cache = cacheFile();
        try {
            boolean fresh = Files.exists(cache)
                    && Files.getLastModifiedTime(cache).toInstant().isAfter(Instant.now().minus(CACHE_MAX_AGE));
            if (!fresh) {
                status = "Downloading items...";
                download(cache);
            }
        } catch (Exception e) {
            LOG.warn("SkyTrack: item download failed, falling back to cache", e);
        }

        try {
            if (!Files.exists(cache)) {
                status = "No item data (offline and no cache)";
                return;
            }
            JsonObject root = JsonParser.parseString(Files.readString(cache)).getAsJsonObject();
            Map<String, JsonObject> rawMap = new HashMap<>();
            for (JsonElement el : root.getAsJsonArray("items")) {
                JsonObject o = el.getAsJsonObject();
                if (o.has("id")) rawMap.put(o.get("id").getAsString(), o);
            }
            raw = Map.copyOf(rawMap);
            items = parse(root);
            status = items.size() + " items";
            LOG.info("SkyTrack: loaded {} items", items.size());
        } catch (Exception e) {
            status = "Failed to read item data";
            LOG.error("SkyTrack: could not parse item cache", e);
        }
    }

    private static void download(Path cache) throws Exception {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(ITEMS_URL))
                .header("User-Agent", "SkyTrack-Mod")
                .timeout(Duration.ofSeconds(30))
                .GET().build();
        HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + res.statusCode());
        }
        Files.createDirectories(cache.getParent());
        Files.writeString(cache, res.body());
    }

    private static Map<String, SkyblockItem> parse(JsonObject root) {
        JsonArray arr = root.getAsJsonArray("items");
        Map<String, SkyblockItem> map = new HashMap<>(arr.size() * 2);
        for (JsonElement el : arr) {
            JsonObject o = el.getAsJsonObject();
            String id = str(o, "id");
            if (id == null) continue;
            String rawName = str(o, "name");
            String name = rawName == null ? id : cleanName(rawName);
            String tier = str(o, "tier");

            String skinValue = null, skinSignature = null;
            if (o.get("skin") instanceof JsonObject skin) {
                skinValue = str(skin, "value");
                skinSignature = str(skin, "signature");
            }

            boolean hidden = "UNOBTAINABLE".equals(tier)
                    || name.contains("Preview")
                    || (rawName != null && rawName.contains("%%"));

            SkyblockItem.Museum museum = parseMuseum(o);

            map.put(id, new SkyblockItem(
                    id, name, tier, str(o, "category"), str(o, "material"),
                    o.has("durability") ? o.get("durability").getAsInt() : 0,
                    skinValue, skinSignature,
                    parseColor(str(o, "color")),
                    o.has("glowing") && o.get("glowing").getAsBoolean(),
                    str(o, "item_model"),
                    o.has("npc_sell_price") ? o.get("npc_sell_price").getAsDouble() : 0,
                    hidden,
                    museum,
                    Tags.derive(o, museum),
                    slayerBosses(o)));
        }
        return Map.copyOf(map);
    }

    /** Boss types from SLAYER requirements, e.g. ["zombie"]. */
    private static List<String> slayerBosses(JsonObject o) {
        if (o.get("requirements") == null || !o.get("requirements").isJsonArray()) return List.of();
        List<String> out = new ArrayList<>();
        for (JsonElement el : o.getAsJsonArray("requirements")) {
            if (el instanceof JsonObject req && "SLAYER".equals(str(req, "type"))) {
                String boss = str(req, "slayer_boss_type");
                if (boss != null && !out.contains(boss)) out.add(boss);
            }
        }
        return List.copyOf(out);
    }

    /** Reads "museum_data": category, game stage, armor-set key, and the upgrade ("parent") link. */
    private static SkyblockItem.Museum parseMuseum(JsonObject o) {
        if (!(o.get("museum_data") instanceof JsonObject md)) return null;
        String armorSet = null;
        if (md.get("armor_set_donation_xp") instanceof JsonObject sets && !sets.isEmpty()) {
            armorSet = sets.keySet().iterator().next();
        }
        String from = null, to = null;
        if (md.get("parent") instanceof JsonObject parent && !parent.isEmpty()) {
            var link = parent.entrySet().iterator().next();
            from = link.getKey();
            to = link.getValue().isJsonNull() ? null : link.getValue().getAsString();
        }
        return new SkyblockItem.Museum(str(md, "category"), str(md, "game_stage"), armorSet, from, to);
    }

    /** Strips Minecraft § codes and Hypixel's %%color%% placeholders. */
    private static String cleanName(String raw) {
        String s = COLOR_CODES.matcher(raw).replaceAll("");
        return PLACEHOLDERS.matcher(s).replaceAll("").trim();
    }

    /** "139,0,0" -> 0x8B0000, or -1. */
    private static int parseColor(String s) {
        if (s == null) return -1;
        String[] p = s.split(",");
        if (p.length != 3) return -1;
        try {
            return (Integer.parseInt(p[0].trim()) << 16) | (Integer.parseInt(p[1].trim()) << 8) | Integer.parseInt(p[2].trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }
}
