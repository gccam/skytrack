package dev.skytrack.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.zip.GZIPInputStream;

/** Small shared HTTP helper: GET a JSON object, asking for gzip (the auction pages shrink by half). */
final class Http {
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private Http() {}

    /** Thrown for a non-200 answer. */
    static final class Status extends IOException {
        final int code;
        Status(int code, String url) { super("HTTP " + code + " for " + url); this.code = code; }
    }

    static JsonObject getJson(String url) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "SkyTrack-Mod")
                .header("Accept-Encoding", "gzip")
                .timeout(Duration.ofSeconds(30))
                .GET().build();
        HttpResponse<InputStream> res = CLIENT.send(req, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream raw = res.body()) {
            if (res.statusCode() != 200) throw new Status(res.statusCode(), url);
            boolean gzip = res.headers().firstValue("Content-Encoding").map(v -> v.equalsIgnoreCase("gzip")).orElse(false);
            InputStream in = gzip ? new GZIPInputStream(raw) : raw;
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
