package io.github.spawnmap.server;

import com.mapsyncer.util.NamedThreadFactory;
import io.github.spawnmap.area.Area;
import io.github.spawnmap.delivery.DeliveryPlanner;
import io.github.spawnmap.net.HelloGate;
import io.github.spawnmap.net.RequestPolicy;
import io.github.spawnmap.net.Payloads;
import io.github.spawnmap.protocol.Done;
import io.github.spawnmap.protocol.Hello;
import io.github.spawnmap.protocol.Limits;
import io.github.spawnmap.protocol.ProtocolCodec;
import io.github.spawnmap.protocol.ProtocolException;
import io.github.spawnmap.protocol.RegionEntry;
import io.github.spawnmap.protocol.RegionKey;
import io.github.spawnmap.protocol.RegionPart;
import io.github.spawnmap.protocol.Request;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Server side of SpawnMap: handshake, request validation and tick-driven delivery.
 *
 * <p>Threading: every method runs on the server thread (callers in {@code SpawnMapMod} hop there if needed). The only
 * other thread is the single daemon {@code spawnmap-io} executor, which reads the cache and hands the result back via
 * {@code server.execute}.
 *
 * <p>Vanilla safety: a player gets a session only if {@code canSend(player, Hello.TYPE)}; every send re-checks
 * {@code canSend} for that exact payload type. The fair-play message is an ordinary system chat message.
 */
public final class ServerRuntime {
    public static final Logger LOGGER = LoggerFactory.getLogger("spawnmap");
    /** Ruling R11: hard cap on parts sent per server tick, on top of the token buckets. */
    public static final int MAX_PARTS_PER_TICK = 64;
    private static final int TICKS_PER_SECOND = 20;
    private static final String[] FAIR_PLAY_CODES = {
        "§f§a§i§r§x§a§e§r§o",
        "§x§a§e§r§o§m§m§n§e§t§h§e§r§i§s§f§a§i§r",
        "§x§a§e§r§o§w§m§n§e§t§h§e§r§i§s§f§a§i§r",
    };

    private static final ServerRuntime INSTANCE = new ServerRuntime();

    public static ServerRuntime get() {
        return INSTANCE;
    }

    private static final class Session {
        /** Ticks until the Hello is sent; negative once it has been handled. */
        int helloTicks;
        /** What the Hello offered this player; empty before the Hello. */
        Map<RegionKey, RegionEntry> offered = Map.of();
        /** R13: Hello-before-Request, one in flight, one further Request per 300 s after Done. */
        final RequestPolicy policy = new RequestPolicy(System::nanoTime);
        boolean dropped;
        int requested;
        int completed;
        /** The offer changed after this player was greeted: send a new Hello once the policy allows it. */
        boolean regreet;

        Session(int helloTicks) {
            this.helloTicks = helloTicks;
        }
    }

    private final DeliveryService delivery = new DeliveryService();
    private final Map<UUID, Session> sessions = new LinkedHashMap<>();
    /** Players that already produced one WARN line; cleared on leave. */
    private final Set<UUID> warned = new HashSet<>();

    private MinecraftServer server;
    private Path worldDir;
    private ExecutorService io;
    private ServerConfig config;
    private ServerState state;
    private DeliveryPlanner planner;
    private boolean active;
    private long cacheEpoch;

    private ServerRuntime() {
    }

    // ------------------------------------------------------------------ lifecycle

    public void onServerStarted(MinecraftServer srv) {
        if (!srv.isDedicatedServer()) {
            // Singleplayer/LAN support was removed: never hand map data to LAN guests.
            LOGGER.info("[SpawnMap] Kein Dedicated Server: SpawnMap ist hier inaktiv.");
            return;
        }
        this.server = srv;
        this.worldDir = srv.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        this.io = Executors.newSingleThreadExecutor(new NamedThreadFactory("spawnmap-io", true));
        try {
            reloadConfig();
            LOGGER.info("[SpawnMap] Aktiv. Freigeschaltete Dimensionen: {}", enabledDimensions());
        } catch (ConfigException e) {
            LOGGER.error("[SpawnMap] Ungültige Konfiguration {}: {} SpawnMap bleibt deaktiviert, bis die Datei korrigiert und '/spawnmap reload' ausgeführt wurde.",
                configFile(), e.getMessage());
        } catch (RuntimeException e) {
            LOGGER.error("[SpawnMap] Start fehlgeschlagen; SpawnMap bleibt deaktiviert.", e);
            active = false;
        }
    }

