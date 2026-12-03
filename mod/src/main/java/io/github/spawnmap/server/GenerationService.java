package io.github.spawnmap.server;

import com.mapsyncer.config.LayerPlan;
import com.mapsyncer.config.RegionGenerationPlanner;
import com.mapsyncer.mca.DimensionTypeInfo;
import com.mapsyncer.mca.convert.scan.RegionScanPass;
import com.mapsyncer.util.DimensionPathMapping;
import com.mapsyncer.util.NamedThreadFactory;
import io.github.spawnmap.area.Area;
import io.github.spawnmap.area.AreaRegionConverter;
import io.github.spawnmap.area.AreaRegionConverter.LayerOutput;
import io.github.spawnmap.area.RegionPos;
import io.github.spawnmap.protocol.ProtocolException;
import io.github.spawnmap.protocol.RegionEntry;
import io.github.spawnmap.protocol.RegionKey;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Generates the Xaero snapshot of one configured dimension.
 *
 * <p>Threading: {@link #generate}, {@link #status} and {@link #onServerStopping} run on the server thread, which owns
 * {@link #current}. The server thread saves all chunks, then hands the region list to a fresh executor with
 * {@code generationThreads} daemon threads named {@code spawnmap-gen-N}. Generation threads read only the .mca files
 * and static block data ({@link McBlockLookup}); they never touch a level. They write into a per-job staging
 * directory. When every region is done, the result goes back to the server thread, which moves the staged files into
 * the cache, writes the manifest atomically, cancels running deliveries of the dimension and reloads the cache.
 *
 * <p>If the server stops first, the executor is shut down and the result is discarded: the manifest and the cache
 * files it names stay exactly as they were.
 */
public final class GenerationService {
    private static final Logger LOGGER = ServerRuntime.LOGGER;
    static final long RETRY_DELAY_MS = 2000;
    private static final long SHUTDOWN_WAIT_SECONDS = 10;

    private static final GenerationService INSTANCE = new GenerationService();

    public static GenerationService get() {
        return INSTANCE;
    }

    private enum Outcome { OK, FAILED, SKIPPED }

    private record RegionResult(RegionPos pos, Outcome outcome, List<RegionEntry> entries) {
        static RegionResult of(RegionPos pos, Outcome outcome) {
            return new RegionResult(pos, outcome, List.of());
        }
    }

    private static final class Job {
        final MinecraftServer server;
        final String dimension;
        final Area area;
        final Path worldDir;
        final Path regionDir;
        final Path stagingDir;
        final DimensionTypeInfo info;
        final List<RegionScanPass> passes;
        final List<RegionPos> regions;
        final ExecutorService executor;
        final CommandSourceStack source;
        final long startNanos = System.nanoTime();
        final AtomicInteger done = new AtomicInteger();
        volatile boolean cancelled;

        Job(MinecraftServer server, String dimension, Area area, Path worldDir, Path regionDir, Path stagingDir,
            DimensionTypeInfo info, List<RegionScanPass> passes, List<RegionPos> regions, ExecutorService executor,
            CommandSourceStack source) {
            this.server = server;
            this.dimension = dimension;
            this.area = area;
            this.worldDir = worldDir;
            this.regionDir = regionDir;
            this.stagingDir = stagingDir;
            this.info = info;
            this.passes = passes;
            this.regions = regions;
            this.executor = executor;
            this.source = source;
        }
    }

    /** Server thread only. */
    private Job current;

    private GenerationService() {
    }

    /** Layers per dimension (global constraints): nether surface + cave layer, everything else surface only. */
    static LayerPlan layerPlan(String dimension) {
        if ("minecraft:the_nether".equals(dimension)) {
            return LayerPlan.mixed(LayerPlan.DEFAULT_CAVE_START);
        }
        return LayerPlan.surfaceOnly();
    }

    public boolean isRunning() {
        return current != null;
    }

    /** One German status line, or null when idle. Server thread. */
    public String status() {
        Job job = current;
        if (job == null) {
            return null;
        }
        return "läuft für " + job.dimension + " (" + job.done.get() + "/" + job.regions.size() + " Regionen, "
            + seconds(job.startNanos) + ")";
    }

    /**
     * Starts a generation for {@code dim}. Must run on the server thread. Refuses (German failure message, returns
     * false) on non-dedicated servers, while another generation runs, for unconfigured dimensions and when SpawnMap
     * is inactive.
     */
    public boolean generate(ResourceKey<Level> dim, CommandSourceStack source) {
        MinecraftServer server = source.getServer();
        if (!server.isSameThread()) {
            throw new IllegalStateException("generate must run on the server thread");
        }
        if (!server.isDedicatedServer()) {
            source.sendFailure(Component.literal("SpawnMap läuft nur auf Dedicated Servern."));
            return false;
        }
        if (current != null) {
            source.sendFailure(Component.literal("Es läuft bereits eine Erzeugung: " + status()
                + ". Bitte warten, bis sie fertig ist."));
            return false;
        }
        ServerRuntime runtime = ServerRuntime.get();
        if (!runtime.isActive()) {
            source.sendFailure(Component.literal(
                "SpawnMap ist nicht aktiv (Konfiguration ungültig?). Bitte Konfiguration prüfen und '/spawnmap reload' ausführen."));
            return false;
        }
        String dimension = dim.identifier().toString();
        Area area = runtime.config().areas().get(dimension);
        if (area == null) {
            source.sendFailure(Component.literal("Für " + dimension + " ist in der Konfiguration kein Gebiet festgelegt."));
            return false;
        }
        long count = area.regionCount();
        if (count > ServerConfig.MAX_REGIONS_PER_DIMENSION) {
            source.sendFailure(Component.literal("Das Gebiet von " + dimension + " umfasst " + count
                + " Regionen; erlaubt sind höchstens " + ServerConfig.MAX_REGIONS_PER_DIMENSION + "."));
            return false;
        }
        ServerLevel level = server.getLevel(dim);
        if (level == null) {
            source.sendFailure(Component.literal("Die Dimension " + dimension + " existiert auf diesem Server nicht."));
            return false;
        }
        DimensionTypeInfo info = McBlockLookup.fromDimensionType(level.dimensionType());
        List<RegionScanPass> passes = RegionGenerationPlanner.plan(layerPlan(dimension), info);
        Path worldDir = runtime.worldDir();

        source.sendSuccess(() -> Component.literal("SpawnMap: Speichere alle Chunks ..."), false);
        try {
            server.saveAllChunks(false, true, true);
        } catch (RuntimeException e) {
            LOGGER.error("[SpawnMap] Chunks konnten vor der Erzeugung nicht gespeichert werden.", e);
            source.sendFailure(Component.literal("Chunks konnten nicht gespeichert werden: " + e.getMessage()
                + ". Erzeugung abgebrochen."));
            return false;
        }

        Path regionDir = DimensionPathMapping.getInstance().detectRegionDir(worldDir, dimension);
        Path stagingDir = CachePaths.stagingRoot(worldDir).resolve(Long.toString(System.currentTimeMillis()));
        int threads = runtime.config().generationThreads();
        ExecutorService executor = Executors.newFixedThreadPool(threads, new NamedThreadFactory("spawnmap-gen", true));
        Job job = new Job(server, dimension, area, worldDir, regionDir, stagingDir, info, passes, area.regions(),
            executor, source);
        current = job;

        LOGGER.info("[SpawnMap] Erzeugung für {} gestartet: {} Regionen, {} Ebene(n), {} Thread(s), Regionsordner {}.",
            dimension, job.regions.size(), passes.size(), threads, regionDir);
        source.sendSuccess(() -> Component.literal("SpawnMap: Erzeugung für " + dimension + " gestartet ("
            + job.regions.size() + " Regionen, " + threads + " Thread(s))."), false);

        try {
            CompletableFuture.runAsync(() -> clearStaging(job), executor)
                .thenCompose(ignored -> {
                    List<CompletableFuture<RegionResult>> futures = new ArrayList<>();
                    for (RegionPos pos : job.regions) {
                        futures.add(CompletableFuture.supplyAsync(() -> processRegion(job, pos), executor)
                            .exceptionally(t -> {
                                LOGGER.warn("[SpawnMap] Region r.{}.{}.mca ({}) fehlgeschlagen.",
                                    pos.rx(), pos.rz(), job.dimension, t);
                                return RegionResult.of(pos, Outcome.FAILED);
                            }));
                    }
                    return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                        .thenApply(v -> futures.stream().map(CompletableFuture::join).toList());
                })
                .whenComplete((results, error) -> job.server.execute(() -> finish(job, results, error)));
        } catch (RejectedExecutionException e) {
            current = null;
            abort(job);
            source.sendFailure(Component.literal("Erzeugung konnte nicht gestartet werden: " + e.getMessage()));
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ generation threads

    /** Removes leftovers of earlier (aborted) jobs. Runs before any region task of this job. */
    private static void clearStaging(Job job) {
        Path root = CachePaths.stagingRoot(job.worldDir);
        if (!Files.isDirectory(root)) {
            return;
        }
        try (Stream<Path> children = Files.list(root)) {
            for (Path child : children.toList()) {
                deleteTree(child);
            }
        } catch (IOException | UncheckedIOException e) {
            LOGGER.warn("[SpawnMap] Alte Zwischendateien in {} konnten nicht gelöscht werden: {}", root, e.getMessage());
        }
    }

    private static RegionResult processRegion(Job job, RegionPos pos) {
        try {
            return convertRegion(job, pos);
        } finally {
            job.done.incrementAndGet();
        }
    }

    private static RegionResult convertRegion(Job job, RegionPos pos) {
        if (job.cancelled || Thread.currentThread().isInterrupted()) {
            return RegionResult.of(pos, Outcome.FAILED);
        }
        String fileName = "r." + pos.rx() + "." + pos.rz() + ".mca";
        Path mca = job.regionDir == null ? null : job.regionDir.resolve(fileName);
        if (mca == null || !Files.isRegularFile(mca)) {
            return RegionResult.of(pos, Outcome.SKIPPED);
        }
        List<LayerOutput> layers;
        try {
            layers = convert(job, mca, pos);
        } catch (IOException | RuntimeException first) {
            LOGGER.warn("[SpawnMap] {} ({}) konnte nicht gelesen werden ({}); neuer Versuch in 2 s.",
                fileName, job.dimension, first.toString());
            try {
                Thread.sleep(RETRY_DELAY_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return RegionResult.of(pos, Outcome.FAILED);
            }
            if (job.cancelled) {
                return RegionResult.of(pos, Outcome.FAILED);
            }
            try {
                layers = convert(job, mca, pos);
            } catch (IOException | RuntimeException second) {
                LOGGER.warn("[SpawnMap] {} ({}) ist auch beim zweiten Versuch fehlgeschlagen.",
                    fileName, job.dimension, second);
                return RegionResult.of(pos, Outcome.FAILED);
            }
        }
        if (layers.isEmpty()) {
            return RegionResult.of(pos, Outcome.SKIPPED); // no map data inside the area
        }
        List<RegionEntry> entries = new ArrayList<>();
        try {
            for (LayerOutput layer : layers) {
                RegionKey key = new RegionKey(job.dimension, layer.caveLayer(), pos.rx(), pos.rz());
                byte[] zip = layer.zip();
                RegionEntry entry = new RegionEntry(key, sha256Hex(zip), zip.length);
                AtomicFiles.write(CachePaths.regionFile(job.stagingDir, key), zip);
                entries.add(entry);
            }
        } catch (IOException | ProtocolException | IllegalArgumentException e) {
            LOGGER.warn("[SpawnMap] {} ({}) konnte nicht gespeichert werden.", fileName, job.dimension, e);
            return RegionResult.of(pos, Outcome.FAILED);
        }
        return new RegionResult(pos, Outcome.OK, entries);
    }

    private static List<LayerOutput> convert(Job job, Path mca, RegionPos pos) throws IOException {
        return AreaRegionConverter.convert(mca, pos.rx(), pos.rz(), job.info, job.passes, McBlockLookup.INSTANCE,
            job.area);
    }

    // ------------------------------------------------------------------ server thread

    private void finish(Job job, List<RegionResult> results, Throwable error) {
        if (job != current || job.cancelled) {
            return; // server stopping or superseded: discard, manifest untouched
        }
        current = null;
        job.executor.shutdown();
        String duration = seconds(job.startNanos);
        ServerRuntime runtime = ServerRuntime.get();
        if (error != null || results == null) {
            LOGGER.error("[SpawnMap] Erzeugung für {} abgebrochen.", job.dimension, error);
            report(job, false, "SpawnMap: Erzeugung für " + job.dimension + " abgebrochen: "
                + (error == null ? "unbekannter Fehler" : error.toString()) + ". Bisherige Daten bleiben erhalten.");
            deleteTree(job.stagingDir);
            return;
        }
        if (!runtime.isActive() || !job.worldDir.equals(runtime.worldDir())) {
            report(job, false, "SpawnMap: Erzeugung für " + job.dimension
                + " verworfen, weil SpawnMap nicht mehr aktiv ist. Bisherige Daten bleiben erhalten.");
            deleteTree(job.stagingDir);
            return;
        }

        if (results.stream().noneMatch(r -> r.outcome() == Outcome.OK)) {
            // Nothing generated: never replace a working manifest entry with an empty one. Cache untouched.
            long failedNow = results.stream().filter(r -> r.outcome() == Outcome.FAILED).count();
            long skippedNow = results.size() - failedNow;
            String why = failedNow > 0
                ? "alle Regionen mit Daten sind fehlgeschlagen (Details im Server-Log)"
                : "im Gebiet wurden keine Regionsdateien mit Kartendaten gefunden (Regionsordner " + job.regionDir
                    + "); ist das Gebiet schon erzeugt bzw. vorgeneriert?";
            report(job, false, "SpawnMap: Für " + job.dimension + " wurde nichts erzeugt (0 OK, " + failedNow
                + " fehlgeschlagen, " + skippedNow + " übersprungen, Dauer " + duration + "): " + why
                + ". Manifest und Cache bleiben unverändert.");
            deleteTree(job.stagingDir);
            return;
        }

        int ok = 0;
        int failed = 0;
        int skipped = 0;
        Path cacheRoot = CachePaths.cacheRoot(job.worldDir);
        List<RegionEntry> entries = new ArrayList<>();
        for (RegionResult r : results) {
            switch (r.outcome()) {
                case SKIPPED -> skipped++;
                case FAILED -> failed++;
                case OK -> {
                    if (moveIntoCache(job, cacheRoot, r.entries())) {
                        entries.addAll(r.entries());
                        ok++;
                    } else {
                        failed++;
                    }
                }
            }
        }
        deleteTree(job.stagingDir);

        String counts = ok + " OK, " + failed + " fehlgeschlagen, " + skipped + " übersprungen, Dauer " + duration;
        if (ok == 0) {
            // Every OK region failed to move into the cache; some of its files may already have moved.
            report(job, false, "SpawnMap: Erzeugung für " + job.dimension + " fehlgeschlagen (" + counts
                + "): keine Region konnte in den Cache übernommen werden. Manifest unverändert, der Cache kann aber"
                + " teilweise ersetzt sein; bitte '/spawnmap generate " + job.dimension + "' erneut ausführen.");
            return;
        }
        entries.sort(Comparator.comparingInt((RegionEntry e) -> e.key().layer())
            .thenComparingInt(e -> e.key().rx()).thenComparingInt(e -> e.key().rz()));
        Path manifestFile = CachePaths.manifestFile(job.worldDir);
        Map<String, Manifest.DimensionManifest> dims = new LinkedHashMap<>(Manifest.load(manifestFile).dimensions());
        dims.put(job.dimension, new Manifest.DimensionManifest(System.currentTimeMillis(), job.area, entries));
        try {
            new Manifest(dims).save(manifestFile);
        } catch (IOException | RuntimeException e) {
            LOGGER.error("[SpawnMap] Manifest {} konnte nicht geschrieben werden.", manifestFile, e);
            report(job, false, "SpawnMap: Manifest konnte nicht geschrieben werden: " + e.getMessage()
                + ". Die Cache-Dateien von " + job.dimension + " wurden bereits teilweise ersetzt und passen nicht"
                + " mehr zum bisherigen Manifest; bitte '/spawnmap generate " + job.dimension + "' erneut ausführen.");
            return;
        }
        runtime.cancelDimension(job.dimension);
        runtime.reloadCache();
        report(job, true, "SpawnMap: Erzeugung für " + job.dimension + " fertig: Regionen " + counts + ".");
    }

    /** Moves all staged layer files of one region into the cache. Small renames on the same volume. */
    private static boolean moveIntoCache(Job job, Path cacheRoot, List<RegionEntry> entries) {
        try {
            for (RegionEntry entry : entries) {
                Path from = CachePaths.regionFile(job.stagingDir, entry.key());
                Path to = CachePaths.regionFile(cacheRoot, entry.key());
                Files.createDirectories(to.getParent());
                try {
                    Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            return true;
        } catch (IOException | IllegalArgumentException e) {
            LOGGER.warn("[SpawnMap] Region {} konnte nicht in den Cache übernommen werden: {}",
                entries.isEmpty() ? "?" : entries.get(0).key(), e.toString());
            return false;
        }
    }

    private static void report(Job job, boolean success, String message) {
        if (success) {
            LOGGER.info("[SpawnMap] {}", message);
            job.source.sendSuccess(() -> Component.literal(message), false);
        } else {
            LOGGER.warn("[SpawnMap] {}", message);
            job.source.sendFailure(Component.literal(message));
        }
    }

    /** SERVER_STOPPING: stop the executor, wait up to 10 s, and drop the result. Never writes a manifest. */
    public void onServerStopping() {
        Job job = current;
        current = null;
        if (job == null) {
            return;
        }
        LOGGER.warn("[SpawnMap] Server stoppt: Erzeugung für {} wird abgebrochen, das Manifest bleibt unverändert.",
            job.dimension);
        abort(job);
        try {
            if (!job.executor.awaitTermination(SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS)) {
                LOGGER.warn("[SpawnMap] Erzeugungs-Threads haben nach {} s noch nicht beendet (Daemon-Threads, kein Einfluss auf das Manifest).",
                    SHUTDOWN_WAIT_SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void abort(Job job) {
        job.cancelled = true;
        job.executor.shutdownNow();
    }

    // ------------------------------------------------------------------ helpers

    private static void deleteTree(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        } catch (IOException | UncheckedIOException e) {
            LOGGER.debug("[SpawnMap] Zwischendateien {} konnten nicht vollständig gelöscht werden: {}", root, e.getMessage());
        }
    }

    private static String seconds(long startNanos) {
        return String.format(Locale.ROOT, "%.1f s", (System.nanoTime() - startNanos) / 1e9);
    }

    private static String sha256Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
