package dev.skytrack.data;

import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Bazaar prices from {@code /v2/skyblock/bazaar} (no API key). Refreshed at most every 5 minutes,
 * when a page asks for prices.
 */
public final class Bazaar {
    private static final Logger LOG = LoggerFactory.getLogger("skytrack");
    private static final long MAX_AGE_MS = 5 * 60_000;

    /** buy = instant-buy price per unit (what crafting ingredients cost), sell = instant-sell price. */
    public record Price(double buy, double sell) {}

    private static volatile Map<String, Price> prices = Map.of();
    private static volatile long loadedAt = 0;
    private static volatile boolean loading = false;
    private static volatile String status = "Not loaded";
    private static volatile int version = 0;

    private Bazaar() {}

    public static Price get(String id) { return prices.get(id); }
    public static boolean has(String id) { return prices.containsKey(id); }
    public static boolean loaded() { return loadedAt > 0; }
    public static boolean loading() { return loading; }
    public static String status() { return status; }
    public static int version() { return version; }
    public static long loadedAt() { return loadedAt; }

    /** Starts a refresh if the prices are missing or older than 5 minutes. */
    public static void ensureFresh() {
        if (!loading && System.currentTimeMillis() - loadedAt > MAX_AGE_MS) refresh();
    }

    public static synchronized void refresh() {
        if (loading) return;
        loading = true;
        status = "Loading bazaar…";
        CompletableFuture.runAsync(() -> {
            try {
                JsonObject res = Http.getJson("https://api.hypixel.net/v2/skyblock/bazaar");
                Map<String, Price> out = new HashMap<>();
                for (var e : res.getAsJsonObject("products").entrySet()) {
                    JsonObject q = e.getValue().getAsJsonObject().getAsJsonObject("quick_status");
                    if (q == null) continue;
                    out.put(e.getKey(), new Price(q.get("buyPrice").getAsDouble(), q.get("sellPrice").getAsDouble()));
                }
                prices = out;
                loadedAt = System.currentTimeMillis();
                status = out.size() + " bazaar products";
                version++;
            } catch (Exception e) {
                LOG.warn("SkyTrack: bazaar load failed", e);
                status = "Bazaar unavailable";
            } finally {
                loading = false;
            }
        });
    }
}
