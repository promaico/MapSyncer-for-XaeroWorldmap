package io.github.spawnmap.server;

import io.github.spawnmap.area.Area;
import io.github.spawnmap.delivery.DeliveryPlanner;
import io.github.spawnmap.protocol.Limits;
import io.github.spawnmap.protocol.ProtocolException;
import io.github.spawnmap.protocol.RegionEntry;
import io.github.spawnmap.protocol.RegionKey;
import io.github.spawnmap.protocol.RegionPart;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * In-memory cache of the generated region zips, already split into parts. The parts are immutable after loading and
 * are shared by every player's queue, so a queued delivery costs no extra copy of the data.
 *
 * <p>{@link #load} runs on the IO executor; {@link #swap} and all readers run on the server thread. The snapshot
 * reference is volatile and replaced as a whole, never mutated.
 */
public final class DeliveryService {

    public record CachedRegion(RegionEntry entry, List<RegionPart> parts) {
        public CachedRegion {
            parts = List.copyOf(parts);
        }
    }

    /** Immutable: regions in manifest order, plus the area each loaded dimension was generated (and loaded) for. */
    public record Snapshot(Map<RegionKey, CachedRegion> regions, Map<String, Area> areas) {
        public static final Snapshot EMPTY = new Snapshot(Map.of(), Map.of());

        public Snapshot {
            regions = Collections.unmodifiableMap(new LinkedHashMap<>(regions));
            areas = Collections.unmodifiableMap(new LinkedHashMap<>(areas));
        }
    }

    private volatile Snapshot snapshot = Snapshot.EMPTY;

    public Snapshot snapshot() {
        return snapshot;
    }

    public void swap(Snapshot next) {
        snapshot = next == null ? Snapshot.EMPTY : next;
    }

    public CachedRegion region(RegionKey key) {
        return snapshot.regions().get(key);
    }

    /** Entries of the given dimensions, in manifest order, at most {@link Limits#MAX_REGIONS}. */
    public List<RegionEntry> offerFor(Set<String> enabledDimensions) {
        List<RegionEntry> out = new ArrayList<>();
        for (CachedRegion r : snapshot.regions().values()) {
            if (enabledDimensions.contains(r.entry().key().dimension())) {
                if (out.size() >= Limits.MAX_REGIONS) {
                    break;
                }
                out.add(r.entry());
            }
        }
        return out;
    }

    /**
     * Reads the manifest and every cache file it names. Only dimensions that are in the current config with exactly
     * the area they were generated with are loaded (the area mask is applied at generation time, so data generated
     * for another area must not be sent). A file that is missing, has the wrong size or the wrong SHA-256 is skipped
     * with one WARN line. Never throws.
     */
    public static Snapshot load(Path worldDir, Map<String, Area> configAreas, int partSize, Logger log) {
        Manifest manifest = Manifest.load(CachePaths.manifestFile(worldDir));
        Path cacheRoot = CachePaths.cacheRoot(worldDir);
        Map<RegionKey, CachedRegion> regions = new LinkedHashMap<>();
        Map<String, Area> loadedAreas = new LinkedHashMap<>();
        int skipped = 0;
        for (Map.Entry<String, Manifest.DimensionManifest> dim : manifest.dimensions().entrySet()) {
            Area configured = configAreas.get(dim.getKey());
            if (configured == null) {
                log.info("[SpawnMap] Dimension {} steht im Manifest, aber nicht in der Konfiguration; sie wird nicht angeboten.", dim.getKey());
                continue;
            }
            if (!configured.equals(dim.getValue().area())) {
                log.warn("[SpawnMap] Das Gebiet von {} wurde seit der Erzeugung geändert; bitte '/spawnmap generate {}' ausführen. Bis dahin wird nichts angeboten.",
                    dim.getKey(), dim.getKey());
                continue;
            }
            loadedAreas.put(dim.getKey(), configured);
            for (RegionEntry entry : dim.getValue().regions()) {
                RegionKey key = entry.key();
                if (!key.dimension().equals(dim.getKey()) || !configured.intersectsRegion(key.rx(), key.rz())) {
                    log.warn("[SpawnMap] Manifest-Eintrag {} liegt außerhalb des Gebiets und wird übersprungen.", key);
                    skipped++;
                    continue;
                }
                CachedRegion cached = read(cacheRoot, entry, partSize, log);
                if (cached == null) {
                    skipped++;
                } else {
                    regions.put(key, cached);
                }
            }
        }
        log.info("[SpawnMap] Cache geladen: {} Regionen, {} übersprungen.", regions.size(), skipped);
        return new Snapshot(regions, loadedAreas);
    }

    private static CachedRegion read(Path cacheRoot, RegionEntry entry, int partSize, Logger log) {
        Path file;
        try {
            file = CachePaths.regionFile(cacheRoot, entry.key());
        } catch (IllegalArgumentException e) {
            log.warn("[SpawnMap] Ungültiger Cache-Pfad für {}: {}", entry.key(), e.getMessage());
            return null;
        }
        try {
            if (!Files.isRegularFile(file)) {
                log.warn("[SpawnMap] Cache-Datei fehlt: {}", file);
                return null;
            }
            long size = Files.size(file);
            if (size != entry.size() || size < 1 || size > Limits.MAX_REGION_BYTES) {
                log.warn("[SpawnMap] Cache-Datei {} hat {} Bytes, erwartet {}; übersprungen.", file, size, entry.size());
                return null;
            }
            byte[] data = Files.readAllBytes(file);
            if (!sha256Hex(data).equals(entry.sha256Hex())) {
                log.warn("[SpawnMap] SHA-256 von {} passt nicht zum Manifest; übersprungen.", file);
                return null;
            }
            return new CachedRegion(entry, DeliveryPlanner.split(entry, data, partSize));
        } catch (IOException | ProtocolException e) {
            log.warn("[SpawnMap] Cache-Datei {} konnte nicht geladen werden: {}", file, e.getMessage());
            return null;
        }
    }

    private static String sha256Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
