package dev.skytrack.data;

import com.google.gson.Gson;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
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

    /** Background work runs at low priority so it never competes with the game for CPU. */
    private static ExecutorService pool(int threads, String name) {
        return Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
    }

    private static final ExecutorService RUNNER = pool(1, "SkyTrack AH");

    /**
     * Loads the disk cache once, then rescans if the prices are missing or older than 30 minutes.
     * Cheap to call every frame: all file and network work happens off the render thread.
     */
    public static void ensureFresh() {
        if (!diskTried) {
            diskTried = true;
            scanning = true;
            RUNNER.execute(() -> {
                loadDisk();
                if (System.currentTimeMillis() - scannedAt > MAX_AGE_MS) scan();
                else scanning = false;
            });
            return;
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
        RUNNER.execute(AuctionPrices::scan);
    }

    private static void scan() {
        long started = System.currentTimeMillis();
        pagesDone.set(0);
        pagesTotal = 0;
        Map<String, double[]> acc = new ConcurrentHashMap<>();
        // 3 threads: fast enough (a few seconds), light on CPU and the game's memory.
        ExecutorService pool = pool(3, "SkyTrack AH scan");
        try {
            pagesTotal = readPage(URL + 0, acc);
            pagesDone.incrementAndGet();

            List<CompletableFuture<Void>> jobs = new ArrayList<>();
            for (int p = 1; p < pagesTotal; p++) {
                int page = p;
                jobs.add(CompletableFuture.runAsync(() -> {
                    try {
                        readPage(URL + page, acc);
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

    /**
     * Streams one page, keeping only bin / starting_bid / item_bytes of each auction (lore and the rest
     * are skipped unparsed, so a 2.4 MB page never becomes a big JSON tree). Returns the page count.
     */
    private static int readPage(String url, Map<String, double[]> acc) throws Exception {
        int total = 0;
        try (JsonReader in = new JsonReader(Http.open(url))) {
            in.beginObject();
            while (in.hasNext()) {
                String name = in.nextName();
                if (name.equals("totalPages") && in.peek() == JsonToken.NUMBER) {
                    total = in.nextInt();
                } else if (name.equals("auctions") && in.peek() == JsonToken.BEGIN_ARRAY) {
                    in.beginArray();
                    while (in.hasNext()) readAuction(in, acc);
                    in.endArray();
                } else {
                    in.skipValue();
                }
            }
            in.endObject();
        }
        return total;
    }

    private static void readAuction(JsonReader in, Map<String, double[]> acc) throws Exception {
        boolean bin = false;
        double bid = -1;
        String itemBytes = null;
        in.beginObject();
        while (in.hasNext()) {
            String name = in.nextName();
            JsonToken t = in.peek();
            if (name.equals("bin") && t == JsonToken.BOOLEAN) bin = in.nextBoolean();
            else if (name.equals("starting_bid") && t == JsonToken.NUMBER) bid = in.nextDouble();
            else if (name.equals("item_bytes") && t == JsonToken.STRING) itemBytes = in.nextString();
            else in.skipValue();
        }
        in.endObject();
        if (bin && bid >= 0 && itemBytes != null) addListing(itemBytes, bid, acc);
    }

    private static void addListing(String itemBytes, double bid, Map<String, double[]> acc) {
        try {
            byte[] bytes = Base64.getDecoder().decode(itemBytes);
            CompoundTag root = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.unlimitedHeap());
            ListTag items = root.getListOrEmpty("i");
            if (items.isEmpty()) return;
            CompoundTag item = items.getCompoundOrEmpty(0);
            CompoundTag extra = item.getCompoundOrEmpty("tag").getCompoundOrEmpty("ExtraAttributes");
            String id = extra.getStringOr("id", "");
            if (id.isEmpty() || id.equals("PET")) return;
            int count = Math.max(1, item.getIntOr("Count", 1));
            double unit = bid / count;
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
