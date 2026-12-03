package io.github.spawnmap.client;

import com.mapsyncer.util.NamedThreadFactory;
import io.github.spawnmap.net.Payloads;
import io.github.spawnmap.protocol.Done;
import io.github.spawnmap.protocol.Hello;
import io.github.spawnmap.protocol.ProtocolCodec;
import io.github.spawnmap.protocol.ProtocolException;
import io.github.spawnmap.protocol.RegionPart;
import io.github.spawnmap.protocol.Request;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Client entrypoint. Registers the spawnmap:hello/part/done receivers, the disconnect hook and {@code /spawnmapclient sync},
 * and runs one {@link ClientSession} per connection.
 *
 * <p>Threading: all state here is touched on the client thread only (receivers and events are re-posted to it).
 * Disk work runs on the single daemon thread {@code SpawnMap-IO}; Xaero is called on the client thread only.
 *
 * <p>The Hello usually arrives before Xaero has opened its map for the server, and the ledger lives in Xaero's
 * server folder. So the Hello is parked until {@link ReflectiveXaeroBridge#serverDir()} is known (checked once per
 * second, together with the map folder of the current dimension; after 60 s the server folder alone is enough);
 * only then is the session created and the Hello handled. {@code /spawnmapclient sync} also retries this.
 */
public final class SpawnMapClient implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("SpawnMap");
    static final String LEDGER_FILE = "spawnmap-ledger.json";
    private static final int READY_CHECK_TICKS = 20;
    private static final int READY_WARN_TICKS = 20 * 60;

    private ReflectiveXaeroBridge bridge;
    private ExecutorService io;

    private ClientSession session;
    private Hello pendingHello;
    private int pendingTicks;
    private boolean pendingWarned;
    private boolean inertLogged;
    private boolean malformedLogged;

    @Override
    public void onInitializeClient() {
        bridge = ReflectiveXaeroBridge.create();
        io = Executors.newSingleThreadExecutor(new NamedThreadFactory("SpawnMap-IO", true));

        ClientPlayNetworking.registerGlobalReceiver(Payloads.Hello.TYPE, (payload, context) -> {
            byte[] bytes = payload.bytes();
            onClientThread(context.client(), () -> onHelloBytes(bytes));
        });
        ClientPlayNetworking.registerGlobalReceiver(Payloads.Part.TYPE, (payload, context) -> {
            byte[] bytes = payload.bytes();
            onClientThread(context.client(), () -> onPartBytes(bytes));
        });
        ClientPlayNetworking.registerGlobalReceiver(Payloads.Done.TYPE, (payload, context) -> {
            byte[] bytes = payload.bytes();
            onClientThread(context.client(), () -> onDoneBytes(bytes));
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> onClientThread(client, this::onDisconnect));
        ClientTickEvents.END_CLIENT_TICK.register(client -> guarded(this::tick));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) ->
            ClientCommands.register(dispatcher, this::manualSync));
    }

    private static void onClientThread(Minecraft client, Runnable task) {
        if (client.isSameThread()) {
            guarded(task);
        } else {
            client.execute(() -> guarded(task));
        }
    }

    /** SpawnMap must never crash the client. */
    private static void guarded(Runnable task) {
        try {
            task.run();
        } catch (RuntimeException | LinkageError e) {
            LOGGER.error("[SpawnMap] Client error (ignored)", e);
        }
    }

    // ------------------------------------------------------------------ client thread

    private void onHelloBytes(byte[] bytes) {
        if (!bridge.available()) {
            if (!inertLogged) {
                inertLogged = true;
                LOGGER.info("[SpawnMap] Server offers map data, but Xaero's World Map is missing or does not match; ignored.");
            }
            return;
        }
        Hello hello;
        try {
            hello = ProtocolCodec.decode(bytes, Hello.class);
        } catch (ProtocolException e) {
            logMalformed("hello", e);
            return;
        }
        if (session != null) {
            session.onHello(hello);
            return;
        }
        pendingHello = hello;
        pendingTicks = 0;
        pendingWarned = false;
        startPending(false);
    }

    private void onPartBytes(byte[] bytes) {
        if (session == null) {
            return;
        }
        try {
            session.onPart(ProtocolCodec.decode(bytes, RegionPart.class));
        } catch (ProtocolException e) {
            logMalformed("part", e);
        }
    }

    private void onDoneBytes(byte[] bytes) {
        if (session == null) {
            return;
        }
        try {
            session.onDone(ProtocolCodec.decode(bytes, Done.class));
        } catch (ProtocolException e) {
            logMalformed("done", e);
        }
    }

    private void onDisconnect() {
        if (session != null) {
            session.onDisconnect();
        }
        bridge.clearQueue();
        session = null;
        pendingHello = null;
        inertLogged = false;
        malformedLogged = false;
    }

    private void tick() {
        // R14: at most one queued Xaero region load per client tick; a failure shows the session hint once
        if (session != null && !bridge.tick()) {
            session.onReloadFailed();
        }
        if (pendingHello == null) {
            return;
        }
        pendingTicks++;
        if (pendingTicks % READY_CHECK_TICKS == 0) {
            startPending(pendingTicks >= READY_WARN_TICKS);
        }
        if (pendingHello != null && pendingTicks >= READY_WARN_TICKS && !pendingWarned) {
            pendingWarned = true;
            LOGGER.warn("[SpawnMap] Xaero's World Map has no map folder for this server yet; still waiting (or use /spawnmapclient sync).");
        }
    }

    /**
     * Creates the session once Xaero knows the server folder and (unless {@code force}) the map folder of the current
     * dimension, then hands it the parked Hello.
     */
    private boolean startPending(boolean force) {
        if (pendingHello == null || session != null) {
            return false;
        }
        if (!force && !bridge.currentDimensionReady()) {
            return false;
        }
        Optional<Path> serverDir = bridge.serverDir();
        if (serverDir.isEmpty()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientSession.Hooks hooks = new ClientSession.Hooks(
            io,
            mc::execute,
            SpawnMapClient::chat,
            LOGGER::info,
            System::nanoTime);
        session = new ClientSession(bridge, SpawnMapClient::sendRequest, serverDir.get().resolve(LEDGER_FILE), hooks);
        Hello hello = pendingHello;
        pendingHello = null;
        session.onHello(hello);
        return true;
    }

    private String manualSync() {
        if (session != null) {
            return session.requestManualSync();
        }
        if (!bridge.available()) {
            return "SpawnMap: Xaero's World Map fehlt oder passt nicht; Synchronisierung nicht möglich.";
        }
        if (pendingHello == null) {
            return "SpawnMap: Der Server hat keine Karte angeboten.";
        }
        return startPending(true)
            ? "SpawnMap: Synchronisierung angefordert."
            : "SpawnMap: Xaero's World Map ist für diesen Server noch nicht bereit. Bitte gleich noch einmal versuchen.";
    }

    private void logMalformed(String what, ProtocolException e) {
        if (!malformedLogged) {
            malformedLogged = true;
            LOGGER.warn("[SpawnMap] Malformed {} from server ignored: {} (further ones only at debug level)", what, e.getMessage());
        } else {
            LOGGER.debug("[SpawnMap] Malformed {} from server ignored: {}", what, e.getMessage());
        }
    }

    private static void chat(String message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.sendSystemMessage(Component.literal(message));
        }
    }

    private static void sendRequest(Request request) {
        byte[] bytes = ProtocolCodec.encode(request);
        if (bytes.length > Payloads.MAX_REQUEST_BYTES) {
            LOGGER.error("[SpawnMap] Request too large ({} bytes); not sent.", bytes.length);
            return;
        }
        if (!ClientPlayNetworking.canSend(Payloads.Request.TYPE)) {
            LOGGER.warn("[SpawnMap] Server does not accept spawnmap:request; not sent.");
            return;
        }
        ClientPlayNetworking.send(new Payloads.Request(bytes));
    }
}
