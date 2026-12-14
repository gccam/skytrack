package dev.skytrack.data;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lowest BIN (buy-it-now) price per item ID, from a full scan of {@code /v2/skyblock/auctions}
 * (no API key; ~50 pages, about 60 MB with gzip). Auctions don't carry the item ID, so each
 * listing's {@code item_bytes} NBT is decoded for {@code ExtraAttributes.id}.
 * <p>
 * The result is cached at config/skytrack/lowestbin.json and rescanned when older than 30 minutes,
 * only when a page shows prices.
 */
public final class AuctionPrices {
    private static final Logger LOG = LoggerFactory.getLogger("skytrack");
    private static final Gson GSON = new Gson();
    private static final long MAX_AGE_MS = 30 * 60_000;
    private static final String URL = "https://api.hypixel.net/v2/skyblock/auctions?page=";

    /** Lowest per-unit BIN price, and the lowest one without a recombobulator. */
    public record Bin(double lowest, double lowestClean, int listings) {}

    private static final class Cache {
        long time;
        Map<String, double[]> bins = new HashMap<>(); // id -> [lowest, lowestClean, listings]
    }

    private static volatile Map<String, Bin> bins = Map.of();
    private static volatile long scannedAt = 0;
    private static volatile boolean scanning = false;
    private static volatile boolean diskTried = false;
    private static final AtomicInteger pagesDone = new AtomicInteger();
    private static volatile int pagesTotal = 0;
    private static volatile String status = "Not loaded";
    private static volatile int version = 0;

    private AuctionPrices() {}

    public static Bin get(String id) { return bins.get(id); }
    public static boolean loaded() { return scannedAt > 0; }
    public static boolean scanning() { return scanning; }
    public static long scannedAt() { return scannedAt; }
    public static int version() { return version; }

    public static String status() {
        if (scanning) return "Scanning auctions " + pagesDone.get() + "/" + Math.max(1, pagesTotal) + "…";
        return status;
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("skytrack").resolve("lowestbin.json");
    }

    /** Loads the disk cache once, then rescans if the prices are missing or older than 30 minutes. */
    public static void ensureFresh() {
        if (!diskTried) {
            diskTried = true;
            loadDisk();
        }
        if (!scanning && System.currentTimeMillis() - scannedAt > MAX_AGE_MS) refresh();
    }

    private static void loadDisk() {
        try {
            if (!Files.exists(file())) return;
            Cache c = GSON.fromJson(Files.readString(file()), Cache.class);
            if (c == null || c.bins == null) return;
            Map<String, Bin> m = new HashMap<>();
            c.bins.forEach((id, v) -> m.put(id, new Bin(v[0], v[1], (int) v[2])));
            bins = m;
            scannedAt = c.time;
            status = m.size() + " items on the AH · " + PlayerData.ago(c.time);
            version++;
        } catch (Exception e) {
            LOG.warn("SkyTrack: could not read lowest BIN cache", e);
        }
    }

    public static synchronized void refresh() {
        if (scanning) return;
        scanning = true;
        pagesDone.set(0);
        pagesTotal = 0;
        CompletableFuture.runAsync(AuctionPrices::scan);
    }

    private static void scan() {
        long started = System.currentTimeMillis();
        Map<String, double[]> acc = new ConcurrentHashMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(6, r -> {
            Thread t = new Thread(r, "SkyTrack AH scan");
            t.setDaemon(true);
            return t;
        });
        try {
            JsonObject first = Http.getJson(URL + 0);
            pagesTotal = first.get("totalPages").getAsInt();
            readPage(first, acc);
            pagesDone.incrementAndGet();

            List<CompletableFuture<Void>> jobs = new ArrayList<>();
            for (int p = 1; p < pagesTotal; p++) {
                int page = p;
                jobs.add(CompletableFuture.runAsync(() -> {
                    try {
                        readPage(Http.getJson(URL + page), acc);
                    } catch (Exception e) {
                        LOG.debug("SkyTrack: auction page {} failed", page, e);
                    }
                    pagesDone.incrementAndGet();
                }, pool));
            }
            CompletableFuture.allOf(jobs.toArray(new CompletableFuture[0])).join();

            Map<String, Bin> m = new HashMap<>();
            acc.forEach((id, v) -> m.put(id, new Bin(v[0], v[1], (int) v[2])));
            bins = m;
            scannedAt = System.currentTimeMillis();
            status = m.size() + " items on the AH · just now";
            version++;
            save(acc);
            LOG.info("SkyTrack: scanned {} auction pages in {} ms, {} item types", pagesTotal,
                    System.currentTimeMillis() - started, m.size());
        } catch (Exception e) {
            LOG.warn("SkyTrack: auction scan failed", e);
            status = loaded() ? "AH scan failed · showing older prices" : "Auction house unavailable";
        } finally {
            pool.shutdown();
            scanning = false;
        }
    }

    private static void readPage(JsonObject page, Map<String, double[]> acc) {
        if (page.get("auctions") == null || !page.get("auctions").isJsonArray()) return;
        for (JsonElement el : page.getAsJsonArray("auctions")) {
            JsonObject a = el.getAsJsonObject();
            if (!a.has("bin") || !a.get("bin").getAsBoolean()) continue;
            if (!a.has("item_bytes") || !a.get("item_bytes").isJsonPrimitive()) continue;
            try {
                byte[] bytes = Base64.getDecoder().decode(a.get("item_bytes").getAsString());
                CompoundTag root = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.unlimitedHeap());
                ListTag items = root.getListOrEmpty("i");
                if (items.isEmpty()) continue;
                CompoundTag item = items.getCompoundOrEmpty(0);
                CompoundTag extra = item.getCompoundOrEmpty("tag").getCompoundOrEmpty("ExtraAttributes");
                String id = extra.getStringOr("id", "");
                if (id.isEmpty() || id.equals("PET")) continue;
                int count = Math.max(1, item.getIntOr("Count", 1));
                double unit = a.get("starting_bid").getAsDouble() / count;
                boolean recomb = extra.getIntOr("rarity_upgrades", 0) > 0;
                acc.compute(id, (k, v) -> {
                    if (v == null) v = new double[]{Double.MAX_VALUE, Double.MAX_VALUE, 0};
                    v[0] = Math.min(v[0], unit);
                    if (!recomb) v[1] = Math.min(v[1], unit);
                    v[2]++;
                    return v;
                });
            } catch (Exception ignored) {
                // a broken listing; skip it
            }
        }
    }

    private static void save(Map<String, double[]> acc) {
        try {
            Cache c = new Cache();
            c.time = scannedAt;
            c.bins = new HashMap<>(acc);
            Files.createDirectories(file().getParent());
            Files.writeString(file(), GSON.toJson(c));
        } catch (Exception e) {
            LOG.warn("SkyTrack: could not save lowest BIN cache", e);
        }
    }
}
