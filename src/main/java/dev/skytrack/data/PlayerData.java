package dev.skytrack.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * The player's own SkyBlock data from the Hypixel API, used to mark owned and donated items.
 * <p>
 * Needs the player's own Hypixel API key (developer.hypixel.net). A sync:
 * <ol>
 *   <li>resolves the player name to a UUID (Mojang API),</li>
 *   <li>loads {@code /v2/skyblock/profiles} and picks the chosen (or active) profile,</li>
 *   <li>decodes every inventory blob of that member (inventory, ender chest, backpacks, wardrobe,
 *       accessory bag, equipment, vault...: base64 gzipped NBT) into item IDs,</li>
 *   <li>loads {@code /v2/skyblock/museum} for the donated items (missing if the player's museum API is off).</li>
 * </ol>
 * The result is cached at config/skytrack/player.json so it shows right away after a restart.
 * Read-only: nothing here acts in game.
 */
public final class PlayerData {
    private static final Logger LOG = LoggerFactory.getLogger("skytrack");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private static final long MIN_SYNC_GAP_MS = 60_000;

    public enum State { NONE, SYNCING, READY, ERROR }

    /** What gets cached on disk. */
    private static final class Snapshot {
        String player = "";
        String uuid = "";
        String profile = "";
        List<String> profiles = new ArrayList<>();
        long syncedAt = 0;
        Map<String, Integer> owned = new HashMap<>();
        List<String> donated = new ArrayList<>();
        /** Item IDs with at least one recombobulated copy. */
        List<String> recombed = new ArrayList<>();
        boolean museumAvailable = false;
    }

    private static volatile Snapshot data = new Snapshot();
    private static volatile Set<String> donatedSet = Set.of();
    private static volatile Set<String> recombSet = Set.of();
    private static volatile State state = State.NONE;
    private static volatile String error = "";
    private static volatile long lastAttempt = 0;

    private PlayerData() {}

    // ------------------------------------------------------------ queries

    public static State state() { return state; }
    public static boolean hasData() { return data.syncedAt > 0; }
    public static String error() { return error; }
    public static String player() { return data.player; }
    public static String profile() { return data.profile; }
    public static List<String> profiles() { return List.copyOf(data.profiles); }
    public static long syncedAt() { return data.syncedAt; }
    public static boolean museumAvailable() { return data.museumAvailable; }
    public static int ownedCount() { return data.owned.size(); }
    public static int donatedCount() { return donatedSet.size(); }

    /** How many of this item the player has across all synced storage (0 if none). */
    public static int count(String itemId) { return data.owned.getOrDefault(itemId, 0); }

    public static boolean owns(String itemId) { return data.owned.containsKey(itemId); }

    /** At least one owned copy has a recombobulator applied. */
    public static boolean recombobulated(String itemId) { return recombSet.contains(itemId); }

    /** Donated to the museum. Armor sets are donated under their set key. */
    public static boolean donated(String itemIdOrSetKey) { return donatedSet.contains(itemIdOrSetKey); }

    /** Owned pieces of an entry (1 for a single owned item). */
    public static int ownedPieces(Catalog.Entry e) {
        int n = 0;
        for (SkyblockItem p : e.pieces()) if (owns(p.id())) n++;
        return n;
    }

    public static boolean donated(Catalog.Entry e) {
        return donatedDirectly(e) || donatedUpgrade(e) != null;
    }

    /** The entry itself (or every piece of a set) is in the museum. */
    public static boolean donatedDirectly(Catalog.Entry e) {
        if (e.isSet()) return donated(e.key().substring(4)) || e.pieces().stream().allMatch(p -> donated(p.id()));
        return donated(e.key());
    }

    /** Hypixel counts lower tiers as donated once an upgrade is: the donated upgrade's key, or null. */
    public static String donatedUpgrade(Catalog.Entry e) {
        for (String k : Upgrades.better(e.key())) {
            if (k.startsWith("set:") ? donated(k.substring(4)) : donated(k)) return k;
        }
        return null;
    }

    /** The ID of an owned item that replaces this entry (Wolf Ring for Wolf Talisman), or null. */
    public static String ownedUpgrade(Catalog.Entry e) {
        for (String k : Upgrades.better(e.key())) {
            for (String id : Upgrades.pieceIds(k)) if (owns(id)) return id;
        }
        return null;
    }

    /** Owned, or covered by an owned upgrade. */
    public static boolean ownsOrUpgraded(Catalog.Entry e) {
        return ownedPieces(e) > 0 || ownedUpgrade(e) != null;
    }

    // ------------------------------------------------------------ cache

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("skytrack").resolve("player.json");
    }

    public static void loadCached() {
        try {
            if (!Files.exists(file())) return;
            Snapshot s = GSON.fromJson(Files.readString(file()), Snapshot.class);
            if (s != null && s.owned != null) {
                set(s);
                state = State.READY;
            }
        } catch (Exception e) {
            LOG.warn("SkyTrack: could not read cached player data", e);
        }
    }

    private static void set(Snapshot s) {
        if (s.donated == null) s.donated = new ArrayList<>();
        if (s.profiles == null) s.profiles = new ArrayList<>();
        if (s.recombed == null) s.recombed = new ArrayList<>();
        data = s;
        donatedSet = Set.copyOf(s.donated);
        recombSet = Set.copyOf(s.recombed);
    }

    // ------------------------------------------------------------ sync

    /** True if a sync is due: a key is set and the last sync is older than {@code maxAgeMs}. */
    public static boolean stale(long maxAgeMs) {
        return state != State.SYNCING && System.currentTimeMillis() - Math.max(data.syncedAt, lastAttempt) > maxAgeMs;
    }

    /**
     * Downloads the player's data in the background.
     *
     * @param apiKey      the player's Hypixel API key
     * @param playerName  Minecraft name to look up
     * @param profileName profile cute name ("Apple"...), or empty for the active profile
     * @return completes with null on success, or an error message
     */
    public static CompletableFuture<String> sync(String apiKey, String playerName, String profileName) {
        if (state == State.SYNCING) return CompletableFuture.completedFuture("A sync is already running.");
        if (apiKey == null || apiKey.isBlank()) return CompletableFuture.completedFuture("Enter your Hypixel API key first.");
        if (System.currentTimeMillis() - lastAttempt < MIN_SYNC_GAP_MS) {
            return CompletableFuture.completedFuture("Please wait a minute between syncs.");
        }
        lastAttempt = System.currentTimeMillis();
        state = State.SYNCING;
        return CompletableFuture.supplyAsync(() -> {
            try {
                Snapshot s = download(apiKey.trim(), playerName.trim(), profileName == null ? "" : profileName.trim());
                set(s);
                save(s);
                error = "";
                state = State.READY;
                return null;
            } catch (SyncException e) {
                return fail(e.getMessage());
            } catch (Exception e) {
                LOG.warn("SkyTrack: player sync failed", e);
                return fail("Sync failed: " + e.getClass().getSimpleName());
            }
        });
    }

    private static String fail(String message) {
        LOG.info("SkyTrack: player sync failed: {}", message);
        error = message;
        state = hasData() ? State.READY : State.ERROR;
        return message;
    }

    private static final class SyncException extends Exception {
        SyncException(String message) { super(message); }
    }

    private static Snapshot download(String apiKey, String playerName, String profileName) throws Exception {
        // 1. Name -> UUID (a UUID, with or without dashes, is used as is; the name comes from Mojang's profile)
        String uuid;
        String name;
        String undashed = playerName.replace("-", "").toLowerCase(java.util.Locale.ROOT);
        if (undashed.matches("[0-9a-f]{32}")) {
            uuid = undashed;
            JsonObject profile = get("https://sessionserver.mojang.com/session/minecraft/profile/" + uuid, null, "Mojang");
            name = profile != null && profile.has("name") ? profile.get("name").getAsString() : playerName;
        } else {
            JsonObject mojang = get("https://api.mojang.com/users/profiles/minecraft/"
                    + URLEncoder.encode(playerName, StandardCharsets.UTF_8), null, "Mojang");
            if (mojang == null || !mojang.has("id")) throw new SyncException("No Minecraft account named \"" + playerName + "\".");
            uuid = mojang.get("id").getAsString();
            name = mojang.has("name") ? mojang.get("name").getAsString() : playerName;
        }

        // 2. Profiles
        JsonObject res = get("https://api.hypixel.net/v2/skyblock/profiles?uuid=" + uuid, apiKey, "Hypixel");
        if (res == null || !(res.get("profiles") instanceof JsonArray profiles) || profiles.isEmpty()) {
            throw new SyncException(name + " has no SkyBlock profiles.");
        }
        List<String> names = new ArrayList<>();
        JsonObject chosen = null;
        for (JsonElement el : profiles) {
            if (!(el instanceof JsonObject p)) continue;
            String cute = str(p, "cute_name");
            names.add(cute);
            boolean selected = p.has("selected") && p.get("selected").getAsBoolean();
            if (profileName.isEmpty() ? selected : profileName.equalsIgnoreCase(cute)) chosen = p;
        }
        if (chosen == null) chosen = profiles.get(0).getAsJsonObject();
        String profileId = str(chosen, "profile_id");
        JsonObject member = chosen.getAsJsonObject("members") == null ? null : chosen.getAsJsonObject("members").getAsJsonObject(uuid);
        if (member == null) throw new SyncException("Couldn't find " + name + " in that profile.");

        // 3. Every inventory blob of the member
        Map<String, Integer> owned = new HashMap<>();
        Set<String> recombed = new java.util.HashSet<>();
        boolean[] anyInventory = {false};
        collectBlobs(member, owned, recombed, anyInventory);

        // 4. Museum
        List<String> donated = new ArrayList<>();
        boolean museum = false;
        try {
            JsonObject m = get("https://api.hypixel.net/v2/skyblock/museum?profile=" + profileId, apiKey, "Hypixel");
            if (m != null && m.get("members") instanceof JsonObject members && members.get(uuid) instanceof JsonObject me) {
                museum = true;
                if (me.get("items") instanceof JsonObject items) donated.addAll(items.keySet());
            }
        } catch (SyncException e) {
            LOG.info("SkyTrack: museum not available: {}", e.getMessage());
        }

        Snapshot s = new Snapshot();
        s.player = name;
        s.uuid = uuid;
        s.profile = str(chosen, "cute_name");
        s.profiles = names;
        s.syncedAt = System.currentTimeMillis();
        s.owned = owned;
        s.donated = donated;
        s.recombed = new ArrayList<>(recombed);
        s.museumAvailable = museum;
        if (!anyInventory[0]) {
            LOG.info("SkyTrack: {} has the inventory API turned off", name);
        }
        LOG.info("SkyTrack: synced {} ({}): {} item types owned, {} donated", name, s.profile, owned.size(), donated.size());
        return s;
    }

    /** Walks the JSON tree and decodes every {"data": "<base64 gzipped NBT>"} blob it finds. */
    private static void collectBlobs(JsonElement el, Map<String, Integer> owned, Set<String> recombed, boolean[] found) {
        if (el instanceof JsonObject o) {
            if (o.get("data") instanceof JsonElement d && d.isJsonPrimitive() && d.getAsJsonPrimitive().isString()) {
                found[0] = true;
                decode(d.getAsString(), owned, recombed);
            }
            for (var e : o.entrySet()) {
                if (!e.getKey().equals("data")) collectBlobs(e.getValue(), owned, recombed, found);
            }
        } else if (el instanceof JsonArray a) {
            for (JsonElement x : a) collectBlobs(x, owned, recombed, found);
        }
    }

    private static void decode(String base64, Map<String, Integer> owned, Set<String> recombed) {
        if (base64.isEmpty()) return;
        try {
            byte[] bytes = Base64.getDecoder().decode(base64);
            CompoundTag root = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.unlimitedHeap());
            ListTag items = root.getListOrEmpty("i");
            for (int i = 0; i < items.size(); i++) {
                CompoundTag item = items.getCompoundOrEmpty(i);
                CompoundTag extra = item.getCompoundOrEmpty("tag").getCompoundOrEmpty("ExtraAttributes");
                String id = extra.getStringOr("id", "");
                if (id.isEmpty()) continue;
                owned.merge(id, Math.max(1, item.getIntOr("Count", 1)), Integer::sum);
                if (extra.getIntOr("rarity_upgrades", 0) > 0) recombed.add(id);
            }
        } catch (Exception e) {
            LOG.debug("SkyTrack: skipped an inventory blob", e);
        }
    }

    private static JsonObject get(String url, String apiKey, String service) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "SkyTrack-Mod")
                .timeout(Duration.ofSeconds(20))
                .GET();
        if (apiKey != null) b.header("API-Key", apiKey);
        HttpResponse<String> res = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
        switch (res.statusCode()) {
            case 200 -> { return JsonParser.parseString(res.body()).getAsJsonObject(); }
            case 204, 404 -> { return null; }
            case 403 -> throw new SyncException("Invalid Hypixel API key.");
            case 429 -> throw new SyncException(service + " rate limit reached, try again in a minute.");
            default -> throw new SyncException(service + " API error " + res.statusCode() + ".");
        }
    }

    private static void save(Snapshot s) {
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), GSON.toJson(s));
        } catch (Exception e) {
            LOG.warn("SkyTrack: could not cache player data", e);
        }
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || !e.isJsonPrimitive() ? "" : e.getAsString();
    }

    /** "3m ago", "2h ago"... */
    public static String ago(long epochMs) {
        long s = Math.max(0, (System.currentTimeMillis() - epochMs) / 1000);
        if (s < 60) return "just now";
        if (s < 3600) return (s / 60) + "m ago";
        if (s < 86400) return (s / 3600) + "h ago";
        return (s / 86400) + "d ago";
    }
}
