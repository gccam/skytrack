package dev.skytrack;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;

/** User options, saved as JSON in config/skytrack/settings.json. */
public final class SkyTrackSettings {
    private static final Logger LOG = LoggerFactory.getLogger("skytrack");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** UI zoom steps in percent. 100% draws the window as if GUI scale were 2. */
    public static final int[] ZOOM_STEPS = {75, 90, 100, 115, 130, 150};

    private static SkyTrackSettings instance = new SkyTrackSettings();

    // Saved fields (Gson reads/writes these directly).
    public int zoomPercent = 100;
    public boolean hideUnobtainable = true;
    public boolean museumOnly = true;
    public boolean showSellPrice = true;
    public boolean showCategory = true;
    public boolean hoverTooltips = true;
    public boolean blurBackground = true;
    public boolean minecraftFont = false;
    /** Items page order: "path" (upgrade path), "name", "rarity" or "price". */
    public String sort = "path";
    /** The player's own Hypixel API key (developer.hypixel.net). Only sent to api.hypixel.net. */
    public String hypixelApiKey = "";
    /** Minecraft name to sync; empty = the logged-in account. */
    public String playerName = "";
    /** SkyBlock profile cute name to sync; empty = the active profile. */
    public String profileName = "";
    public boolean autoSync = true;

    public static SkyTrackSettings get() {
        return instance;
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("skytrack").resolve("settings.json");
    }

    public static void load() {
        Path f = file();
        if (!Files.exists(f)) return;
        try {
            SkyTrackSettings loaded = GSON.fromJson(Files.readString(f), SkyTrackSettings.class);
            if (loaded != null) instance = loaded;
        } catch (Exception e) {
            LOG.warn("SkyTrack: could not read settings, using defaults", e);
        }
    }

    public static void save() {
        try {
            Path f = file();
            Files.createDirectories(f.getParent());
            Files.writeString(f, GSON.toJson(instance));
        } catch (Exception e) {
            LOG.warn("SkyTrack: could not save settings", e);
        }
    }

    /** Moves zoom one step up (+1) or down (-1). */
    public void stepZoom(int dir) {
        int idx = 0;
        for (int i = 0; i < ZOOM_STEPS.length; i++) {
            if (ZOOM_STEPS[i] <= zoomPercent) idx = i;
        }
        idx = Math.clamp(idx + dir, 0, ZOOM_STEPS.length - 1);
        zoomPercent = ZOOM_STEPS[idx];
    }
}
