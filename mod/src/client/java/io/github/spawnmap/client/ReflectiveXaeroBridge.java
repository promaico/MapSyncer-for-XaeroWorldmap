package io.github.spawnmap.client;

import com.mapsyncer.util.DimensionPathMapping;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * {@link XaeroBridge} over Xaero's World Map internals, by reflection only (Xaero is never a compile-time dependency).
 *
 * <p>Ported from MapSyncer (upstream {@code 04e5d9c}): the member set and the reload sequence come from
 * {@code libs/platform-api/.../XaeroReflectionHelper.java} and {@code libs/mc-26/.../MapPacketHandler.java}
 * ({@code triggerSingleRegionLoad}); the folder lookup from {@code XaeroMapIntegrator.resolveWorldDirectory},
 * {@code XaeroReflectionHelper.getSelectedMultiworld} and {@code XaeroMapDataHandler.findExistingMwDir} /
 * {@code isSafeMultiworld}; the rate-limited load queue from {@code MapPacketHandler.drainPendingLoadQueue}.
 * Unlike upstream, no runtime object is cached and region detection is never forced: every call walks from
 * {@code WorldMapSession.getCurrentSession()}, so nothing stale survives a reconnect.
 *
 * <p>All members are looked up once at construction. If Xaero is not loaded, or any member is missing,
 * {@link #available()} is false and one WARN names the missing member. Every call is guarded and must run on the
 * client thread.
 */
public final class ReflectiveXaeroBridge implements XaeroBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger("SpawnMap");
    static final String XAERO_MOD_ID = "xaeroworldmap";
    /** MapRegion.loadState: 4 = cleared, so requestLoad reads the region from disk again (upstream LOAD_STATE_CLEARED). */
    private static final byte LOAD_STATE_CLEARED = 4;

    private final boolean available;

    private Method getCurrentSession;          // static WorldMapSession.getCurrentSession()
    private Method getMapProcessor;            // WorldMapSession.getMapProcessor()
    private Method getMapSaveLoad;             // MapProcessor.getMapSaveLoad()
    private Method getMapWorld;                // MapProcessor.getMapWorld()
    private Method getLeafMapRegion;           // MapProcessor.getLeafMapRegion(int, int, int, boolean)
    private Method getMainId;                  // MapWorld.getMainId()
    private Method getDimensionsList;          // MapWorld.getDimensionsList()
    private Method getCurrentDimension;        // MapWorld.getCurrentDimension()
    private Method getMainFolderPath;          // MapDimension.getMainFolderPath()
    private Method getCurrentMultiworld;       // MapDimension.getCurrentMultiworld()
    private Method getRootFolder;              // static MapSaveLoad.getRootFolder(String)
    private Method requestLoad;                // MapSaveLoad.requestLoad(MapRegion, String, boolean)
    private Method isRegionDetectionComplete;  // MapSaveLoad.isRegionDetectionComplete() (read only; never set)
    private Method hasDoneRegionDetection;     // MapDimension.hasDoneRegionDetection()
    private Method cancelRefresh;              // MapRegion.cancelRefresh(MapProcessor)
    private Method setHasHadTerrain;           // MapRegion.setHasHadTerrain()
    private Field loadState;                   // MapRegion.loadState (byte)
    private Field shouldCache;                 // LeveledRegion.shouldCache (boolean)

    /** R14: current-dimension loads, drained one per client tick by {@link #tick()}. Client thread only. */
    private final RegionLoadQueue queue = new RegionLoadQueue();

    private ReflectiveXaeroBridge(boolean loaded) {
        this.available = loaded && lookup();
    }

    public static ReflectiveXaeroBridge create() {
        boolean loaded;
        try {
            loaded = FabricLoader.getInstance().isModLoaded(XAERO_MOD_ID);
        } catch (RuntimeException | LinkageError e) {
            loaded = false;
        }
        if (!loaded) {
            LOGGER.warn("[SpawnMap] Xaero's World Map ({}) is not installed; the SpawnMap client stays inactive.", XAERO_MOD_ID);
        }
        return new ReflectiveXaeroBridge(loaded);
    }

    private boolean lookup() {
        String member = "?";
        try {
            ClassLoader cl = ReflectiveXaeroBridge.class.getClassLoader();
            member = "class xaero.map.WorldMapSession";
            Class<?> session = Class.forName("xaero.map.WorldMapSession", false, cl);
            member = "class xaero.map.MapProcessor";
            Class<?> processor = Class.forName("xaero.map.MapProcessor", false, cl);
            member = "class xaero.map.file.MapSaveLoad";
            Class<?> saveLoad = Class.forName("xaero.map.file.MapSaveLoad", false, cl);
            member = "class xaero.map.region.MapRegion";
            Class<?> region = Class.forName("xaero.map.region.MapRegion", false, cl);
            member = "class xaero.map.region.LeveledRegion";
            Class<?> leveled = Class.forName("xaero.map.region.LeveledRegion", false, cl);
            member = "class xaero.map.world.MapWorld";
            Class<?> world = Class.forName("xaero.map.world.MapWorld", false, cl);
            member = "class xaero.map.world.MapDimension";
            Class<?> dimension = Class.forName("xaero.map.world.MapDimension", false, cl);

            member = "WorldMapSession.getCurrentSession()";
            getCurrentSession = staticMethod(session, "getCurrentSession");
            member = "WorldMapSession.getMapProcessor()";
            getMapProcessor = session.getMethod("getMapProcessor");
            member = "MapProcessor.getMapSaveLoad()";
            getMapSaveLoad = processor.getMethod("getMapSaveLoad");
            member = "MapProcessor.getMapWorld()";
            getMapWorld = processor.getMethod("getMapWorld");
            member = "MapProcessor.getLeafMapRegion(int,int,int,boolean)";
            getLeafMapRegion = processor.getMethod("getLeafMapRegion", int.class, int.class, int.class, boolean.class);
            member = "MapWorld.getMainId()";
            getMainId = world.getMethod("getMainId");
            member = "MapWorld.getDimensionsList()";
            getDimensionsList = world.getMethod("getDimensionsList");
            member = "MapWorld.getCurrentDimension()";
            getCurrentDimension = world.getMethod("getCurrentDimension");
            member = "MapDimension.getMainFolderPath()";
            getMainFolderPath = dimension.getMethod("getMainFolderPath");
            member = "MapDimension.getCurrentMultiworld()";
            getCurrentMultiworld = dimension.getMethod("getCurrentMultiworld");
            member = "MapSaveLoad.getRootFolder(String)";
            getRootFolder = staticMethod(saveLoad, "getRootFolder", String.class);
            member = "MapSaveLoad.requestLoad(MapRegion,String,boolean)";
            requestLoad = saveLoad.getMethod("requestLoad", region, String.class, boolean.class);
            member = "MapSaveLoad.isRegionDetectionComplete()";
            isRegionDetectionComplete = saveLoad.getMethod("isRegionDetectionComplete");
            member = "MapDimension.hasDoneRegionDetection()";
            hasDoneRegionDetection = dimension.getMethod("hasDoneRegionDetection");
            member = "MapRegion.cancelRefresh(MapProcessor)";
            cancelRefresh = region.getMethod("cancelRefresh", processor);
            member = "MapRegion.setHasHadTerrain()";
            setHasHadTerrain = region.getMethod("setHasHadTerrain");
            member = "MapRegion.loadState";
            loadState = field(region, "loadState", byte.class);
            member = "LeveledRegion.shouldCache";
            shouldCache = field(leveled, "shouldCache", boolean.class);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOGGER.warn("[SpawnMap] Xaero's World Map does not match (missing {}: {}); the SpawnMap client stays inactive.",
                member, e.toString());
            return false;
        }
    }

    private static Method staticMethod(Class<?> owner, String name, Class<?>... params) throws NoSuchMethodException {
        Method m = owner.getMethod(name, params);
        if (!Modifier.isStatic(m.getModifiers())) {
            throw new NoSuchMethodException(owner.getName() + "." + name + " is not static");
        }
        return m;
    }

    private static Field field(Class<?> owner, String name, Class<?> type) throws NoSuchFieldException {
        Field f = owner.getDeclaredField(name);
        if (f.getType() != type || Modifier.isStatic(f.getModifiers())) {
            throw new NoSuchFieldException(owner.getName() + "." + name + " has type " + f.getType().getName());
        }
        f.setAccessible(true);
        return f;
    }

    @Override
    public boolean available() {
        return available;
    }

    /** Xaero's folder for the current server (parent of the dimension folders), if Xaero has a world loaded. */
    public Optional<Path> serverDir() {
        if (!available) {
            return Optional.empty();
        }
        try {
            Object world = mapWorld();
            if (world == null) {
                return Optional.empty();
            }
            String mainId = (String) getMainId.invoke(world);
            if (mainId == null || mainId.isBlank()) {
                return Optional.empty();
            }
            Path root = (Path) getRootFolder.invoke(null, mainId);
            return Optional.ofNullable(root).map(p -> p.toAbsolutePath().normalize());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOGGER.debug("[SpawnMap] Xaero server folder unavailable", e);
            return Optional.empty();
        }
    }

    /** True once Xaero has a map folder for the dimension the player is in (the usual first-join wait). */
    public boolean currentDimensionReady() {
        if (!available) {
            return false;
        }
        try {
            Object world = mapWorld();
            Object current = world == null ? null : getCurrentDimension.invoke(world);
            String folder = current == null ? null : folderName(current);
            return folder != null && mwDir(folder).isPresent();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return false;
        }
    }

    @Override
    public Optional<Path> mwDir(String xaeroDimFolder) {
        if (!available || !DimensionPathMapping.isSafeXaeroFolder(xaeroDimFolder)) {
            return Optional.empty();
        }
        Optional<Path> root = serverDir();
        if (root.isEmpty()) {
            return Optional.empty();
        }
        Path dimDir = root.get().resolve(xaeroDimFolder);
        try {
            String selected = selectedMultiworld(xaeroDimFolder);
            if (selected != null && !selected.isEmpty()) {
                if (!isSafeMultiworld(selected)) {
                    LOGGER.warn("[SpawnMap] Ignoring unsafe Xaero map folder name {}", selected);
                    return Optional.empty();
                }
                Path mw = dimDir.resolve(selected);
                // Xaero's own choice for this dimension; it creates the same folder itself.
                Files.createDirectories(mw);
                return Optional.of(mw);
            }
            return findExistingMwDir(dimDir);
        } catch (ReflectiveOperationException | IOException | RuntimeException | LinkageError e) {
            LOGGER.debug("[SpawnMap] Xaero map folder for {} unavailable", xaeroDimFolder, e);
            return Optional.empty();
        }
    }

    /**
     * Ruling R14.
     * <ul>
     *   <li>Current dimension, Xaero's region detection not complete yet ({@code MapSaveLoad.isRegionDetectionComplete()}
     *       false): nothing to do, Xaero's own detection pass picks the file up. Returns true. Detection is never
     *       forced (forcing it would make Xaero skip detecting the player's own region files).</li>
     *   <li>Current dimension, detection complete: queued; {@link #tick()} loads at most one region per client tick
     *       (upstream's rate-limited pendingRegionLoads). Returns true.</li>
     *   <li>Another dimension: if Xaero already ran detection for it ({@code MapDimension.hasDoneRegionDetection()})
     *       the file is not picked up before the next join, so false (the session shows its hint); otherwise true.</li>
     * </ul>
     */
    @Override
    public boolean reloadRegion(String xaeroDimFolder, int layer, int rx, int rz) {
        if (!available) {
            return false;
        }
        try {
            Object processor = mapProcessor();
            Object world = processor == null ? null : getMapWorld.invoke(processor);
            if (world == null) {
                return false;
            }
            Object current = getCurrentDimension.invoke(world);
            if (current != null && xaeroDimFolder.equals(folderName(current))) {
                Object saveLoad = getMapSaveLoad.invoke(processor);
                if (saveLoad == null) {
                    return false;
                }
                if (!(boolean) isRegionDetectionComplete.invoke(saveLoad)) {
                    return true;
                }
                queue.enqueue(new RegionLoadQueue.Load(xaeroDimFolder, layer, rx, rz));
                return true;
            }
            Object other = dimension(world, xaeroDimFolder);
            return other == null || !(boolean) hasDoneRegionDetection.invoke(other);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOGGER.debug("[SpawnMap] Xaero reload of {} {} {},{} failed", xaeroDimFolder, layer, rx, rz, e);
            return false;
        }
    }

    /**
     * Client tick: loads at most one queued region of the current dimension (R14). The queue is cleared when the
     * dimension changes or Xaero has no world. Returns false only if a load was attempted and failed.
     */
    public boolean tick() {
        if (!available || queue.size() == 0) {
            return true;
        }
        RegionLoadQueue.Load load = null;
        try {
            Object processor = mapProcessor();
            Object world = processor == null ? null : getMapWorld.invoke(processor);
            Object current = world == null ? null : getCurrentDimension.invoke(world);
            String folder = current == null ? null : folderName(current);
            if (folder == null) {
                queue.clear();
                return true;
            }
            Optional<RegionLoadQueue.Load> next = queue.pollFor(folder);
            if (next.isEmpty()) {
                return true;
            }
            load = next.get();
            Object saveLoad = getMapSaveLoad.invoke(processor);
            if (saveLoad == null) {
                return false;
            }
            if (!(boolean) isRegionDetectionComplete.invoke(saveLoad)) {
                return true; // detection restarted: it finds the file itself
            }
            // upstream triggerSingleRegionLoad
            Object region = getLeafMapRegion.invoke(processor, load.layer(), load.rx(), load.rz(), true);
            if (region == null) {
                return false;
            }
            cancelRefresh.invoke(region, processor);
            shouldCache.setBoolean(region, true);
            setHasHadTerrain.invoke(region);
            loadState.setByte(region, LOAD_STATE_CLEARED);
            requestLoad.invoke(saveLoad, region, "spawnmap", true);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOGGER.debug("[SpawnMap] Xaero load of {} failed", load, e);
            return false;
        }
    }

    /** Drops every queued load (disconnect). */
    public void clearQueue() {
        queue.clear();
    }

    private Object dimension(Object world, String xaeroDimFolder) throws ReflectiveOperationException {
        Iterable<?> dims = (Iterable<?>) getDimensionsList.invoke(world);
        if (dims == null) {
            return null;
        }
        for (Object dim : dims) {
            if (xaeroDimFolder.equals(folderName(dim))) {
                return dim;
            }
        }
        return null;
    }

    private Object mapProcessor() throws ReflectiveOperationException {
        Object session = getCurrentSession.invoke(null);
        return session == null ? null : getMapProcessor.invoke(session);
    }

    private Object mapWorld() throws ReflectiveOperationException {
        Object processor = mapProcessor();
        return processor == null ? null : getMapWorld.invoke(processor);
    }

    private String folderName(Object dimension) throws ReflectiveOperationException {
        Path folder = (Path) getMainFolderPath.invoke(dimension);
        return folder == null || folder.getFileName() == null ? null : folder.getFileName().toString();
    }

    /** Upstream getSelectedMultiworld: "" = native save view, null = unknown. */
    private String selectedMultiworld(String xaeroDimFolder) throws ReflectiveOperationException {
        Object world = mapWorld();
        Object dim = world == null ? null : dimension(world, xaeroDimFolder);
        if (dim == null) {
            return null;
        }
        String selected = (String) getCurrentMultiworld.invoke(dim);
        return selected == null ? "" : selected;
    }

    /** Upstream XaeroMapDataHandler.isSafeMultiworld: one safe directory name. */
    static boolean isSafeMultiworld(String name) {
        return name != null && !name.isBlank() && !name.equals(".") && !name.equals("..")
            && !name.endsWith(".") && !name.endsWith(" ")
            && !name.matches(".*[\\\\/:*?\"<>|\\p{Cntrl}].*");
    }

    /** Upstream XaeroMapDataHandler.findExistingMwDir: the most recently modified mw$ folder of a dimension. */
    static Optional<Path> findExistingMwDir(Path dimDir) {
        if (!Files.isDirectory(dimDir)) {
            return Optional.empty();
        }
        try (Stream<Path> stream = Files.list(dimDir)) {
            return stream
                .filter(p -> p.getFileName().toString().startsWith("mw$"))
                .filter(p -> isSafeMultiworld(p.getFileName().toString()))
                .filter(p -> Files.isDirectory(p) && !Files.isSymbolicLink(p))
                .max(Comparator.comparingLong(ReflectiveXaeroBridge::lastModified));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    private static long lastModified(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0L;
        }
    }
}