    public void onServerStopping() {
        active = false;
        sessions.clear();
        warned.clear();
        planner = null;
        cacheEpoch++;
        delivery.swap(DeliveryService.Snapshot.EMPTY);
        if (io != null) {
            io.shutdownNow();
            io = null;
        }
        server = null;
        config = null;
        state = null;
        worldDir = null;
    }

    /**
     * Re-reads {@code config/spawnmap-server.json}. On an invalid file the previous config stays in effect and the
     * {@link ConfigException} (German message) propagates to the caller. A valid file also recovers a runtime that
     * was disabled at start.
     */
    public void reloadConfig() throws ConfigException {
        if (server == null) {
            throw new IllegalStateException("server not started");
        }
        ServerConfig next = ServerConfig.load(configFile());
        ServerConfig previous = config;
        boolean wasActive = active;
        config = next;
        if (state == null) {
            state = ServerState.load(CachePaths.stateFile(worldDir), next.enabledByDefault());
        }
        if (previous != null) {
            for (Map.Entry<String, Area> e : previous.areas().entrySet()) {
                if (!e.getValue().equals(next.areas().get(e.getKey()))) {
                    cancelDimension(e.getKey());
                }
            }
        }
        if (planner == null || previous == null || !previous.delivery().equals(next.delivery())) {
            if (planner != null) {
                finishAllInFlight();
            }
            planner = new DeliveryPlanner(next.delivery());
        }
        active = true;
        reloadCache();
        if (!wasActive) {
            for (ServerPlayer player : new ArrayList<>(server.getPlayerList().getPlayers())) {
                startSession(player);
            }
        }
    }

    /** Re-reads manifest and cache on the IO executor and swaps the in-memory cache on the server thread. */
    public void reloadCache() {
        if (!active || io == null) {
            return;
        }
        long epoch = ++cacheEpoch;
        MinecraftServer srv = server;
        Path world = worldDir;
        Map<String, Area> areas = config.areas();
        int partSize = config.delivery().partSizeBytes();
        try {
            io.execute(() -> {
                DeliveryService.Snapshot loaded;
                try {
                    loaded = DeliveryService.load(world, areas, partSize, LOGGER);
                } catch (RuntimeException e) {
                    LOGGER.error("[SpawnMap] Cache konnte nicht geladen werden.", e);
                    return;
                }
                srv.execute(() -> {
                    if (server == srv && active && epoch == cacheEpoch) {
                        delivery.swap(loaded);
                        scheduleRegreet();
                    }
                });
            });
        } catch (RejectedExecutionException e) {
            LOGGER.debug("[SpawnMap] IO executor already stopped", e);
        }
    }

    // ------------------------------------------------------------------ players

    public void onJoin(ServerPlayer player) {
        if (!dedicated()) {
            return;
        }
        if (config == null || config.sendFairPlayCodes()) {
            player.sendSystemMessage(Component.literal(String.join("", FAIR_PLAY_CODES)));
        }
        if (active) {
            startSession(player);
        }
    }

    private void startSession(ServerPlayer player) {
        // A vanilla client never registers spawnmap:hello, so it never gets a session and never a packet.
        if (!ServerPlayNetworking.canSend(player, Payloads.Hello.TYPE)) {
            return;
        }
        sessions.put(player.getUUID(), new Session(config.joinDelaySeconds() * TICKS_PER_SECOND));
    }

    public void onLeave(UUID player) {
        sessions.remove(player);
        warned.remove(player);
        if (planner != null) {
            planner.removePlayer(player);
        }
    }

    /** Called with the raw payload bytes; decodes and dispatches. Malformed data drops the session (no kick). */
    public void onRequestBytes(ServerPlayer player, byte[] bytes) {
        if (!active || !dedicated()) {
            return;
        }
        Request request;
        try {
            request = ProtocolCodec.decode(bytes, Request.class);
        } catch (ProtocolException e) {
            reject(player.getUUID(), player, "Fehlerhafte Anfrage: " + e.getMessage());
            return;
        }
        onRequest(player, request);
    }

