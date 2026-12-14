package dev.skytrack.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An item's in-game tooltip (abilities, set bonuses, stats...) with § color codes.
 * Hypixel's API doesn't include this text, so it comes from the community-maintained
 * NotEnoughUpdates repo, one file per item, fetched when first needed and cached on disk
 * at config/skytrack/neu/ for a week.
 */
public final class ItemLore {
    private static final Logger LOG = LoggerFactory.getLogger("skytrack");
    private static final String URL = "https://raw.githubusercontent.com/NotEnoughUpdates/NotEnoughUpdates-REPO/master/items/%s.json";
    private static final Duration MAX_AGE = Duration.ofDays(7);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public enum State { LOADING, READY, FAILED }

    /**
     * @param recipe ingredient ID -> total amount for one craft (empty if the item has no crafting recipe)
     */
    public record Lore(State state, List<String> lines, Map<String, Integer> recipe) {}

    private static final Lore LOADING = new Lore(State.LOADING, List.of(), Map.of());
    private static final Map<String, Lore> CACHE = new ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicInteger VERSION = new java.util.concurrent.atomic.AtomicInteger();
    /** Own small pool: lists can ask for hundreds of files, which shouldn't block the shared pool. */
    private static final java.util.concurrent.ExecutorService POOL = java.util.concurrent.Executors.newFixedThreadPool(6, r -> {
        Thread t = new Thread(r, "SkyTrack NEU");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private ItemLore() {}

    /** Goes up every time a file finishes loading (for caches built on top of this one). */
    public static int version() { return VERSION.get(); }

    /** The tooltip if ready; otherwise starts loading it and returns a LOADING placeholder. */
    public static Lore get(String id) {
        Lore lore = CACHE.get(id);
        if (lore != null) return lore;
        CACHE.put(id, LOADING);
        CompletableFuture.runAsync(() -> {
            CACHE.put(id, load(id));
            VERSION.incrementAndGet();
        }, POOL);
        return LOADING;
    }

    private static Lore load(String id) {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("skytrack").resolve("neu")
                .resolve(id.replaceAll("[^A-Za-z0-9_\\-]", "_") + ".json");
        try {
            boolean fresh = Files.exists(file)
                    && Files.getLastModifiedTime(file).toInstant().isAfter(Instant.now().minus(MAX_AGE));
            if (!fresh) {
                String url = String.format(URL, URLEncoder.encode(id, StandardCharsets.UTF_8));
                HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                        .header("User-Agent", "SkyTrack-Mod")
                        .timeout(Duration.ofSeconds(20))
                        .GET().build();
                HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                if (res.statusCode() == 200) {
                    Files.createDirectories(file.getParent());
                    Files.writeString(file, res.body());
                } else if (!Files.exists(file)) {
                    return new Lore(State.FAILED, List.of(), Map.of());
                }
            }
            return parse(Files.readString(file));
        } catch (Exception e) {
            LOG.warn("SkyTrack: could not load tooltip for {}", id, e);
            try {
                if (Files.exists(file)) return parse(Files.readString(file));
            } catch (Exception ignored) {
                // fall through
            }
            return new Lore(State.FAILED, List.of(), Map.of());
        }
    }

    private static Lore parse(String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        List<String> lines = new ArrayList<>();
        if (o.get("lore") != null && o.get("lore").isJsonArray()) {
            for (JsonElement el : o.getAsJsonArray("lore")) lines.add(el.getAsString());
        }
        return new Lore(State.READY, List.copyOf(lines), recipe(o));
    }

    /** The 3x3 crafting grid ("A1".."C3" -> "ITEM_ID:count") summed per ingredient. */
    private static Map<String, Integer> recipe(JsonObject o) {
        JsonObject grid = o.get("recipe") instanceof JsonObject r ? r : null;
        if (grid == null && o.get("recipes") instanceof com.google.gson.JsonArray rs) {
            for (JsonElement el : rs) {
                if (el instanceof JsonObject r && (!r.has("type") || "crafting".equals(r.get("type").getAsString())) && r.has("A1")) {
                    grid = r;
                    break;
                }
            }
        }
        if (grid == null) return Map.of();
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        for (String slot : List.of("A1", "A2", "A3", "B1", "B2", "B3", "C1", "C2", "C3")) {
            JsonElement v = grid.get(slot);
            if (v == null || !v.isJsonPrimitive()) continue;
            String s = v.getAsString();
            if (s.isEmpty()) continue;
            int colon = s.lastIndexOf(':');
            String id = colon > 0 ? s.substring(0, colon) : s;
            int count = 1;
            if (colon > 0) {
                try { count = (int) Math.ceil(Double.parseDouble(s.substring(colon + 1))); } catch (NumberFormatException ignored) { }
            }
            out.merge(id, count, Integer::sum);
        }
        return Map.copyOf(out);
    }
}
