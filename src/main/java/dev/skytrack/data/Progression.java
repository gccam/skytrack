package dev.skytrack.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Hand-curated progression paths, one JSON file per skill in assets/skytrack/progression/.
 * Each stage lists item IDs; display names and rarity come from {@link ItemDatabase}.
 */
public final class Progression {
    private static final Logger LOG = LoggerFactory.getLogger("skytrack");

    public record Stage(String name, String note, List<String> itemIds) {}

    private static final Map<Skill, List<Stage>> STAGES = new EnumMap<>(Skill.class);

    private Progression() {}

    public static List<Stage> stages(Skill skill) {
        return STAGES.getOrDefault(skill, List.of());
    }

    /** Reads bundled JSON from the mod jar. Called once at client start. */
    public static void loadBundled() {
        for (Skill skill : Skill.values()) {
            String path = "/assets/skytrack/progression/" + skill.fileName();
            try (InputStream in = Progression.class.getResourceAsStream(path)) {
                if (in == null) {
                    LOG.warn("SkyTrack: missing progression file {}", path);
                    continue;
                }
                JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                List<Stage> list = new ArrayList<>();
                for (JsonElement el : root.getAsJsonArray("stages")) {
                    JsonObject s = el.getAsJsonObject();
                    List<String> ids = new ArrayList<>();
                    s.getAsJsonArray("items").forEach(i -> ids.add(i.getAsString()));
                    String note = s.has("note") ? s.get("note").getAsString() : "";
                    list.add(new Stage(s.get("name").getAsString(), note, List.copyOf(ids)));
                }
                STAGES.put(skill, List.copyOf(list));
            } catch (Exception e) {
                LOG.error("SkyTrack: bad progression file {}", path, e);
            }
        }
    }
}