    public void onRequest(ServerPlayer player, Request request) {
        if (!active || !dedicated()) {
            return;
        }
        UUID id = player.getUUID();
        Session session = sessions.get(id);
        if (session == null || session.dropped) {
            return;
        }
        Optional<String> error = session.policy.check();
        if (error.isEmpty()) {
            int alreadyQueued = session.policy.inFlight() ? 1 : 0;
            error = HelloGate.validateRequest(request, session.offered.keySet(), alreadyQueued);
        }
        if (error.isPresent()) {
            reject(id, player, error.get());
            return;
        }
        Set<String> enabled = offerableDimensions();
        List<RegionPart> parts = new ArrayList<>();
        int available = 0;
        Set<RegionKey> wanted = new LinkedHashSet<>(request.wanted());
        for (RegionKey key : wanted) {
            DeliveryService.CachedRegion region = delivery.region(key);
            RegionEntry offeredEntry = session.offered.get(key);
            if (region == null || !enabled.contains(key.dimension()) || offeredEntry == null
                || !region.entry().sha256Hex().equals(offeredEntry.sha256Hex())) {
                continue; // no longer available (disabled, regenerated, cache missing): counted as failed in Done
            }
            parts.addAll(region.parts());
            available++;
        }
        session.requested = wanted.size();
        session.completed = 0;
        session.policy.onAccepted();
        if (available == 0) {
            session.policy.onDone();
            sendDone(player, session);
            return;
        }
        planner.enqueue(id, parts);
    }

    // ------------------------------------------------------------------ tick

