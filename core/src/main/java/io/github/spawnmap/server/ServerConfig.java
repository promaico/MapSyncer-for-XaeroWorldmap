package io.github.spawnmap.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import io.github.spawnmap.area.Area;
import io.github.spawnmap.delivery.DeliveryLimits;
import io.github.spawnmap.protocol.ProtocolException;
import io.github.spawnmap.protocol.RegionKey;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Hand-edited server config. Invalid content produces a {@link ConfigException} with a German message naming the field. */
public record ServerConfig(Map<String, Area> areas, Set<String> enabledByDefault, int generationThreads,
                           DeliveryLimits delivery, int joinDelaySeconds, boolean sendFairPlayCodes) {

    public static final int MAX_REGIONS_PER_DIMENSION = 64;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Set<String> TOP = Set.of("areas", "enabledByDefault", "generationThreads", "delivery",
        "joinDelaySeconds", "sendFairPlayCodes");
    private static final Set<String> AREA_KEYS = Set.of("minX", "maxX", "minZ", "maxZ");
    private static final Set<String> DELIVERY_KEYS = Set.of("globalKBps", "perPlayerKBps", "maxConcurrentPlayers",
        "partSizeBytes");

    public ServerConfig {
        areas = Collections.unmodifiableMap(new LinkedHashMap<>(areas));
        enabledByDefault = Collections.unmodifiableSet(new LinkedHashSet<>(enabledByDefault));
    }

    public static ServerConfig defaults() {
        Map<String, Area> areas = new LinkedHashMap<>();
        for (String d : new String[] {"minecraft:overworld", "minecraft:the_nether", "minecraft:the_end"}) {
            areas.put(d, new Area(-1000, 1000, -1000, 1000));
        }
        return new ServerConfig(areas, Set.of("minecraft:overworld"), 1,
            new DeliveryLimits(2048, 512, 4, 131072), 10, true);
    }

    /** Loads the config; writes defaults if the file is missing. Throws ConfigException on any invalid content. */
    public static ServerConfig load(Path file) {
        if (!Files.exists(file)) {
            ServerConfig def = defaults();
            try {
                AtomicFiles.write(file, def.toJson().getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new ConfigException("Konfigurationsdatei " + file + " konnte nicht geschrieben werden: " + e.getMessage(), e);
            }
            return def;
        }
        String text;
        try {
            text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ConfigException("Konfigurationsdatei " + file + " konnte nicht gelesen werden: " + e.getMessage(), e);
        }
        return parse(text);
    }

    static ServerConfig parse(String text) {
        JsonObject root;
        try {
            JsonElement el = JsonParser.parseString(text);
            if (!el.isJsonObject()) {
                throw new ConfigException("Ungültige Konfiguration: Das JSON-Wurzelelement muss ein Objekt sein.");
            }
            root = el.getAsJsonObject();
        } catch (JsonParseException e) {
            throw new ConfigException("Ungültiges JSON in der Konfiguration: " + e.getMessage(), e);
        }
        unknown(root, TOP, "");
        ServerConfig def = defaults();

        Map<String, Area> areas = def.areas;
        if (root.has("areas")) {
            JsonObject ao = obj(root, "areas", "areas");
            areas = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> e : ao.entrySet()) {
                String dim = e.getKey();
                String path = "areas." + dim;
                try {
                    new RegionKey(dim, 0, 0, 0);
                } catch (ProtocolException ex) {
                    throw new ConfigException("Ungültiger Dimensionsname in 'areas': '" + dim + "'.", ex);
                }
                if (!e.getValue().isJsonObject()) {
                    throw new ConfigException("Feld '" + path + "' muss ein Objekt sein.");
                }
                JsonObject a = e.getValue().getAsJsonObject();
                unknown(a, AREA_KEYS, path);
                int minX = integer(a, "minX", path);
                int maxX = integer(a, "maxX", path);
                int minZ = integer(a, "minZ", path);
                int maxZ = integer(a, "maxZ", path);
                Area area;
                try {
                    area = new Area(minX, maxX, minZ, maxZ);
                } catch (IllegalArgumentException ex) {
                    throw new ConfigException("Ungültiger Bereich in '" + path + "': " + ex.getMessage(), ex);
                }
                int n = area.regions().size();
                if (n > MAX_REGIONS_PER_DIMENSION) {
                    throw new ConfigException("Bereich in '" + path + "' ist zu groß: " + n
                        + " Regionen, erlaubt sind höchstens " + MAX_REGIONS_PER_DIMENSION + ".");
                }
                areas.put(dim, area);
            }
        }

        Set<String> enabled = def.enabledByDefault;
        if (root.has("enabledByDefault")) {
            if (!root.get("enabledByDefault").isJsonArray()) {
                throw new ConfigException("Feld 'enabledByDefault' muss eine Liste sein.");
            }
            enabled = new LinkedHashSet<>();
            for (JsonElement el : root.getAsJsonArray("enabledByDefault")) {
                if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
                    throw new ConfigException("Feld 'enabledByDefault' darf nur Texte enthalten.");
                }
                String dim = el.getAsString();
                if (!areas.containsKey(dim)) {
                    throw new ConfigException("Feld 'enabledByDefault' nennt '" + dim + "', das in 'areas' nicht definiert ist.");
                }
                enabled.add(dim);
            }
        }

        int threads = root.has("generationThreads") ? integer(root, "generationThreads", "") : def.generationThreads;
        if (threads < 1 || threads > 4) {
            throw new ConfigException("Feld 'generationThreads' muss zwischen 1 und 4 liegen, ist aber " + threads + ".");
        }
        int delay = root.has("joinDelaySeconds") ? integer(root, "joinDelaySeconds", "") : def.joinDelaySeconds;
        if (delay < 0 || delay > 300) {
            throw new ConfigException("Feld 'joinDelaySeconds' muss zwischen 0 und 300 liegen, ist aber " + delay + ".");
        }
        boolean fair = def.sendFairPlayCodes;
        if (root.has("sendFairPlayCodes")) {
            JsonElement el = root.get("sendFairPlayCodes");
            if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isBoolean()) {
                throw new ConfigException("Feld 'sendFairPlayCodes' muss true oder false sein.");
            }
            fair = el.getAsBoolean();
        }

        DeliveryLimits dl = def.delivery;
        if (root.has("delivery")) {
            JsonObject d = obj(root, "delivery", "delivery");
            unknown(d, DELIVERY_KEYS, "delivery");
            int g = d.has("globalKBps") ? integer(d, "globalKBps", "delivery") : dl.globalKBps();
            int p = d.has("perPlayerKBps") ? integer(d, "perPlayerKBps", "delivery") : dl.perPlayerKBps();
            int c = d.has("maxConcurrentPlayers") ? integer(d, "maxConcurrentPlayers", "delivery") : dl.maxConcurrentPlayers();
            int s = d.has("partSizeBytes") ? integer(d, "partSizeBytes", "delivery") : dl.partSizeBytes();
            dl = deliveryChecked(g, p, c, s);
        }
        return new ServerConfig(areas, enabled, threads, dl, delay, fair);
    }

    private static DeliveryLimits deliveryChecked(int g, int p, int c, int s) {
        if (g < DeliveryLimits.MIN_KBPS || g > DeliveryLimits.MAX_KBPS) {
            throw range("delivery.globalKBps", DeliveryLimits.MIN_KBPS, DeliveryLimits.MAX_KBPS, g);
        }
        if (p < DeliveryLimits.MIN_KBPS || p > DeliveryLimits.MAX_KBPS) {
            throw range("delivery.perPlayerKBps", DeliveryLimits.MIN_KBPS, DeliveryLimits.MAX_KBPS, p);
        }
        if (c < DeliveryLimits.MIN_CONCURRENT || c > DeliveryLimits.MAX_CONCURRENT) {
            throw range("delivery.maxConcurrentPlayers", DeliveryLimits.MIN_CONCURRENT, DeliveryLimits.MAX_CONCURRENT, c);
        }
        try {
            return new DeliveryLimits(g, p, c, s);
        } catch (ProtocolException e) {
            throw new ConfigException("Feld 'delivery.partSizeBytes' ist ungültig (" + s + "): " + e.getMessage(), e);
        }
    }

    private static ConfigException range(String field, int min, int max, int actual) {
        return new ConfigException("Feld '" + field + "' muss zwischen " + min + " und " + max + " liegen, ist aber " + actual + ".");
    }

    private static void unknown(JsonObject o, Set<String> known, String path) {
        for (String k : o.keySet()) {
            if (!known.contains(k)) {
                String full = path.isEmpty() ? k : path + "." + k;
                throw new ConfigException("Unbekanntes Feld '" + full + "' in der Konfiguration.");
            }
        }
    }

    private static JsonObject obj(JsonObject o, String key, String fullName) {
        JsonElement el = o.get(key);
        if (el == null || !el.isJsonObject()) {
            throw new ConfigException("Feld '" + fullName + "' muss ein Objekt sein.");
        }
        return el.getAsJsonObject();
    }

    private static int integer(JsonObject o, String key, String path) {
        String full = path.isEmpty() ? key : path + "." + key;
        JsonElement el = o.get(key);
        if (el == null) {
            throw new ConfigException("Feld '" + full + "' fehlt.");
        }
        if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            throw new ConfigException("Feld '" + full + "' muss eine ganze Zahl sein.");
        }
        try {
            return new BigDecimal(el.getAsString()).intValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            throw new ConfigException("Feld '" + full + "' muss eine ganze Zahl im gültigen Bereich sein.", e);
        }
    }

    String toJson() {
        JsonObject root = new JsonObject();
        JsonObject ao = new JsonObject();
        for (Map.Entry<String, Area> e : areas.entrySet()) {
            JsonObject a = new JsonObject();
            a.addProperty("minX", e.getValue().minX());
            a.addProperty("maxX", e.getValue().maxX());
            a.addProperty("minZ", e.getValue().minZ());
            a.addProperty("maxZ", e.getValue().maxZ());
            ao.add(e.getKey(), a);
        }
        root.add("areas", ao);
        JsonArray en = new JsonArray();
        enabledByDefault.forEach(en::add);
        root.add("enabledByDefault", en);
        root.addProperty("generationThreads", generationThreads);
        JsonObject d = new JsonObject();
        d.addProperty("globalKBps", delivery.globalKBps());
        d.addProperty("perPlayerKBps", delivery.perPlayerKBps());
        d.addProperty("maxConcurrentPlayers", delivery.maxConcurrentPlayers());
        d.addProperty("partSizeBytes", delivery.partSizeBytes());
        root.add("delivery", d);
        root.addProperty("joinDelaySeconds", joinDelaySeconds);
        root.addProperty("sendFairPlayCodes", sendFairPlayCodes);
        return GSON.toJson(root) + "\n";
    }
}