    public void tick() {
        if (!active || !dedicated()) {
            return;
        }
        greetDueSessions();
        List<DeliveryPlanner.Send> sends = planner.poll(System.nanoTime(), MAX_PARTS_PER_TICK);
        for (DeliveryPlanner.Send send : sends) {
            UUID id = send.player();
            Session session = sessions.get(id);
            if (session == null || session.dropped) {
                planner.removePlayer(id);
                continue;
            }
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) {
                onLeave(id);
                continue;
            }
            if (!ServerPlayNetworking.canSend(player, Payloads.Part.TYPE)) {
                drop(id, session);
                continue;
            }
            byte[] bytes = ProtocolCodec.encode(send.part());
            if (bytes.length > Limits.MAX_PAYLOAD_BYTES) {
                LOGGER.error("[SpawnMap] Teil von {} ist zu groß ({} Bytes); Lieferung an {} abgebrochen.",
                    send.part().key(), bytes.length, player.getScoreboardName());
                drop(id, session);
                continue;
            }
            ServerPlayNetworking.send(player, new Payloads.Part(bytes));
            if (send.part().partIndex() == send.part().partCount() - 1) {
                session.completed++;
            }
        }
        for (Map.Entry<UUID, Session> e : new ArrayList<>(sessions.entrySet())) {
            Session session = e.getValue();
            if (!session.dropped && session.policy.inFlight() && planner.isFinished(e.getKey())) {
                session.policy.onDone();
                ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
                if (player != null) {
                    sendDone(player, session);
                }
            }
        }
    }

    /**
     * Marks every online player who was already greeted (or skipped for lack of an offer) and whose offer now differs
     * from what the last Hello said. They get a new Hello from {@link #greetDueSessions} as soon as their request
     * policy allows it, so a generation or an enable reaches players without a rejoin. Players still waiting for
     * their first Hello need nothing: it is built from the current cache.
     */
    private void scheduleRegreet() {
        List<RegionEntry> offer = delivery.offerFor(offerableDimensions());
        if (offer.isEmpty()) {
            return;
        }
        Map<RegionKey, RegionEntry> next = new HashMap<>();
        for (RegionEntry entry : offer) {
            next.put(entry.key(), entry);
        }
        int marked = 0;
        for (Session session : sessions.values()) {
            if (session.dropped || session.helloTicks >= 0 || next.equals(session.offered)) {
                continue;
            }
            if (!session.regreet) {
                session.regreet = true;
                marked++;
            }
        }
        if (marked > 0) {
            LOGGER.info("[SpawnMap] Neues Angebot für {} Spieler, die schon online sind.", marked);
        }
    }

    private void greetDueSessions() {
        for (Map.Entry<UUID, Session> e : new ArrayList<>(sessions.entrySet())) {
            Session session = e.getValue();
            if (session.dropped) {
                continue;
            }
            if (session.helloTicks < 0) {
                if (session.regreet && session.policy.mayRegreet()) {
                    session.regreet = false;
                    ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
                    if (player == null) {
                        onLeave(e.getKey());
                        continue;
                    }
                    greet(player, session);
                }
                continue;
            }
            if (session.helloTicks > 0) {
                session.helloTicks--;
                continue;
            }
            session.helloTicks = -1;
            ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
            if (player == null) {
                onLeave(e.getKey());
                continue;
            }
            greet(player, session);
        }
    }

    private void greet(ServerPlayer player, Session session) {
        boolean canSend = ServerPlayNetworking.canSend(player, Payloads.Hello.TYPE);
        List<RegionEntry> offer = canSend ? delivery.offerFor(offerableDimensions()) : List.of();
        if (!HelloGate.shouldGreet(canSend, offer.isEmpty())) {
            return;
        }
        byte[] bytes = ProtocolCodec.encode(new Hello(Limits.PROTOCOL_VERSION, offer));
        if (bytes.length > Limits.MAX_LIST_MESSAGE_BYTES) {
            LOGGER.error("[SpawnMap] Angebot ist zu groß ({} Bytes); kein Hello an {}.", bytes.length, player.getScoreboardName());
            return;
        }
        Map<RegionKey, RegionEntry> offered = new HashMap<>();
        for (RegionEntry entry : offer) {
            offered.put(entry.key(), entry);
        }
        session.offered = offered;
        ServerPlayNetworking.send(player, new Payloads.Hello(bytes));
        session.policy.onHelloSent();
    }

    private void sendDone(ServerPlayer player, Session session) {
        if (!ServerPlayNetworking.canSend(player, Payloads.Done.TYPE)) {
            return;
        }
        int failed = Math.max(0, session.requested - session.completed);
        ServerPlayNetworking.send(player, new Payloads.Done(ProtocolCodec.encode(new Done(session.completed, failed))));
    }

    /** Cancels queued parts of every in-flight delivery and sends each player its Done. */
    private void finishAllInFlight() {
        for (Map.Entry<UUID, Session> e : sessions.entrySet()) {
            Session session = e.getValue();
            if (session.dropped || !session.policy.inFlight()) {
                continue;
            }
            session.policy.onDone();
            planner.removePlayer(e.getKey());
            ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
            if (player != null) {
                sendDone(player, session);
            }
        }
    }

    private void reject(UUID id, ServerPlayer player, String reason) {
        Session session = sessions.get(id);
        if (warned.add(id)) {
            LOGGER.warn("[SpawnMap] Anfrage von {} verworfen, Sitzung beendet: {}", player.getScoreboardName(), reason);
        }
        if (session != null) {
            drop(id, session);
        }
    }

    private void drop(UUID id, Session session) {
        session.dropped = true;
        session.offered = Map.of();
        if (planner != null) {
            planner.removePlayer(id);
        }
    }

    // ------------------------------------------------------------------ admin hooks (Task 8)

    /** Removes every queued part of {@code dimension}; affected players get their Done once their queue is empty. */
    public void cancelDimension(String dimension) {
        if (planner != null) {
            planner.cancelDimension(dimension);
        }
    }

    /** Persists the enabled flag of a configured dimension; disabling cancels its running deliveries. */
    public void setDimensionEnabled(String dimension, boolean enabled) throws IOException {
        if (!active) {
            throw new IllegalStateException("SpawnMap is not active");
        }
        if (!config.areas().containsKey(dimension)) {
            throw new IllegalArgumentException(dimension);
        }
        Set<String> next = new LinkedHashSet<>(state.enabledDimensions());
        if (enabled) {
            next.add(dimension);
        } else {
            next.remove(dimension);
        }
        ServerState updated = new ServerState(next);
        updated.save(CachePaths.stateFile(worldDir));
        state = updated;
        if (enabled) {
            scheduleRegreet();
        } else {
            cancelDimension(dimension);
        }
    }

    /** State ∩ configured areas: a dimension absent from the config is never offered. */
    public Set<String> enabledDimensions() {
        if (config == null || state == null) {
            return new LinkedHashSet<>();
        }
        Set<String> out = new LinkedHashSet<>(state.enabledDimensions());
        out.retainAll(config.areas().keySet());
        return out;
    }

    /**
     * Enabled dimensions whose cached data was loaded for exactly the currently configured area. Guards the window
     * between a config reload that changes an area and the asynchronous cache swap.
     */
    private Set<String> offerableDimensions() {
        Set<String> out = enabledDimensions();
        Map<String, Area> loaded = delivery.snapshot().areas();
        out.removeIf(dim -> !config.areas().get(dim).equals(loaded.get(dim)));
        return out;
    }

    /** True only on a started dedicated server; integrated/LAN servers never get a runtime. */
    private boolean dedicated() {
        return server != null && server.isDedicatedServer();
    }

    public boolean isActive() {
        return active;
    }

    public ServerConfig config() {
        return config;
    }

    public Path worldDir() {
        return worldDir;
    }

    public DeliveryService delivery() {
        return delivery;
    }

    public int activeDeliveries() {
        int n = 0;
        for (Session s : sessions.values()) {
            if (!s.dropped && s.policy.inFlight()) {
                n++;
            }
        }
        return n;
    }

    private static Path configFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("spawnmap-server.json");
    }
}
